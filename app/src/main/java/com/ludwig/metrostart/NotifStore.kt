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
    )

    private val byPkg = HashMap<String, List<Item>>()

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
        all?.forEach { s ->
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
            val media = n.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true
            if (s.packageName != BuildConfigPkg.NAME && !media) everyone.add(item)
        }
        synchronized(byPkg) {
            byPkg.clear()
            for ((pkg, list) in fresh) byPkg[pkg] = list.sortedByDescending { it.time }.take(3)
        }
        this.all = everyone.sortedByDescending { it.time }.take(12)
        main.post { synchronized(watchers) { ArrayList(watchers) }.forEach { it() } }
    }

    @JvmStatic
    fun clear() {
        synchronized(byPkg) { byPkg.clear() }
        all = emptyList()
        main.post { synchronized(watchers) { ArrayList(watchers) }.forEach { it() } }
    }

    /** The newest notification of [pkg], or null. */
    @JvmStatic
    fun latest(pkg: String?): Item? {
        if (pkg == null) return null
        return synchronized(byPkg) { byPkg[pkg]?.firstOrNull() }
    }

    private fun read(s: StatusBarNotification, n: Notification): Item? {
        val ex = n.extras ?: return null
        var title = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ""
        var text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        // chat apps: the last message of a MessagingStyle notification, with its sender
        val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!msgs.isNullOrEmpty()) {
            val last = msgs.last() as? android.os.Bundle
            val body = last?.getCharSequence("text")?.toString()
            @Suppress("DEPRECATION")
            val person = if (Build.VERSION.SDK_INT >= 28) {
                (last?.get("sender_person") as? android.app.Person)?.name?.toString()
            } else null
            val sender = person ?: last?.getCharSequence("sender")?.toString()
            if (!body.isNullOrBlank()) {
                text = body
                if (!sender.isNullOrBlank() && title.isBlank()) title = sender
                else if (!sender.isNullOrBlank() && sender != title) text = "$sender: $body"
            }
        }
        if (text.isBlank()) text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return null
        return Item(
            s.key, title.trim(), text.trim().replace('\n', ' '),
            n.`when`.takeIf { it > 0 } ?: s.postTime,
            s.packageName, n.contentIntent,
            (n.flags and Notification.FLAG_AUTO_CANCEL) != 0, s.isClearable,
            n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true },
        )
    }
}

/** Fenêtres' own package, so its own notifications (update ready...) stay off the Me tile. */
private object BuildConfigPkg {
    const val NAME = "com.ludwig.metrostart"
}
