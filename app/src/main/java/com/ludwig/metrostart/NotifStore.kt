package com.ludwig.metrostart

import android.app.Notification
import android.app.PendingIntent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference

/**
 * The newest notifications per app, for live tiles that flip to show them (WhatsApp and SMS
 * messages, Gmail subjects, calendar reminders...). Only what the tile shows is kept: who it's
 * from and one line of text. Ongoing, media and hidden (secret) notifications are skipped.
 */
object NotifStore {

    class Item(
        val key: String,
        val title: String,
        val text: String,
        val time: Long,
        val pkg: String = "",
        val intent: PendingIntent? = null,
        val autoCancel: Boolean = false,
        val clearable: Boolean = true,
        /** The notification's own Reply action (WhatsApp, Messages...), if it has one. */
        val reply: Notification.Action? = null,
        /** The notification's own "mark as read" action, if it has one. */
        val markRead: Notification.Action? = null,
        /** True when the last message is one you sent (shown with a small "You", like Samsung). */
        val mine: Boolean = false,
        /** A chat or text message (SMS, WhatsApp...): only those get "mark as read". */
        val message: Boolean = false,
        /** A picture the notification carries (Home Assistant camera, screenshot, photo), shown on the card. */
        val picture: android.graphics.drawable.Icon? = null,
    )

    private val byPkg = HashMap<String, List<Item>>()

    /**
     * What an app tile's back page shows: one message (who + what), newest first. [lines] holds
     * the last few "sender: text" lines of a group chat, for large tiles.
     */
    class Preview(
        val key: String,
        val title: String,
        val text: String,
        val time: Long,
        val lines: List<Pair<String, String>> = emptyList(),
    ) {
        val sig: String get() = "$key|$time|$title|$text"
    }

    /** Up to 3 distinct newest messages per app, for the app tiles (not the Me tile). */
    private val previewsByPkg = HashMap<String, List<Preview>>()

    /** Opening an app counts as reading it: its tile goes back to the icon until something newer comes. */
    private val seenAt = HashMap<String, Long>()

    /** A phone call in progress: who, when it started (for the timer), and its in-call screen. */
    class Call(val who: String?, val start: Long, val intent: PendingIntent?, val pkg: String, val hangUp: PendingIntent? = null)

