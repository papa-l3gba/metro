package com.ludwig.metrostart

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * The page left of Start (swipe right from Start): a Windows 10 Mobile style calendar. The month
 * as a grid of flat squares (today in the accent colour, a small bar under days with events),
 * then the agenda of the chosen day and the two weeks after it. It reads the phone's calendars,
 * so Google Calendar events are there as soon as the Google account has synced them. Tap an
 * event to open it in the calendar app, "+ new event" to add one there.
 */
@SuppressLint("ViewConstructor")
class CalendarPage(private val act: MainActivity) : FrameLayout(act) {

    class Event(
        val id: Long,
        val title: String,
        val begin: Long,
        val end: Long,
        val allDay: Boolean,
        val where: String?,
        val color: Int,
    )

    private val d = act.density
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val ease = PathInterpolator(0.1f, 0.9f, 0.2f, 1f)

    private var month: LocalDate = LocalDate.now().withDayOfMonth(1)
    private var selected: LocalDate = LocalDate.now()
    private var byDay: Map<Long, List<Event>> = emptyMap()
    private var loadGen = 0

    private val scroll = ScrollView(act)
    private val col = LinearLayout(act)
    private val title = TextView(act)
    private val grid = MonthView()
    private val agenda = LinearLayout(act)
    private val allow = TextView(act)

    init {
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(12), dp(16), dp(40))

        val small = TextView(act)
        small.text = "CALENDAR"
        small.setTextColor(MainActivity.DIM_TEXT)
        small.textSize = 14f
        col.addView(small)

        // month name with arrows to go back and forward
        val head = LinearLayout(act)
        head.gravity = Gravity.CENTER_VERTICAL
        title.setTextColor(Color.WHITE)
        title.textSize = 36f
        title.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        title.setOnClickListener { goTo(LocalDate.now()) }
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(arrow("‹") { changeMonth(-1) })
        head.addView(arrow("›") { changeMonth(1) })
        col.addView(head)

        // weekday letters over the grid, starting on the phone's first day of the week
        val days = LinearLayout(act)
        days.setPadding(0, dp(8), 0, dp(4))
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        for (i in 0 until 7) {
            val dow = first.plus(i.toLong())
            val t = TextView(act)
            t.text = dow.getDisplayName(TextStyle.SHORT, Locale.getDefault()).lowercase().take(2)
            t.setTextColor(MainActivity.DIM_TEXT)
            t.textSize = 13f
            t.setPadding(dp(4), 0, 0, 0)
            days.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        col.addView(days)
        col.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        allow.text = "allow calendar access to see your Google Calendar here"
        allow.setTextColor(Color.WHITE)
        allow.textSize = 16f
        allow.setBackgroundColor(NothingLook.accentOr(act.accent))
        allow.setPadding(dp(14), dp(12), dp(14), dp(12))
        allow.setOnClickListener {
            act.askPermission(Manifest.permission.READ_CALENDAR, MainActivity.REQ_CALENDAR, "calendar")
        }
        val alp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        alp.topMargin = dp(14)
        col.addView(allow, alp)

        agenda.orientation = LinearLayout.VERTICAL
        agenda.setPadding(0, dp(10), 0, 0)
        col.addView(agenda)

        val add = TextView(act)
        add.text = "+ new event"
        add.setTextColor(Color.WHITE)
        add.textSize = 18f
        add.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        add.setPadding(0, dp(16), 0, dp(8))
        add.setOnClickListener { newEvent() }
        col.addView(add)

        scroll.addView(col)
        addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        render()
    }

    private fun dp(v: Int) = (v * d).toInt()

