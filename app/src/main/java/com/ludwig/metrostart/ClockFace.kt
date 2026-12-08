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
 * full date in lighter text bottom right, and on the right the weather (always there) with
 * sunrise and sunset as one quiet line under it. It stays put: no flipping to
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
        private val sunLine = LinearLayout(act)
        private val riseText = text(true)
        private val setText = text(true)
        private val ticker = Handler(Looper.getMainLooper())
        private val tick = object : Runnable {
            override fun run() {
                update()
                ticker.postDelayed(this, 15_000L)
            }
        }

        init {
            val full = size == 'f' || size == 'l'
            fun px(v: TextView, f: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, th * f / k)
            val side = dp(if (medium) 10f else 14f)
            val edge = (th * if (medium) 0.08f else 0.07f).toInt()

            if (medium) {
                // the time, big and thin, top left; the weather under it; the date bottom right
                px(time, 0.34f)
                val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                tlp.setMargins(side, edge, side, 0)
                addView(time, tlp)
                px(date, 0.085f)
                date.alpha = 0.72f
                date.gravity = Gravity.END
                val dlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END)
                dlp.setMargins(side, 0, side, edge)
                addView(date, dlp)
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (th * 0.15f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(g, g))
                px(temp, 0.15f)
                temp.setPadding(dp(5f), 0, 0, 0)
                row.addView(temp)
                val rlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                rlp.setMargins(side, (th * 0.50f).toInt(), side, 0)
                addView(row, rlp)
                watchWeather(row)
            } else {
                // Left: the time as large as the tile allows, the date right under it.
                // Right: the weather on top, then the day, then sunrise and sunset as one quiet line.
                val left = LinearLayout(act)
                left.orientation = LinearLayout.VERTICAL
                left.gravity = Gravity.CENTER_VERTICAL
                px(time, if (full) 0.56f else 0.52f)
                time.setPadding(0, 0, 0, 0)
                left.addView(time, LinearLayout.LayoutParams(WRAP, WRAP).also { it.setMargins(-dp(2f), 0, 0, 0) })
                px(date, if (full) 0.13f else 0.12f)
                date.alpha = 0.75f
                date.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                date.maxWidth = (tw * if (full) 0.58f else 0.6f).toInt()
                left.addView(date, LinearLayout.LayoutParams(WRAP, WRAP).also { it.topMargin = (th * 0.03f).toInt() })
                val llp = FrameLayout.LayoutParams(WRAP, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
                llp.setMargins(side, edge, side, edge)
                addView(left, llp)

                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                col.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (th * 0.2f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(g, g))
                px(temp, if (full) 0.28f else 0.25f)
                temp.setPadding(dp(6f), 0, 0, 0)
                row.addView(temp)
                col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                // sunrise and sunset: a small sun on the horizon going up, then one going down
                val sz = th * (if (full) 0.11f else 0.1f) / k
                sunLine.gravity = Gravity.CENTER_VERTICAL
                sunLine.alpha = 0.8f
                sunLine.setPadding(0, dp(5f), 0, 0)
                val gw = (sz * 1.7f).toInt()
                val gh = (sz * 1.25f).toInt()
                for ((up, tv) in listOf(true to riseText, false to setText)) {
                    sunLine.addView(SunGlyph(act, up), LinearLayout.LayoutParams(gw, gh).also {
                        it.setMargins(if (up) 0 else dp(12f), 0, dp(5f), 0)
                    })
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, sz)
                    sunLine.addView(tv)
                }
                for ((v, top) in listOf(desc to 4f)) {
                    px(v, if (full) 0.11f else 0.1f)
                    v.alpha = 0.72f
                    v.gravity = Gravity.END
                    v.maxWidth = (tw * 0.42f).toInt()
                    v.setPadding(0, dp(top), 0, 0)
                    col.addView(v, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                }
                col.addView(sunLine, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                val clp = FrameLayout.LayoutParams(WRAP, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END)
                clp.setMargins(side, edge, side, edge)
                addView(col, clp)
                watchWeather(col)
            }
            update()
        }

        private fun dp(v: Float) = (v * d).toInt()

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
            shown.removeAll { it.get() == null || it.get() === this }
        }

        fun update() {
            val now = Date()
            val lc = Locale.getDefault()
            val clock = SimpleDateFormat(if (DateFormat.is24HourFormat(act)) "HH:mm" else "h:mm", lc)
            time.text = clock.format(now)
            // "Tuesday, December 8, 2026", in the phone's own language
            date.text = if (medium) SimpleDateFormat("EEE d MMM", lc).format(now)
            else if (!fullRow) SimpleDateFormat("EEEE d MMMM", lc).format(now)
            else java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, lc).format(now)

            val w = act.weather
            when {
                !w.hasPlace() -> {
                    icon.setType(Icon.PARTLY)
                    temp.text = ""
                    desc.text = "tap to set your city"
                }
                !w.hasReading() -> {
                    icon.setType(Icon.CLOUD)
                    temp.text = "--°"
                    desc.text = act.shortCity()
                }
                else -> {
                    icon.setType(Weather.icon(w.code(), w.isDay()))
                    temp.text = "${w.temp()}°"
                    desc.text = "${Weather.describe(w.code())} · ${w.high()}° / ${w.low()}°"
                }
            }
            if (medium) return
            val sun = if (w.hasPlace()) {
                sunTimes(act.sp.getFloat("wxLat", 0f).toDouble(), act.sp.getFloat("wxLon", 0f).toDouble(), LocalDate.now())
            } else null
            sunLine.visibility = if (sun == null) View.GONE else View.VISIBLE
            if (sun != null) {
                riseText.text = clock.format(Date(sun.first))
                setText.text = clock.format(Date(sun.second))
            }
        }

        companion object {
            const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    /**
     * Sunrise or sunset in thin white lines, like the weather icons: a half sun sitting on the
     * horizon with three short rays, and a small chevron above it pointing up (rise) or down (set).
     */
    @SuppressLint("ViewConstructor")
    private class SunGlyph(ctx: android.content.Context, val up: Boolean) : View(ctx) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        private val oval = android.graphics.RectF()
        private val path = android.graphics.Path()

        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            p.strokeWidth = (h * 0.085f).coerceAtLeast(1.5f)
            val base = h * 0.86f
            val cx = w / 2f
            val r = h * 0.30f
            // horizon
            c.drawLine(w * 0.06f, base, w * 0.94f, base, p)
            // half sun
            oval.set(cx - r, base - r, cx + r, base + r)
            c.drawArc(oval, 180f, 180f, false, p)
            // rays: left, right and two diagonals
            val r1 = r * 1.45f
            val r2 = r * 1.9f
            for (deg in floatArrayOf(180f, 225f, 315f, 360f)) {
                val a = Math.toRadians(deg.toDouble())
                val cs = kotlin.math.cos(a).toFloat()
                val sn = kotlin.math.sin(a).toFloat()
                c.drawLine(cx + cs * r1, base + sn * r1 - if (deg == 180f || deg == 360f) p.strokeWidth else 0f,
                    cx + cs * r2, base + sn * r2 - if (deg == 180f || deg == 360f) p.strokeWidth else 0f, p)
            }
            // chevron over the sun: up for sunrise, down for sunset
            val ch = h * 0.13f
            val cy = h * 0.14f + ch / 2f
            path.reset()
            if (up) {
                path.moveTo(cx - ch * 1.3f, cy + ch / 2f)
                path.lineTo(cx, cy - ch / 2f)
                path.lineTo(cx + ch * 1.3f, cy + ch / 2f)
            } else {
                path.moveTo(cx - ch * 1.3f, cy - ch / 2f)
                path.lineTo(cx, cy + ch / 2f)
                path.lineTo(cx + ch * 1.3f, cy - ch / 2f)
            }
            c.drawPath(path, p)
        }
    }
}