    /** The call going on right now (not one still ringing), or null. Like tableau launcher. */
    @Volatile
    var call: Call? = null
        private set
    private val firstSeen = HashMap<String, Long>()
    private val clockText = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})""")

    /** Every app's newest notifications together, newest first: what the Me tile flips through. */
    @Volatile
    private var all: List<Item> = emptyList()

    private var service: WeakReference<NotificationListenerService>? = null
    private val main = Handler(Looper.getMainLooper())
    private val watchers = ArrayList<() -> Unit>()

    /** The notification listener connected (or went away, with null): needed to clear notifications. */
    @JvmStatic
    fun attach(s: NotificationListenerService?) {
        service = s?.let { WeakReference(it) }
    }

    /** True while Fenêtres can read notifications. */
    @JvmStatic
    fun connected(): Boolean = service?.get() != null

    /** Runs [w] on the main thread every time the notifications change. */
    fun watch(w: () -> Unit) = synchronized(watchers) { if (w !in watchers) watchers.add(w) }

    fun unwatch(w: () -> Unit) = synchronized(watchers) { watchers.remove(w) }

    /** Newest first, across all apps, at most 12. */
    @JvmStatic
    fun feed(): List<Item> = all

    /** Replies sent from the Me tile, per notification: what you wrote and when. */
    private val sent = HashMap<String, Pair<String, Long>>()

    /**
     * You just answered [key] from the tile: show your words as its last message, like Android's
     * own conversation notifications do, until a newer message comes in (Ludwig).
     */
    fun noteSent(key: String, answer: String) {
        val now = System.currentTimeMillis()
        synchronized(sent) { sent[key] = answer to now }
        all = all.map { if (it.key == key) withMine(it, answer, now) else it }
        main.post { synchronized(watchers) { ArrayList(watchers) }.forEach { it() } }
    }

    private fun withMine(i: Item, answer: String, at: Long) = Item(
        i.key, i.title, answer, maxOf(i.time, at), i.pkg, i.intent, i.autoCancel, i.clearable, i.reply, i.markRead, true, i.message, i.picture,
    )

    /** Clears one notification from the shade, like swiping it away. */
    fun dismiss(key: String) {
        runCatching { service?.get()?.cancelNotification(key) }
    }

    /** Clears every notification that can be cleared. */
    fun dismissAll() {
        runCatching { service?.get()?.cancelAllNotifications() }
    }

    /** Called by the notification listener with every active notification. */
    @JvmStatic
    fun update(all: Array<StatusBarNotification>?) {
        val fresh = HashMap<String, MutableList<Item>>()
        val everyone = ArrayList<Item>()
        val previews = HashMap<String, MutableList<Preview>>()
        val ranking = runCatching { service?.get()?.currentRanking }.getOrNull()
        call = all?.let { readCall(it) }
        PeopleNews.readCalls(all)
        all?.forEach { s ->
            // app tile previews: own parser, so the Me tile stays exactly as it is
            runCatching {
                val n0 = s.notification
                if (n0 != null && !s.isOngoing && (n0.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                    (n0.flags and Notification.FLAG_FOREGROUND_SERVICE) == 0
                ) {
                    val list = previewsOf(s, n0, importanceOf(ranking, s.key))
                    if (list.isNotEmpty()) previews.getOrPut(s.packageName) { ArrayList() }.addAll(list)
                }
            }
            val n = s.notification ?: return@forEach
            if (s.isOngoing) return@forEach
            if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return@forEach
            if (n.visibility == Notification.VISIBILITY_SECRET) return@forEach
            val cat = n.category
            if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_PROGRESS ||
                cat == Notification.CATEGORY_SERVICE
            ) return@forEach
            val item = read(s, n) ?: return@forEach
            fresh.getOrPut(s.packageName) { ArrayList() }.add(item)
            // the Me tile: everything but Fenêtres itself and players (the music tile has those)
            // players, System UI's own (Samsung "MediaOngoingActivity"...) and Fenêtres' stay off
            val x = n.extras
            val media = x?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true ||
                x?.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true ||
                item.title.contains("MediaOngoing", ignoreCase = true) ||
                item.text.contains("MediaOngoing", ignoreCase = true)
            val system = s.packageName == "com.android.systemui" || s.packageName == "android"
            if (s.packageName != BuildConfigPkg.NAME && !media && !system && s.isClearable) everyone.add(item)
        }
        synchronized(byPkg) {
            byPkg.clear()
            for ((pkg, list) in fresh) byPkg[pkg] = list.sortedByDescending { it.time }.take(3)
        }
        synchronized(previewsByPkg) {
            previewsByPkg.clear()
            for ((pkg, list) in previews) {
                previewsByPkg[pkg] = list.sortedByDescending { it.time }
                    .distinctBy { it.title.lowercase() + "\u0000" + it.text.lowercase() }
                    .take(3)
            }
        }
        // grouped by app, newest app first, like tableau launcher: a swipe goes through one app's
        // messages before the next app's
        this.all = everyone.sortedByDescending { it.time }.groupBy { it.pkg }.values.flatten().take(12)
        main.post { synchronized(watchers) { ArrayList(watchers) }.forEach { it() } }
    }

    @JvmStatic
    fun clear() {
        synchronized(byPkg) { byPkg.clear() }
        synchronized(previewsByPkg) { previewsByPkg.clear() }
        call = null
        PeopleNews.readCalls(null)
        all = emptyList()
        main.post { synchronized(watchers) { ArrayList(watchers) }.forEach { it() } }
    }

    /** The newest notification of [pkg], or null. */
    @JvmStatic
    fun latest(pkg: String?): Item? {
        if (pkg == null) return null
        return synchronized(byPkg) { byPkg[pkg]?.firstOrNull() }
    }

    /** The newest distinct messages of [pkg] (at most 3), minus what you already saw by opening it. */
    @JvmStatic
    fun previews(pkg: String?): List<Preview> {
        if (pkg == null) return emptyList()
        val list = synchronized(previewsByPkg) { previewsByPkg[pkg] } ?: return emptyList()
        val seen = synchronized(seenAt) { seenAt[pkg] } ?: return list
        return list.filter { it.time > seen }
    }

    @JvmStatic
    fun hasPreviews(pkg: String?): Boolean = previews(pkg).isNotEmpty()

    /** You opened [pkg]: its tile stops showing these messages (a newer one shows again). */
    @JvmStatic
    fun markSeen(pkg: String?) {
        if (pkg == null) return
        val newest = synchronized(previewsByPkg) { previewsByPkg[pkg] }?.maxOfOrNull { it.time } ?: 0L
        synchronized(seenAt) { seenAt[pkg] = maxOf(newest, System.currentTimeMillis()) }
    }

    private fun importanceOf(r: NotificationListenerService.RankingMap?, key: String): Int {
        if (r == null) return android.app.NotificationManager.IMPORTANCE_DEFAULT
        val one = NotificationListenerService.Ranking()
        return if (r.getRanking(key, one)) one.importance else android.app.NotificationManager.IMPORTANCE_DEFAULT
    }

    private val invisible = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]")
    private val spaces = Regex("\\s+")

    /** Text with invisible characters dropped and all whitespace as single spaces; "" when blank. */
    private fun clean(cs: CharSequence?): String =
        cs?.toString()?.replace(invisible, "")?.replace(spaces, " ")?.trim().orEmpty()

    private val selfWords = setOf("you", "vous", "moi", "me", "tú", "tu", "du", "ich")

    /**
     * The messages one notification brings to its app's tile. Chats (MessagingStyle) give their
     * last few messages with who sent each; other apps give their big text, else title + text.
     * Silent background notifications with nothing to say give nothing.
     */
    private fun previewsOf(s: StatusBarNotification, n: Notification, importance: Int): List<Preview> {
        val ex = n.extras ?: return emptyList()
        if (n.visibility == Notification.VISIBILITY_SECRET) return emptyList()
        val cat = n.category
        if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_PROGRESS ||
            cat == Notification.CATEGORY_SERVICE || cat == Notification.CATEGORY_CALL
        ) return emptyList()
        if (ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) return emptyList()
        val at = n.`when`.takeIf { it > 0 } ?: s.postTime
        @Suppress("DEPRECATION")
        val quiet = importance in 1..android.app.NotificationManager.IMPORTANCE_MIN ||
            (importance == android.app.NotificationManager.IMPORTANCE_NONE) || n.priority == Notification.PRIORITY_MIN
        val msgs = runCatching { ex.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull()
        if (!msgs.isNullOrEmpty()) {
            @Suppress("DEPRECATION")
            val me = runCatching {
                (if (Build.VERSION.SDK_INT >= 28) (ex.get("android.messagingUser") as? android.app.Person)?.name?.toString() else null)
                    ?: ex.getCharSequence("android.selfDisplayName")?.toString()
            }.getOrNull()?.trim()
            fun mine(x: String) = x.isEmpty() || (me != null && x == me) || x.lowercase() in selfWords
            val parsed = msgs.mapNotNull { it as? android.os.Bundle }.mapNotNull { b ->
                @Suppress("DEPRECATION")
                val person = if (Build.VERSION.SDK_INT >= 28) runCatching { (b.get("sender_person") as? android.app.Person)?.name }.getOrNull() else null
                val who = clean(person ?: b.getCharSequence("sender"))
                var body = clean(b.getCharSequence("text"))
                if (body.isEmpty() && b.getString("type")?.startsWith("image/") == true) body = "photo"
                if (body.isEmpty()) null
                else Triple(if (mine(who)) "You" else who, body, b.getLong("time", 0L).takeIf { it > 0 } ?: at)
            }
            if (parsed.isNotEmpty()) {
                val conv = clean(ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))
                val group = conv.isNotEmpty() || ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
                val other = parsed.lastOrNull { it.first != "You" && it.first.isNotEmpty() }?.first
                val head = conv.ifEmpty { other ?: clean(ex.getCharSequence(Notification.EXTRA_TITLE)) }
                val stack = if (group) parsed.takeLast(5).map { it.first to it.second } else emptyList()
                return parsed.takeLast(3).reversed().map { (who, body, t) ->
                    val showWho = who.isNotEmpty() && who != head && (group || who == "You")
                    Preview(s.key, head.ifEmpty { who }, if (showWho) "$who: $body" else body, t, stack)
                }
            }
        }
        val title = clean(ex.getCharSequence(Notification.EXTRA_TITLE_BIG)).ifEmpty { clean(ex.getCharSequence(Notification.EXTRA_TITLE)) }
        var body = clean(ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
        if (body.isEmpty()) body = clean(ex.getCharSequence(Notification.EXTRA_TEXT))
        if (body.isEmpty()) {
            body = runCatching { ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) }.getOrNull()
                ?.map { clean(it) }?.filter { it.isNotEmpty() }?.take(5)?.joinToString(" · ").orEmpty()
        }
        if (body.equals(title, ignoreCase = true)) body = ""
        if (title.isEmpty() && body.isEmpty()) return emptyList()
        // a silent background notification with no real message (sync, "running", status) stays off the tile
        if (quiet && body.isEmpty()) return emptyList()
        return listOf(Preview(s.key, title, body, at))
    }

    /** The phone app's ongoing call notification, read the way tableau launcher does. */
    private val hangWords = listOf("hang up", "end call", "end", "raccroch", "terminer", "fin d", "colgar", "auflegen")

    private fun readCall(all: Array<StatusBarNotification>): Call? {
        val sbn = all.firstOrNull { s ->
            val n = s.notification ?: return@firstOrNull false
            val type = n.extras?.getInt("android.callType", 0) ?: 0 // 1 ringing, 2 ongoing, 3 screening
            n.category == Notification.CATEGORY_CALL && s.isOngoing && type != 1 && type != 3 &&
                (n.extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true || type == 2 || n.fullScreenIntent == null)
        }
        if (sbn == null) {
            firstSeen.clear()
            return null
        }
        val n = sbn.notification ?: return null
        val x = n.extras
        val now = System.currentTimeMillis()
        val seen = firstSeen.getOrPut(sbn.key) { now }
        // the time the shade shows ("1:04:25") is the truth when the call notification has one
        val shown = sequenceOf(Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_INFO_TEXT, Notification.EXTRA_TITLE)
            .mapNotNull { k -> x?.getCharSequence(k)?.toString() }
            .mapNotNull { t -> clockText.find(t)?.groupValues }
            .firstOrNull()?.let { g -> ((g[1].toLongOrNull() ?: 0L) * 3600 + g[2].toLong() * 60 + g[3].toLong()) * 1000L }
        val stamp = n.`when`.takeIf { w -> w in (now - 12 * 3600_000L)..now }
        val start = when {
            shown != null -> minOf(sbn.postTime, now) - shown - 150L
            x?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true && n.`when` > 0 -> n.`when`
            // the call notification's own time (moves to the moment it connects), like the status bar chip
            stamp != null -> stamp
            else -> seen
        }
        val person = if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            (x?.getParcelable(Notification.EXTRA_CALL_PERSON) as? android.app.Person)?.name
        } else null
        val who = (person ?: x?.getCharSequence(Notification.EXTRA_TITLE) ?: x?.getCharSequence(Notification.EXTRA_TITLE_BIG))
            ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        // the call notification's own "end call" / "hang up" button, so the tile can end the call
        val hang = n.actions?.firstOrNull { a ->
            val tt = a.title?.toString()?.lowercase() ?: ""
            hangWords.any { tt.contains(it) }
        }?.actionIntent
        return Call(who, start, n.contentIntent, sbn.packageName, hang)
    }

    private fun read(s: StatusBarNotification, n: Notification): Item? {
        val ex = n.extras ?: return null
        var title = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ""
        var text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        // chat apps: the last message of a MessagingStyle notification, with its sender
        val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        var lastAt = 0L
        var isMine = false
        var photo: android.graphics.drawable.Icon? = null
        if (!msgs.isNullOrEmpty()) {
            val last = msgs.last() as? android.os.Bundle
            // a photo sent in a chat (MessagingStyle image message)
            val uri = last?.let { b ->
                @Suppress("DEPRECATION")
                (b.get("uri") as? android.net.Uri)?.takeIf { b.getString("type")?.startsWith("image/") == true }
            }
            if (uri != null) photo = runCatching { android.graphics.drawable.Icon.createWithContentUri(uri) }.getOrNull()
            val body = last?.getCharSequence("text")?.toString()
            lastAt = last?.getLong("time", 0L) ?: 0L
            @Suppress("DEPRECATION")
            val person = if (Build.VERSION.SDK_INT >= 28) {
                (last?.get("sender_person") as? android.app.Person)?.name?.toString()
            } else null
            val sender = person ?: last?.getCharSequence("sender")?.toString()
            @Suppress("DEPRECATION")
            val me = (if (Build.VERSION.SDK_INT >= 28) (ex.get("android.messagingUser") as? android.app.Person)?.name?.toString() else null)
                ?: ex.getCharSequence("android.selfDisplayName")?.toString()
            fun senderOf(b: android.os.Bundle?): String? {
                @Suppress("DEPRECATION")
                val p = if (Build.VERSION.SDK_INT >= 28) (b?.get("sender_person") as? android.app.Person)?.name?.toString() else null
                return p ?: b?.getCharSequence("sender")?.toString()
            }
            fun isMe(x: String?) = x.isNullOrBlank() || x == me || x.equals("you", true) || x.equals("vous", true) || x.equals("moi", true)
            // the chat's name, like Samsung's shade: the group name, else the other person, never "You"
            val conv = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            if (conv.isNullOrBlank()) {
                val other = msgs.reversed().map { senderOf(it as? android.os.Bundle) }.firstOrNull { !isMe(it) }
                if (!other.isNullOrBlank() && (title.isBlank() || isMe(title))) title = other
            }
            if (!body.isNullOrBlank()) {
                text = body
                if (isMe(sender)) isMine = true // your own reply: shown with a small "You"
                else if (title.isBlank()) title = sender.orEmpty()
                else if (sender != title) text = "$sender: $body"
            }
        }
        if (text.isBlank()) text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return null
        // a reply you sent from the tile stays the last message until someone writes again
        val mine = synchronized(sent) { sent[s.key] }
        if (mine != null) {
            val incoming = if (lastAt > 0) lastAt else (n.`when`.takeIf { it > 0 } ?: s.postTime)
            if (incoming > mine.second) synchronized(sent) { sent.remove(s.key) }
            else if (!isMine) { text = mine.first; isMine = true }
        }
        // big picture notifications: Home Assistant camera snapshots, screenshots, photos
        @Suppress("DEPRECATION")
        val picture = runCatching {
            (if (Build.VERSION.SDK_INT >= 31) ex.get(Notification.EXTRA_PICTURE_ICON) as? android.graphics.drawable.Icon else null)
                ?: (ex.get(Notification.EXTRA_PICTURE) as? android.graphics.Bitmap)?.let { android.graphics.drawable.Icon.createWithBitmap(it) }
        }.getOrNull() ?: photo
        return Item(
            s.key, title.trim(), text.trim().replace('\n', ' '),
            n.`when`.takeIf { it > 0 } ?: s.postTime,
            s.packageName, n.contentIntent,
            (n.flags and Notification.FLAG_AUTO_CANCEL) != 0, s.isClearable,
            n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true },
            n.actions?.firstOrNull { a ->
                (Build.VERSION.SDK_INT >= 28 && a.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ) ||
                    a.title?.toString()?.lowercase()?.let { t -> "read" in t || "comme lu" in t || "leído" in t || "leido" in t } == true
            },
            isMine,
            n.category == Notification.CATEGORY_MESSAGE || n.category == Notification.CATEGORY_EMAIL || !msgs.isNullOrEmpty() ||
                n.actions?.any { a -> (Build.VERSION.SDK_INT >= 28 && a.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ) } == true ||
                n.actions?.any { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } == true,
            picture,
        )
    }
}

/** Fenêtres' own package, so its own notifications (update ready...) stay off the Me tile. */
private object BuildConfigPkg {
    const val NAME = "com.ludwig.metrostart"
}