    private fun arrow(s: String, go: () -> Unit) = TextView(act).apply {
        text = s
        setTextColor(Color.WHITE)
        textSize = 34f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), dp(4))
        setOnClickListener { go() }
    }

    private fun allowed() =
        act.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Called when the page comes into view and when Fenêtres comes back: re-reads the calendars. */
    /** Opening the page: the day squares turn in one after another, like the Start tiles. */
    fun arrive() = grid.turnIn()

    fun refresh() {
        val today = LocalDate.now()
        if (selected.isBefore(today.minusDays(1)) && month == selected.withDayOfMonth(1)) {
            // a new day started while the page was away: follow it
            selected = today
            month = today.withDayOfMonth(1)
        }
        render()
        load()
    }

    private fun goTo(day: LocalDate) {
        selected = day
        month = day.withDayOfMonth(1)
        render()
        load()
    }

    private fun changeMonth(by: Long) {
        month = month.plusMonths(by)
        selected = if (month == LocalDate.now().withDayOfMonth(1)) LocalDate.now() else month
        render()
        load()
        grid.alpha = 0f
        grid.translationX = dp(if (by > 0) 40 else -40).toFloat()
        grid.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(ease).start()
    }

    private fun gridStart(): LocalDate {
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        var s = month
        while (s.dayOfWeek != first) s = s.minusDays(1)
        return s
    }

    private fun millis(day: LocalDate): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Reads the events of the six weeks on screen and the two weeks of agenda, off the main thread. */
    private fun load() {
        if (!allowed()) return
        val gen = ++loadGen
        val from = minOf(gridStart(), selected)
        val to = maxOf(gridStart().plusDays(42), selected.plusDays(15))
        val start = millis(from)
        val end = millis(to)
        val app = act.applicationContext
        io.execute {
            val out = HashMap<Long, MutableList<Event>>()
            runCatching {
                val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
                ContentUris.appendId(b, start)
                ContentUris.appendId(b, end)
                val cols = arrayOf(
                    CalendarContract.Instances.EVENT_ID,
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END,
                    CalendarContract.Instances.ALL_DAY,
                    CalendarContract.Instances.EVENT_LOCATION,
                    CalendarContract.Instances.DISPLAY_COLOR,
                )
                val sel = CalendarContract.Instances.VISIBLE + "=1 AND " +
                    CalendarContract.Instances.STATUS + "!=" + CalendarContract.Instances.STATUS_CANCELED
                app.contentResolver.query(b.build(), cols, sel, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                    // the same event in two calendars (a holiday calendar subscribed twice) shows once
                    val seen = HashSet<String>()
                    while (c.moveToNext()) {
                        if (!seen.add("${c.getString(1)}|${c.getLong(2)}|${c.getInt(4)}")) continue
                        val allDay = c.getInt(4) == 1
                        var bg = c.getLong(2)
                        var en = c.getLong(3)
                        if (allDay) {
                            // all-day events are stored at UTC midnights: move them to local days
                            val off = TimeZone.getDefault().getOffset(bg)
                            bg -= off
                            en -= off
                        }
                        val e = Event(
                            c.getLong(0),
                            c.getString(1)?.takeIf { it.isNotBlank() } ?: "(no title)",
                            bg, en, allDay, c.getString(5)?.takeIf { it.isNotBlank() },
                            if (c.isNull(6)) NothingLook.accentOr(act.accent) else (c.getInt(6) or 0xFF000000.toInt()),
                        )
                        var day = Instant.ofEpochMilli(bg).atZone(zone).toLocalDate()
                        val last = Instant.ofEpochMilli((en - 1).coerceAtLeast(bg)).atZone(zone).toLocalDate()
                        var guard = 0
                        while (!day.isAfter(last) && guard++ < 62) {
                            out.getOrPut(day.toEpochDay()) { ArrayList() }.add(e)
                            day = day.plusDays(1)
                        }
                    }
                }
            }
            for (list in out.values) list.sortWith(compareBy<Event>({ !it.allDay }, { it.begin }))
            main.post {
                if (gen != loadGen) return@post
                byDay = out
                render()
            }
        }
    }

    private fun render() {
        val lc = Locale.getDefault()
        val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, lc).lowercase(lc)
        title.text = if (month.year == LocalDate.now().year) name else "$name ${month.year}"
        val ok = allowed()
        allow.visibility = if (ok) View.GONE else View.VISIBLE
        grid.invalidate()
        grid.requestLayout()
        agenda.removeAllViews()
        if (!ok) return
        val tf = DateFormat.getTimeFormat(act)
        var shown = 0
        var day = selected
        for (i in 0 until 15) {
            val evs = byDay[day.toEpochDay()].orEmpty()
            if (evs.isNotEmpty() || i == 0) {
                agenda.addView(dayHeader(day))
                if (evs.isEmpty()) agenda.addView(nothing())
                for (e in evs) {
                    agenda.addView(eventRow(e, tf))
                    shown++
                }
            }
            day = day.plusDays(1)
        }
        if (shown == 0 && agenda.childCount <= 2) {
            agenda.addView(nothing("nothing in the next two weeks"))
        }
    }

    private fun dayHeader(day: LocalDate): View {
        val lc = Locale.getDefault()
        val today = LocalDate.now()
        val t = TextView(act)
        t.text = when (day) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            else -> {
                val dow = day.dayOfWeek.getDisplayName(TextStyle.FULL, lc).lowercase(lc)
                val mon = day.month.getDisplayName(TextStyle.FULL, lc).lowercase(lc)
                "$dow ${day.dayOfMonth} $mon"
            }
        }
        t.setTextColor(NothingLook.textAccentOr(act.accent))
        t.textSize = 16f
        t.setPadding(0, dp(16), 0, dp(4))
        return t
    }

    private fun nothing(s: String = "nothing planned") = TextView(act).apply {
        text = s
        setTextColor(MainActivity.DIM_TEXT)
        textSize = 16f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun eventRow(e: Event, tf: java.text.DateFormat): View {
        val row = LinearLayout(act)
        row.setPadding(0, dp(6), 0, dp(6))
        val bar = View(act)
        bar.setBackgroundColor(e.color)
        row.addView(bar, LinearLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT))
        val txt = LinearLayout(act)
        txt.orientation = LinearLayout.VERTICAL
        txt.setPadding(dp(12), 0, 0, 0)
        val name = TextView(act)
        name.text = e.title
        name.setTextColor(Color.WHITE)
        name.textSize = 20f
        name.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        name.setSingleLine(true)
        name.ellipsize = TextUtils.TruncateAt.END
        txt.addView(name)
        val time = TextView(act)
        val whenTxt = if (e.allDay) "all day" else tf.format(Date(e.begin)) + " – " + tf.format(Date(e.end))
        time.text = if (e.where != null) "$whenTxt · ${e.where}" else whenTxt
        time.setTextColor(0xFFBDBDBD.toInt())
        time.textSize = 14f
        time.setSingleLine(true)
        time.ellipsize = TextUtils.TruncateAt.END
        txt.addView(time)
        row.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { v -> openEvent(e, v) }
        return row
    }

    private fun openEvent(e: Event, from: View) {
        val i = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        act.startFrom(i, from, "no calendar app found")
    }

    private fun newEvent() {
        val at = selected.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, at + 3_600_000L)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        act.startFrom(i, null, "no calendar app found")
    }

    // ------------------------------------------------------------------ the month grid

    /** Six weeks of flat squares. Today is filled with the accent, the chosen day has a white frame. */
    private inner class MonthView : View(act) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        private val r = RectF()
        private val gap = 3f * d

        /** Row height to cell width: tall squares so the month fills most of the page (Ludwig: bigger). */
        private val ROW = 1.3f

        // ---- turn-in: each day square swings in on its own, like a Start tile (WpMotion)
        private val cam = Camera()
        private val mtx = Matrix()
        private val turnEase = PathInterpolator(0.1f, 0.9f, 0.2f, 1f)
        private var turnFrom = 0L

        /** The squares turn in, top rows first, the same way the tiles do on Start. */
        fun turnIn() {
            if (!WpMotion.enabled) return
            turnFrom = SystemClock.uptimeMillis()
            invalidate()
        }

        /** Where the hinge is: the left edge of the screen, in this view's x. */
        private fun hingeX(): Float {
            var x = 0f
            var v: View = this
            while (v !== this@CalendarPage) {
                x += v.left
                val p = v.parent as? View ?: break
                x -= p.scrollX
                v = p
            }
            return -x
        }

        /** How far square [i] has turned in, 0 hidden to 1 in place. */
        private fun turned(i: Int, now: Long): Float {
            if (turnFrom == 0L) return 1f
            val delay = minOf((i / 7) * 32L + (i % 7) * 12L, 220L)
            val t = ((now - turnFrom - delay) / 320f).coerceIn(0f, 1f)
            return turnEase.getInterpolation(t)
        }

        private fun cell(): Float = (width - gap * 6) / 7f
        private fun rowH(): Float = cell() * ROW

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val c = (w - gap * 6) / 7f
            setMeasuredDimension(w, (c * ROW * 6 + gap * 5).toInt() + 1)
        }

        override fun onDraw(cv: Canvas) {
            val c = cell()
            val h = rowH()
            val start = gridStart()
            val today = LocalDate.now()
            txt.textSize = c * 0.34f
            val now = SystemClock.uptimeMillis()
            val hx = if (turnFrom != 0L) hingeX() else 0f
            var turning = false
            for (i in 0 until 42) {
                val day = start.plusDays(i.toLong())
                val x = (i % 7) * (c + gap)
                val y = (i / 7) * (h + gap)
                val e = turned(i, now)
                if (e < 1f) turning = true
                if (e <= 0.01f) continue // not started yet: hidden, like a tile before it turns
                val saved = cv.save()
                if (e < 1f) {
                    cam.save()
                    cam.setLocation(0f, 0f, -75f)
                    cam.rotateY(80f * (1f - e))
                    cam.getMatrix(mtx)
                    cam.restore()
                    val cy = y + h / 2f
                    val sc = 0.86f + 0.14f * e
                    mtx.preTranslate(-hx, -cy)
                    mtx.postScale(sc, sc)
                    mtx.postTranslate(hx, cy)
                    cv.concat(mtx)
                }
                val fade = (e * 255f).toInt().coerceIn(0, 255)
                r.set(x, y, x + c, y + h)
                val inMonth = day.month == month.month
                val isToday = day == today
                p.style = Paint.Style.FILL
                p.color = when {
                    isToday -> NothingLook.accentOr(act.accent)
                    inMonth -> 0xFF1F1F1F.toInt()
                    else -> 0xFF101010.toInt()
                }
                p.alpha = fade
                cv.drawRect(r, p)
                if (day == selected && !isToday) {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 2f * d
                    p.color = Color.WHITE
                    p.alpha = fade
                    cv.drawRect(r.left + d, r.top + d, r.right - d, r.bottom - d, p)
                }
                txt.color = if (inMonth || isToday) Color.WHITE else 0xFF5A5A5A.toInt()
                txt.alpha = fade
                cv.drawText(day.dayOfMonth.toString(), x + c * 0.1f, y + c * 0.42f, txt)
                // a short bar per event (up to three) along the bottom of the square
                val evs = byDay[day.toEpochDay()].orEmpty()
                if (evs.isNotEmpty()) {
                    p.style = Paint.Style.FILL
                    val n = minOf(3, evs.size)
                    val bw = (c - c * 0.2f - (n - 1) * 2f * d) / n
                    for (k in 0 until n) {
                        p.color = if (isToday) Color.WHITE else evs[k].color
                        p.alpha = if (!inMonth && !isToday) 110 * fade / 255 else fade
                        val bx = x + c * 0.1f + k * (bw + 2f * d)
                        cv.drawRect(bx, y + h - c * 0.16f, bx + bw, y + h - c * 0.16f + 3f * d, p)
                    }
                }
                cv.restoreToCount(saved)
            }
            if (turning) postInvalidateOnAnimation() else turnFrom = 0L
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) return true
            if (ev.actionMasked != MotionEvent.ACTION_UP) return true
            val c = cell()
            val cx = (ev.x / (c + gap)).toInt().coerceIn(0, 6)
            val cy = (ev.y / (rowH() + gap)).toInt().coerceIn(0, 5)
            val day = gridStart().plusDays((cy * 7 + cx).toLong())
            performClick()
            if (day.month != month.month) {
                goTo(day)
            } else {
                selected = day
                render()
                if (byDay.isEmpty()) load()
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }
}
