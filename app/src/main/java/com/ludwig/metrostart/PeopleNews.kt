package com.ludwig.metrostart

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

/**
 * News on the People tile (Ludwig, Dec 23): between the photos it turns over to missed calls and
 * to birthdays of the coming week. Missed calls are read from the phone's own notification, so no
 * call log access is needed and they go away once seen; birthdays come from the contacts.
 */
object PeopleNews {

    /** Birthdays show from this many days before. */
    const val DAYS = 7L
    private const val MAX_BIRTHDAYS = 3

    class Missed(val key: String, val who: String, val count: Int, val intent: PendingIntent?)
    class Birthday(val name: String, val days: Long, val age: Int?, val contact: Uri?)
    class Face(val head: String, val big: String, val sub: String, val missed: Missed? = null, val birthday: Birthday? = null)

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val loader = Executors.newSingleThreadExecutor()

    @Volatile
    private var missed: List<Missed> = emptyList()
    private var birthdays: List<Birthday> = emptyList()
    private var birthdaysAt = 0L
    private var birthdaysDay: LocalDate? = null

    // ---------------------------------------------------------------- missed calls

    private val MISSED_TEXT = Regex("missed|manqu|perdida|verpasst|persa|perse", RegexOption.IGNORE_CASE)

    /** Called with every active notification, before NotifStore tells the tiles. */
    fun readCalls(all: Array<StatusBarNotification>?) {
        missed = runCatching { all.orEmpty().mapNotNull { read(it) } }.getOrDefault(emptyList())
            .let { l -> l.filter { !it.second }.ifEmpty { l } } // the group's summary only when it is alone
            .map { it.first }
    }

    /** The missed call in [s] and whether it is only a group summary; null for anything else. */
    private fun read(s: StatusBarNotification): Pair<Missed, Boolean>? {
        val n = s.notification ?: return null
        if (s.isOngoing) return null
        val channel = n.channelId.orEmpty().lowercase()
        // "missed_call" is Notification.CATEGORY_MISSED_CALL (Android 12); older phones only have the channel
        val calls = n.category == "missed_call" || channel.replace(Regex("[^a-z]"), "").contains("missedcall")
        if (!calls) return null
        val x = n.extras ?: return null
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val summary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        return Missed(s.key, whoCalled(title, text), n.number.coerceAtLeast(1), n.contentIntent) to summary
    }

    /** Phones put the caller in the title or in the text; the other one says "missed call". */
    fun whoCalled(title: String, text: String): String = when {
        title.isNotEmpty() && !MISSED_TEXT.containsMatchIn(title) -> title
        text.isNotEmpty() && !MISSED_TEXT.containsMatchIn(text) -> text
        else -> ""
    }

    // ---------------------------------------------------------------- birthdays

    /** Days until the next birthday saved as "1990-05-12", "--05-12" or "19900512"; null if unreadable. */
    fun daysUntil(saved: String, today: LocalDate): Pair<Long, Int?>? {
        val m = Regex("^(?:(\\d{4})|-)-?(\\d{2})-?(\\d{2})(?:\\D.*)?$").find(saved.trim()) ?: return null
        val month = m.groupValues[2].toInt()
        val day = m.groupValues[3].toInt()
        if (month !in 1..12 || day !in 1..31) return null
        fun on(year: Int): LocalDate {
            val first = LocalDate.of(year, month, 1)
            return first.withDayOfMonth(day.coerceAtMost(first.lengthOfMonth())) // Feb 29 counts as 28
        }
        val next = on(today.year).let { if (it.isBefore(today)) on(today.year + 1) else it }
        // years like 1604 are how phones save "no year"
        val born = m.groupValues[1].toIntOrNull()?.takeIf { it in 1900..today.year }
        return ChronoUnit.DAYS.between(today, next) to born?.let { next.year - it }?.takeIf { it > 0 }
    }

