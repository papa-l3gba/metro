package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
 * sunrise and sunset as a thin arc with the sun moving along it. It stays put: no flipping to
 * other pages, so the time is always on the tile.
 */
object ClockFace {

    private val shown = ArrayList<WeakReference<FaceView>>()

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
        private val arc = SunArc(act)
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
            val edge = (th * if (medium) 0.08f else 0.11f).toInt()

            // the time, big and thin, top left
            px(time, if (medium) 0.30f else if (full) 0.42f else 0.37f)
            val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
            tlp.setMargins(side, edge, side, 0)
            addView(time, tlp)

            // the date, lighter, bottom right
            px(date, if (medium) 0.085f else 0.105f)
            date.alpha = 0.72f
            date.gravity = Gravity.END
            val dlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END)
            dlp.setMargins(side, 0, side, edge)
            addView(date, dlp)

            if (medium) {
                // medium: the weather sits under the time
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (th * 0.15f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(g, g))
                px(temp, 0.15f)
                temp.setPadding(dp(5f), 0, 0, 0)
                row.addView(temp)
                val rlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
                rlp.setMargins(side, (th * 0.47f).toInt(), side, 0)
                addView(row, rlp)
            } else {
                // Four clean corners, Windows Phone style: time top left, weather top right,
                // sunrise and sunset bottom left, the date bottom right. Same margins everywhere,
                // and the two bottom lines share one size and shade so they read as a pair.
                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (th * 0.19f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(g, g))
                px(temp, if (full) 0.26f else 0.23f)
                temp.setPadding(dp(6f), 0, 0, 0)
                row.addView(temp)
                col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                px(desc, 0.085f)
                desc.alpha = 0.72f
                desc.gravity = Gravity.END
                desc.maxWidth = (tw * 0.42f).toInt()
                desc.setPadding(0, dp(3f), 0, 0)
                col.addView(desc, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.END })
                val clp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
                clp.setMargins(side, edge, side, 0)
                addView(col, clp)

                // the day as a thin arc: sunrise on the left, sunset on the right, the sun on it
                arc.alpha = 0.85f
                val slp = FrameLayout.LayoutParams((th * if (full) 1.25f else 0.95f).toInt(), (th * 0.34f).toInt(), Gravity.BOTTOM or Gravity.START)
                slp.setMargins(side, 0, side, (edge * 0.8f).toInt())
                addView(arc, slp)
                // the date line must not run into the sun times on narrow wide tiles
                date.maxWidth = (tw * if (full) 0.6f else 0.5f).toInt()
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
            arc.visibility = if (sun == null) View.GONE else View.VISIBLE
            if (sun != null) {
                val now2 = System.currentTimeMillis()
                val f = (now2 - sun.first).toFloat() / (sun.second - sun.first).coerceAtLeast(1L)
                arc.update(clock.format(Date(sun.first)), clock.format(Date(sun.second)), f)
            }
        }

        companion object {
            const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    /**
     * Sunrise and sunset, drawn light: a thin dotted half circle for the sun's path over a hairline
     * horizon, a small solid sun where it is now (only while it is up), and the two times in thin
     * type under the ends of the arc.
     */
    private class SunArc(ctx: Context) : View(ctx) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        private val oval = RectF()
        private var rise = ""
        private var fall = ""
        private var at = -1f

        fun update(up: String, down: String, f: Float) {
            rise = up
            fall = down
            at = if (f in 0f..1f) f else -1f
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val d = resources.displayMetrics.density
            txt.textSize = h * 0.30f
            val textH = txt.textSize
            val base = h - textH * 1.25f          // the horizon
            val tw1 = txt.measureText(rise)
            val tw2 = txt.measureText(fall)
            val left = tw1 / 2f
            val right = w - tw2 / 2f
            val r = ((right - left) / 2f).coerceAtMost(base * 0.95f)
            val cx = (left + right) / 2f
            // horizon hairline
            line.strokeWidth = d * 1f
            line.alpha = 90
            line.pathEffect = null
            c.drawLine(0f, base, w, base, line)
            // the sun's path, dotted
            line.strokeWidth = d * 1.4f
            line.alpha = 170
            line.pathEffect = android.graphics.DashPathEffect(floatArrayOf(d * 1.5f, d * 3.5f), 0f)
            oval.set(cx - r, base - r * 0.9f, cx + r, base + r * 0.9f)
            c.drawArc(oval, 180f, 180f, false, line)
            line.pathEffect = null
            // the sun, where it is now
            if (at >= 0f) {
                val a = Math.toRadians((180.0 + 180.0 * at))
                val sx = cx + (r * cos(a)).toFloat()
                val sy = base + (r * 0.9f * sin(a)).toFloat()
                dot.alpha = 255
                c.drawCircle(sx, sy, d * 4f, dot)
                dot.alpha = 70
                c.drawCircle(sx, sy, d * 7f, dot)
            }
            // the times under the two ends
            txt.alpha = 230
            c.drawText(rise, 0f, h - textH * 0.1f, txt)
            c.drawText(fall, w - tw2, h - textH * 0.1f, txt)
        }
    }
}
