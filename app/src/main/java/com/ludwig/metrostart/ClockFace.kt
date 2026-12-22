package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * The clock tile's face, Windows Phone style (Ludwig's picture): the big thin time top left, the
 * full date bottom left, and on the right the weather (always there) with the next sunrise or
 * sunset, over a background that follows the sky (SkyColors). It stays put: no flipping to
 * other pages, so the time is always on the tile.
 */
object ClockFace {

    private val shown = ArrayList<WeakReference<FaceView>>()

    /** When a finger last came down on the weather part of a clock face. */
    private var weatherDownAt = 0L

    /** The tap that just happened on the clock tile was on the weather: open the forecast. */
    @JvmStatic
    fun weatherTapped(): Boolean {
        val hit = android.os.SystemClock.uptimeMillis() - weatherDownAt < 1500L
        weatherDownAt = 0L
        return hit
    }

    /** When a finger last came down on the date of a clock face. */
    private var dateDownAt = 0L

    /** The tap that just happened on the clock tile was on the date: open the calendar. */
    @JvmStatic
    fun dateTapped(): Boolean {
        val hit = android.os.SystemClock.uptimeMillis() - dateDownAt < 1500L
        dateDownAt = 0L
        return hit
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun watchDate(v: View) {
        v.setOnTouchListener { _, ev ->
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) dateDownAt = android.os.SystemClock.uptimeMillis()
            else if (ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL) dateDownAt = 0L
            false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun watchWeather(v: View) {
        // only notes the touch; the tile still gets it (tap, tilt, hold to edit)
        v.setOnTouchListener { _, ev ->
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) weatherDownAt = android.os.SystemClock.uptimeMillis()
            else if (ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL) weatherDownAt = 0L
            false
        }
    }

    /** The face for a medium, wide or full row clock tile. [k] undoes the grid's text shrink. */
    @JvmStatic
    fun view(act: MainActivity, size: Char, tw: Int, th: Int, k: Float): View = FaceView(act, size, tw, th, k)

    /** New weather or a new minute: every face redraws. */
    @JvmStatic
    fun refresh() {
        shown.removeAll { it.get() == null }
        shown.forEach { it.get()?.update() }
        WeatherFace.refreshAll() // the clock tile's weather card (notification tile mode)
    }

    /** Sunrise and sunset (epoch ms) for [date] at [lat], [lon], or null on polar days and nights. */
    fun sunTimes(lat: Double, lon: Double, date: LocalDate): Pair<Long, Long>? {
        val rad = PI / 180.0
        val n = (date.toEpochDay() - 10957L).toDouble() // days since 1 January 2000
        val jStar = n - lon / 360.0
        val m = (357.5291 + 0.98560028 * jStar).mod(360.0)
        val c = 1.9148 * sin(m * rad) + 0.02 * sin(2 * m * rad) + 0.0003 * sin(3 * m * rad)
        val lambda = (m + c + 180.0 + 102.9372).mod(360.0)
        val transit = 2451545.0 + jStar + 0.0053 * sin(m * rad) - 0.0069 * sin(2 * lambda * rad)
        val decl = asin(sin(lambda * rad) * sin(23.4397 * rad))
        val cosW = (sin(-0.833 * rad) - sin(lat * rad) * sin(decl)) / (cos(lat * rad) * cos(decl))
        if (abs(cosW) > 1.0) return null
        val w = acos(cosW) / rad
        fun ms(j: Double) = ((j - 2440587.5) * 86_400_000.0).toLong()
        return ms(transit - w / 360.0) to ms(transit + w / 360.0)
    }

    @SuppressLint("ViewConstructor")
    private class FaceView(val act: MainActivity, size: Char, tw: Int, val th: Int, k: Float) : FrameLayout(act) {
        private val d = act.density
        private val medium = size == 'm'
        private val fullRow = size == 'f' || size == 'l'
        private val time = text(true)
        private val date = text(false)
        private val temp = text(true)
        private val desc = text(true)
        private val icon = Icon(act, Icon.PARTLY, 0f)
        private val wxIcon = WxIcon(act)
        private val sunLine = text(true)
        private var tall = false
        private var skyShown: IntArray? = null
        // the next hours as small columns, bottom right, only when the tile has room for them
        private val strip = LinearLayout(act)
        private val stripDivider = View(act)
        private var stripCols = 0
        private var stripBase = 0f
        private var stripKey = ""
        private val ticker = Handler(Looper.getMainLooper())
        private val tick = object : Runnable {
            override fun run() {
                update()
                // hidden Start: no ticking, the clock updates the moment you come back
                if (act.resumed) ticker.postDelayed(this, 15_000L) else Wake.park(ticker, this, 0L)
            }
        }

        /** The nothing style: dot-matrix time, small uppercase monospace date with a red dot. */
        private val nothing = NothingLook.enabled

        init {
            if (nothing) buildNothing(tw, th, k) else buildWindows(size, tw, th, k)
            update()
        }

        private fun buildNothing(tw: Int, th: Int, k: Float) {
            val dots = NothingLook.dotsFont(this)
            val mono = NothingLook.monoFont(this)
            val ink = NothingLook.ink()
            val pad = dp(if (medium) 12f else 16f)
            listOf(time, date, temp, desc, sunLine).forEach { it.setTextColor(ink) }
            icon.setColor(ink)
            time.typeface = dots ?: Typeface.create("monospace", Typeface.BOLD)
            time.includeFontPadding = false
            time.setPadding(0, 0, 0, 0)
            listOf(date, temp, desc, sunLine).forEach { v ->
                v.typeface = mono ?: Typeface.MONOSPACE
                v.isAllCaps = true
                v.letterSpacing = 0.04f
            }
            date.alpha = 0.75f
            // the date line: a small red dot, then the date (Nothing's widget)
            val dateRow = LinearLayout(act)
            dateRow.gravity = Gravity.CENTER_VERTICAL
            val dot = View(act)
            dot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(NothingLook.RED)
            }
            val ds = dp(5f)
            dateRow.addView(dot, LinearLayout.LayoutParams(ds, ds).also { it.rightMargin = dp(6f) })
            dateRow.addView(date)
            val dlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
            dlp.setMargins(pad, 0, pad, pad)
            addView(dateRow, dlp)
            watchDate(dateRow)
            if (medium) {
                // hours over minutes, big, like the dot clock on Nothing phones
                time.setSingleLine(false)
                time.maxLines = 2
                time.setLineSpacing(0f, 0.86f)
                time.setTextSize(TypedValue.COMPLEX_UNIT_PX, th * 0.33f / k)
                val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                tlp.setMargins(pad, pad, 0, 0)
                addView(time, tlp)
                date.setTextSize(TypedValue.COMPLEX_UNIT_PX, th * 0.1f / k)
                temp.setTextSize(TypedValue.COMPLEX_UNIT_PX, th * 0.13f / k)
                val wlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
                wlp.setMargins(0, pad, pad, 0)
                addView(temp, wlp)
                watchWeather(temp)
            } else {
                val base = minOf(th.toFloat(), tw * 0.34f)
                time.setSingleLine(true)
                time.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 0.5f / k)
                val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                tlp.setMargins(pad, pad, 0, 0)
                addView(time, tlp)
                val dMax = (base * 0.15f).toInt().coerceAtLeast(2)
                date.setTextSize(TypedValue.COMPLEX_UNIT_PX, dMax.toFloat())
                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                col.gravity = Gravity.END
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (base * 0.22f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(g, g))
                temp.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 0.24f / k)
                temp.setPadding(dp(6f), 0, 0, 0)
                row.addView(temp)
                col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                val sunW = (tw * 0.66f).toInt() - pad
                desc.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * 0.12f / k)
                // full strength so the red accents stay true red; NothingAccent dims the words
                desc.alpha = 1f
                desc.gravity = Gravity.END
                desc.setSingleLine(true)
                desc.maxWidth = sunW
                desc.setPadding(0, dp(6f), 0, 0)
                col.addView(desc, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                val sMax = (base * 0.11f).toInt().coerceAtLeast(2)
                sunLine.alpha = 1f
                sunLine.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                sunLine.setSingleLine(true)
                sunLine.setAutoSizeTextTypeUniformWithConfiguration((sMax * 0.6f).toInt().coerceAtLeast(1), sMax, 1, TypedValue.COMPLEX_UNIT_PX)
                col.addView(sunLine, LinearLayout.LayoutParams(sunW, (sMax * 1.35f).toInt()).also {
                    it.gravity = Gravity.END
                    it.topMargin = dp(4f)
                })
                val clp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
                clp.setMargins(0, pad, pad, 0)
                addView(col, clp)
                watchWeather(col)
            }
        }

        private fun buildWindows(size: Char, tw: Int, th: Int, k: Float) {
            val full = size == 'f' || size == 'l'
            fun px(v: TextView, f: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, th * f / k)
            val side = dp(if (medium) 10f else 14f)
            val edge = (th * if (medium) 0.08f else 0.07f).toInt()

            time.fontFeatureSettings = "tnum"
            temp.fontFeatureSettings = "tnum"
            temp.letterSpacing = -0.03f
            temp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

            if (medium) {
                // modern 2x2: bold regular time top left, compact weather bottom left, date bottom right
                px(time, 0.34f)
                time.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                time.letterSpacing = -0.02f
                val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                tlp.setMargins(side, edge, side, 0)
                addView(time, tlp)
                px(date, 0.085f)
                date.alpha = 0.92f
                date.gravity = Gravity.END
                val dlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END)
                dlp.setMargins(side, 0, side, edge)
                addView(date, dlp)
                watchDate(date)
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (th * 0.23f).toInt()
                row.addView(wxIcon, LinearLayout.LayoutParams(g, g))
                px(temp, 0.155f)
                temp.setPadding(dp(4f), 0, 0, 0)
                row.addView(temp)
                val rlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
                rlp.setMargins(side - dp(2f), 0, side, edge - dp(2f))
                addView(row, rlp)
                watchWeather(row)
            } else {
                // Sizes follow the tile's width too (Ludwig: a taller clock must still fit).
                val base = minOf(th.toFloat(), tw * 0.34f)
                fun bx(v: TextView, f: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, base * f / k)
                // four corners, like Samsung's clock widgets: time top left, the whole date bottom
                // left, weather top right, sunrise/sunset bottom right in line with the date.
                val pad = dp(18f)
                val padV = (th * 0.1f).toInt()
                val gap = dp(14f)
                val leftW = (tw - 2 * pad - gap) / 2
                val sunW = tw - 2 * pad - gap - leftW
                // a tall tile also has room for the next hours, bottom right
                tall = th - 2 * padV >= base * 1.02f + dp(28f)

                bx(time, if (full) 0.58f else 0.53f)
                // crisp modern medium weight, tight tracking, tabular digits
                time.typeface = TileFont.regular(time) ?: Typeface.create("sans-serif-medium", Typeface.NORMAL)
                time.letterSpacing = -0.025f
                time.setPadding(0, 0, 0, 0)
                time.setSingleLine(true)
                time.includeFontPadding = false
                val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                tlp.setMargins(pad - dp(2f), padV, 0, 0)
                addView(time, tlp)

                date.alpha = 0.95f
                date.typeface = TileFont.regular(date) ?: Typeface.create("sans-serif", Typeface.NORMAL)
                // the whole date always shows: it shrinks a little rather than being cut
                // (autosized text ignores the tile's later text scaling, so no / k here)
                val dMax = (base * (if (full) 0.135f else 0.125f)).toInt().coerceAtLeast(2)
                fitOneLine(date, dMax, 0.55f)
                date.gravity = Gravity.BOTTOM or Gravity.START
                val dlp = FrameLayout.LayoutParams(leftW, (dMax * LINE).toInt(), Gravity.BOTTOM or Gravity.START)
                dlp.setMargins(pad, 0, 0, padV)
                addView(date, dlp)
                watchDate(date)

                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                col.gravity = Gravity.END
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (base * 0.38f).toInt()
                row.addView(wxIcon, LinearLayout.LayoutParams(g, g))
                bx(temp, if (full) 0.31f else 0.27f)
                temp.setPadding(dp(4f), 0, 0, 0)
                row.addView(temp)
                col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                // one line: what it is, high / low (Ludwig: less text)
                val wMax = (base * (if (full) 0.13f else 0.12f)).toInt().coerceAtLeast(2)
                desc.alpha = 1f
                desc.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                fitOneLine(desc, wMax, 0.55f)
                col.addView(desc, LinearLayout.LayoutParams(sunW, (wMax * LINE).toInt()).also { it.topMargin = dp(2f) })
                val sMax = (base * (if (full) 0.11f else 0.10f)).toInt().coerceAtLeast(2)
                sunLine.alpha = 0.92f
                fitOneLine(sunLine, sMax, 0.55f)
                if (tall) {
                    sunLine.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    col.addView(sunLine, LinearLayout.LayoutParams(sunW, (sMax * LINE).toInt()))
                } else {
                    sunLine.gravity = Gravity.BOTTOM or Gravity.END
                    val sulp = FrameLayout.LayoutParams(sunW, (sMax * LINE).toInt(), Gravity.BOTTOM or Gravity.END)
                    sulp.setMargins(0, 0, pad, padV)
                    addView(sunLine, sulp)
                    watchWeather(sunLine)
                }
                val clp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
                clp.setMargins(0, padV, pad, 0)
                addView(col, clp)
                watchWeather(col)

                if (!tall) return
                // hourly strip in the free bottom-right corner, in line with the date
                stripBase = base / k
                strip.orientation = LinearLayout.HORIZONTAL
                strip.gravity = Gravity.END or Gravity.BOTTOM
                val stripW = sunW
                stripCols = (stripW / (base * 0.21f)).toInt().coerceIn(3, 5)
                stripDivider.setBackgroundColor(0x26FFFFFF)
                stripDivider.visibility = View.INVISIBLE
                val dvlp = FrameLayout.LayoutParams(stripW, maxOf(1, (d * 0.8f).toInt()), Gravity.BOTTOM or Gravity.END)
                dvlp.setMargins(0, 0, pad, padV + dp(46f))
                addView(stripDivider, dvlp)
                val slp = FrameLayout.LayoutParams(stripW, WRAP, Gravity.BOTTOM or Gravity.END)
                slp.setMargins(0, 0, pad, padV)
                strip.visibility = View.INVISIBLE
                addView(strip, slp)
                watchWeather(strip)
                // never squeezed: if it would touch the weather above, it stays hidden
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    val fits = strip.childCount > 0 && strip.top >= col.bottom + dp(10f)
                    val want = if (fits) View.VISIBLE else View.INVISIBLE
                    if (strip.visibility != want) strip.post {
                        strip.visibility = want
                        stripDivider.y = (strip.top - dp(5f)).toFloat()
                        stripDivider.visibility = want
                    } else if (fits) {
                        stripDivider.y = (strip.top - dp(5f)).toFloat()
                    }
                }
            }
        }

        private fun dp(v: Float) = (v * d).toInt()

        /**
         * One line that shrinks from [max] px until all of it fits its box. Not setSingleLine:
         * that lets the text run on sideways, so Android thinks it always fits and cuts it.
         */
        private fun fitOneLine(v: TextView, max: Int, minShare: Float) {
            v.isSingleLine = false
            v.maxLines = 1
            v.setHorizontallyScrolling(false)
            v.setPadding(0, 0, 0, 0)
            v.setAutoSizeTextTypeUniformWithConfiguration(
                (max * minShare).toInt().coerceIn(1, max - 1), max, 1, TypedValue.COMPLEX_UNIT_PX,
            )
        }

        private fun text(light: Boolean) = TextView(act).apply {
            setTextColor(Color.WHITE)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            typeface = Typeface.create(if (light) "sans-serif-light" else "sans-serif", Typeface.NORMAL)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            shown.add(WeakReference(this))
            ticker.removeCallbacks(tick)
            ticker.post(tick)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            ticker.removeCallbacks(tick)
            Wake.cancel(tick)
            shown.removeAll { it.get() == null || it.get() === this }
        }

        fun update() {
            val now = Date()
            val lc = Locale.getDefault()
            val clock = SimpleDateFormat(if (DateFormat.is24HourFormat(act)) "HH:mm" else "h:mm", lc)
            time.text = if (nothing) NothingAccent.time(if (medium) clock.format(now).replace(":", "\n") else clock.format(now))
            else clock.format(now)
            // "Tuesday, December 8" (no year, like Samsung's widgets), in the phone's own language
            date.text = if (nothing) SimpleDateFormat("EEE d MMM", lc).format(now)
            else if (medium) SimpleDateFormat("EEE d MMM", lc).format(now)
            else if (!fullRow) SimpleDateFormat("EEEE d MMMM", lc).format(now)
            else SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(lc, "EEEEMMMMd"), lc).format(now)

            val w = act.weather
            when {
                !w.hasPlace() -> {
                    icon.setType(Icon.PARTLY)
                    wxIcon.kind = Icon.PARTLY
                    wxIcon.invalidate()
                    temp.text = ""
                    desc.text = if (nothing) "set city" else "tap to set your city"
                }
                !w.hasReading() -> {
                    icon.setType(Icon.CLOUD)
                    wxIcon.kind = Icon.CLOUD
                    wxIcon.invalidate()
                    temp.text = "--°"
                    desc.text = act.shortCity()
                }
                else -> {
                    val kind = Weather.icon(w.code(), w.isDay())
                    icon.setType(kind)
                    wxIcon.kind = kind
                    wxIcon.invalidate()
                    temp.text = if (nothing) NothingAccent.temp("${w.temp()}°") else "${w.temp()}°"
                    desc.text = if (nothing) NothingAccent.weather(Weather.describe(w.code()), "${w.high()}°", "${w.low()}°")
                    else "${Weather.describe(w.code())} ${w.high()}° / ${w.low()}°"
                }
            }
            val lat = act.sp.getFloat("wxLat", 0f).toDouble()
            val lon = act.sp.getFloat("wxLon", 0f).toDouble()
            val sun = if (w.hasPlace()) sunTimes(lat, lon, LocalDate.now()) else null
            if (!nothing) paintSky(now.time, sun, w)
            if (medium) return
            sunLine.visibility = if (sun == null) View.GONE else View.VISIBLE
            // plain and quiet, in the same light type as the line above (Ludwig: no sun icons)
            if (sun != null && nothing) sunLine.text = NothingAccent.sun(clock.format(Date(sun.first)), clock.format(Date(sun.second)))
            else if (sun != null) {
                // only the next one: sunset during the day, else the coming sunrise
                sunLine.text = when {
                    now.time < sun.first -> "sunrise ${clock.format(Date(sun.first))}"
                    now.time < sun.second -> "sunset ${clock.format(Date(sun.second))}"
                    else -> {
                        val next = sunTimes(lat, lon, LocalDate.now().plusDays(1)) ?: sun
                        "sunrise ${clock.format(Date(next.first))}"
                    }
                }
            }
            fillStrip(if (w.hasPlace()) HourlyWx.next(act.sp, stripCols) else emptyList())
        }

        /** The sky behind the clock. Glass and picture tiles keep their own see-through look. */
        private fun paintSky(now: Long, sun: Pair<Long, Long>?, w: Weather) {
            val show = ClockSky.on(act.sp) && w.hasPlace() && w.hasReading() && SkyColors.shows(act.glass, act.windowTiles, act.wall)
            val colors = if (show) SkyColors.at(now, sun, w.isDay(), w.code()) else null
            if (colors.contentEquals(skyShown)) return
            skyShown = colors
            background = if (colors == null) null else TileCorners.gradient(colors, Corners.tile(act))
        }

        private fun fillStrip(hours: List<HourlyWx.Hour>) {
            val h24 = DateFormat.is24HourFormat(act)
            val cal = java.util.Calendar.getInstance()
            val key = hours.joinToString(",") { "${it.at}:${it.code}:${it.temp}" } + h24
            if (key == stripKey) return
            stripKey = key
            strip.removeAllViews()
            if (stripCols == 0) return
            val b = stripBase
            hours.forEach { hr ->
                cal.timeInMillis = hr.at
                val hh = cal.get(java.util.Calendar.HOUR_OF_DAY)
                val cell = LinearLayout(act)
                cell.orientation = LinearLayout.VERTICAL
                cell.gravity = Gravity.CENTER_HORIZONTAL
                val label = text(false)
                label.text = if (h24) "${hh}h" else "${if (hh % 12 == 0) 12 else hh % 12}${if (hh < 12) "a" else "p"}"
                label.setTextSize(TypedValue.COMPLEX_UNIT_PX, b * 0.070f)
                label.alpha = 0.65f
                cell.addView(label)
                val g = (b * 0.13f).toInt()
                if (nothing) {
                    val ic = Icon(act, Weather.icon(hr.code, hr.day), 0f)
                    cell.addView(ic, LinearLayout.LayoutParams(g, g).also {
                        it.topMargin = dp(2f)
                        it.bottomMargin = dp(1f)
                    })
                } else {
                    val ic = WxIcon(act, Weather.icon(hr.code, hr.day))
                    cell.addView(ic, LinearLayout.LayoutParams(g, g).also {
                        it.topMargin = dp(2f)
                        it.bottomMargin = dp(1f)
                    })
                }
                val t = text(false)
                t.text = "${hr.temp}°"
                t.fontFeatureSettings = "tnum"
                t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                t.setTextSize(TypedValue.COMPLEX_UNIT_PX, b * 0.088f)
                cell.addView(t)
                strip.addView(cell, LinearLayout.LayoutParams(0, WRAP, 1f))
            }
            requestLayout()
        }

        companion object {
            const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

            /** Height of a one-line box for its text size: room for every font's line. */
            const val LINE = 1.4f
        }
    }
}