    /** Reads the birthdays again when the day changed or some hours went by. */
    private fun loadBirthdays(ctx: Context, done: () -> Unit) {
        val today = LocalDate.now()
        val now = SystemClock.elapsedRealtime()
        if (birthdaysDay == today && now - birthdaysAt < 3 * 3600_000L) return
        if (!PeopleTile.allowed(ctx)) return
        birthdaysDay = today
        birthdaysAt = now
        val app = ctx.applicationContext
        loader.execute {
            val out = ArrayList<Birthday>()
            runCatching {
                app.contentResolver.query(
                    ContactsContract.Data.CONTENT_URI,
                    arrayOf(
                        ContactsContract.Data.CONTACT_ID, ContactsContract.Data.LOOKUP_KEY,
                        ContactsContract.Data.DISPLAY_NAME, ContactsContract.CommonDataKinds.Event.START_DATE,
                    ),
                    "${ContactsContract.Data.MIMETYPE}=? AND ${ContactsContract.CommonDataKinds.Event.TYPE}=?",
                    arrayOf(
                        ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE,
                        ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY.toString(),
                    ),
                    null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(2)?.trim().orEmpty()
                        val (days, age) = daysUntil(c.getString(3).orEmpty(), today) ?: continue
                        if (name.isEmpty() || days > DAYS) continue
                        out.add(Birthday(name, days, age, ContactsContract.Contacts.getLookupUri(c.getLong(0), c.getString(1))))
                    }
                }
            }.onFailure { CrashGuard.record("birthdays", it) }
            val list = out.sortedBy { it.days }.distinctBy { it.name }.take(MAX_BIRTHDAYS)
            main.post {
                birthdays = list
                done()
            }
        }
    }

    // ---------------------------------------------------------------- faces

    fun faces(missed: List<Missed>, birthdays: List<Birthday>): List<Face> {
        val out = ArrayList<Face>()
        if (missed.isNotEmpty()) {
            val n = missed.sumOf { it.count }
            val names = missed.map { it.who }.filter { it.isNotEmpty() }.distinct()
            out.add(
                Face(
                    if (n == 1) "missed call" else "$n missed calls",
                    names.firstOrNull() ?: "unknown",
                    if (names.size > 1) "and " + names.drop(1).joinToString(", ") else "",
                    missed = missed.first(),
                )
            )
        }
        for (b in birthdays) {
            val day = when (b.days) {
                0L -> "today"
                1L -> "tomorrow"
                else -> "in ${b.days} days"
            }
            out.add(Face("birthday", b.name, if (b.age != null) "$day, turns ${b.age}" else day, birthday = b))
        }
        return out
    }

    /** A medium tile has room for the first name only; a phone number stays whole. */
    fun shortName(name: String): String =
        if (name.firstOrNull()?.isLetter() == true) name.substringBefore(' ') else name

    private const val TAG = "peopleNews"

    /** Puts the news over the photos of a People tile. */
    @JvmStatic
    fun attach(act: MainActivity, tile: FrameLayout, photos: View, size: Char) {
        CrashGuard.safe("people news") {
            val v = NewsView(act, photos, size)
            v.tag = TAG
            tile.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    /** A tap while news shows: the missed calls or that contact. False = the normal tap. */
    @JvmStatic
    fun tap(act: MainActivity, tile: View?): Boolean {
        val f = tile?.findViewWithTag<NewsView>(TAG)?.shown ?: return false
        f.birthday?.contact?.let { return LaunchLook.start(act, Intent(Intent.ACTION_VIEW, it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), tile, null) }
        val m = f.missed ?: return false
        val opened = m.intent?.let { act.startPendingFrom(it, tile) } == true ||
            LaunchLook.start(act, Intent(Intent.ACTION_VIEW).setType(CallLog.Calls.CONTENT_TYPE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), tile, null)
        if (opened) NotifStore.dismiss(m.key) // seen, like tapping it in the shade
        return opened
    }

    class NewsView(private val act: MainActivity, private val photos: View, private val size: Char) : LinearLayout(act) {
        private val head = line(if (size == 'm') 12f else 14f, false)
        private val big = line(if (size == 'm') 22f else 30f, true)
        private val sub = line(if (size == 'm') 13f else 16f, false)
        private var faces: List<Face> = emptyList()
        private var next = 0

        /** The news on the tile right now; null while the photos show. */
        var shown: Face? = null
            private set

        private val watcher: () -> Unit = { refresh() }
        private val turn = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow) return
                if (!act.resumed) {
                    Wake.park(main, this, 1500L)
                    return
                }
                loadBirthdays(act) { refresh() }
                val calm = act.page != 0 || act.editMode || !act.motion || !this@NewsView.isShownOnStart()
                val target = if (shown != null) null else faces.getOrNull(next % faces.size.coerceAtLeast(1))
                if (calm || (target == null && shown == null)) {
                    main.postDelayed(this, 4000L)
                    return
                }
                if (!FlipGate.take()) {
                    main.postDelayed(this, FlipGate.retryMs())
                    return
                }
                if (target != null) next++
                flipTo(target)
                main.postDelayed(this, if (target != null) 7000L else 9000L)
            }
        }

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            val p = act.dp(10f)
            setPadding(p, act.dp(6f), p, if (size == 's') act.dp(6f) else act.dp(26f))
            if (size == 's') {
                // a small tile only has room for the number of missed calls
                gravity = Gravity.CENTER
                addView(big)
            } else {
                addView(head)
                addView(big)
                addView(sub)
            }
            visibility = View.INVISIBLE
        }

        private fun line(sp: Float, name: Boolean) = TextView(act).apply {
            setTextColor(Color.WHITE)
            textSize = sp
            includeFontPadding = false
            maxLines = if (name && size != 'm') 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create(if (name) "sans-serif-light" else "sans-serif", Typeface.NORMAL)
            setPadding(0, act.dp(2f), 0, act.dp(2f))
        }

        private fun isShownOnStart(): Boolean = (parent as? View)?.isShown == true

        private fun refresh() {
            val all = faces(missed, birthdays)
            faces = if (size == 's') all.filter { it.missed != null } else all
            val now = shown ?: return
            // still true: keep it up to date in place; gone (call seen): back to the photos
            val same = faces.firstOrNull { it.head.contains("missed") == now.head.contains("missed") && it.big == now.big }
            if (same == null) flipTo(null) else fill(same)
        }

        private fun fill(f: Face) {
            shown = f
            head.text = f.head
            big.text = if (size == 's') missed.sumOf { it.count }.coerceAtLeast(1).toString() else if (size == 'm') shortName(f.big) else f.big
            if (size == 'm') TextFit.oneLine(big, 0.55f) // a long name or number shrinks instead of being cut
            sub.text = f.sub
            sub.visibility = if (f.sub.isEmpty()) View.GONE else View.VISIBLE
            if (size == 'm') TextFit.oneLine(sub, 0.65f) // "tomorrow, turns 30" stays whole too
        }

        private fun flipTo(f: Face?) {
            val from: View = if (shown != null) this else photos
            val to: View = if (f != null) this else photos
            shown = f
            from.animate().cancel()
            from.animate().rotationX(90f).setDuration(160L).withEndAction {
                from.visibility = View.INVISIBLE
                from.rotationX = 0f
                if (f != null) fill(f)
                to.animate().cancel()
                to.rotationX = -90f
                to.visibility = View.VISIBLE
                to.animate().rotationX(0f).setDuration(240L).setInterpolator(MainActivity.SNAPPY).start()
            }.start()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            NotifStore.watch(watcher)
            loadBirthdays(act) { refresh() }
            refresh()
            main.postDelayed(turn, 3500L)
        }

        override fun onDetachedFromWindow() {
            NotifStore.unwatch(watcher)
            main.removeCallbacks(turn)
            Wake.cancel(turn)
            super.onDetachedFromWindow()
        }
    }
}
