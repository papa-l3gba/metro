package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
 * sunrise and sunset under it, each with a small half-sun glyph. It stays put: no flipping to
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
        private val sunrise = text(true)
        private val sunset = text(true)
        private val sunRow = LinearLayout(act)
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

                sunRow.gravity = Gravity.CENTER_VERTICAL
                sunRow.alpha = 0.72f
                val sg = (th * 0.13f).toInt()
                sunRow.addView(SunGlyph(act, true), LinearLayout.LayoutParams(sg, sg))
                px(sunrise, 0.105f)
                sunrise.setPadding(dp(5f), 0, dp(16f), 0)
                sunRow.addView(sunrise)
                sunRow.addView(SunGlyph(act, false), LinearLayout.LayoutParams(sg, sg))
                px(sunset, 0.105f)
                sunset.setPadding(dp(5f), 0, 0, 0)
                sunRow.addView(sunset)
                val slp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
                slp.setMargins(side, 0, side, edge)
                addView(sunRow, slp)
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
            sunRow.visibility = if (sun == null) View.GONE else View.VISIBLE
            if (sun != null) {
                sunrise.text = clock.format(Date(sun.first))
                sunset.text = clock.format(Date(sun.second))
            }
        }

        companion object {
            const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    /** A half sun resting on the horizon, with rays and a small arrow: up for sunrise, down for sunset. */
    private class SunGlyph(ctx: Context, val up: Boolean) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val arc = RectF()
        private val arrow = Path()

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            val ox = (width - s) / 2f
            val oy = (height - s) / 2f
            p.strokeWidth = s * 0.075f
            val cx = ox + s / 2f
            val hy = oy + s * 0.78f // the horizon
            val r = s * 0.22f
            // horizon
            c.drawLine(ox + s * 0.06f, hy, ox + s * 0.94f, hy, p)
            // the half sun
            arc.set(cx - r, hy - r, cx + r, hy + r)
            c.drawArc(arc, 180f, 180f, false, p)
            // three short rays
            for (a in intArrayOf(180 + 25, 270, 360 - 25)) {
                val t = Math.toRadians(a.toDouble())
                val x1 = cx + cos(t).toFloat() * r * 1.45f
                val y1 = hy + sin(t).toFloat() * r * 1.45f
                val x2 = cx + cos(t).toFloat() * r * 1.85f
                val y2 = hy + sin(t).toFloat() * r * 1.85f
                c.drawLine(x1, y1, x2, y2, p)
            }
            // a little arrow at the top: up when the sun rises, down when it sets
            val ay = oy + s * 0.12f
            val ah = s * 0.1f
            arrow.reset()
            if (up) {
                arrow.moveTo(cx - ah, ay + ah)
                arrow.lineTo(cx, ay)
                arrow.lineTo(cx + ah, ay + ah)
            } else {
                arrow.moveTo(cx - ah, ay)
                arrow.lineTo(cx, ay + ah)
                arrow.lineTo(cx + ah, ay)
            }
            c.drawPath(arrow, p)
        }
    }
}
