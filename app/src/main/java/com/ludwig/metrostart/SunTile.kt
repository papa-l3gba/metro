package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
 * The day tile: the time, today's weather (always, never flipping away) and when the sun comes up
 * and goes down, with a thin day line where a dot moves from sunrise to sunset. Windows Phone
 * style: flat colour, thin lowercase type. Sun times are worked out on the phone from the weather
 * city, so they need no extra download.
 */
object SunTile {

    const val KEY = "day"

    private val shown = ArrayList<WeakReference<TileView>>()

    @JvmStatic
    fun build(act: MainActivity, t: FrameLayout, size: Char, tw: Int, th: Int) {
        val v = TileView(act, size, tw, th)
        t.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** New weather arrived (or the city changed): every day tile redraws. */
    @JvmStatic
    fun refresh() {
        shown.removeAll { it.get() == null }
        shown.forEach { it.get()?.update() }
    }

    /** Tap: choose a city first if there is none, else open the clock app. */
    @JvmStatic
    fun tap(act: MainActivity, tile: View) {
        if (!act.weather.hasPlace()) {
            act.showCityPicker()
            return
        }
        act.startFrom(
            android.content.Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            tile, null,
        )
    }

    // ------------------------------------------------------------------ sun maths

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

    // ------------------------------------------------------------------ the tile

    @SuppressLint("ViewConstructor")
    private class TileView(val act: MainActivity, val size: Char, tw: Int, val th: Int) : FrameLayout(act) {
        private val d = act.density
        private val small = size == 's'
        private val medium = size == 'm'
        private val time = text(true)
        private val day = text(true)
        private val temp = text(true)
        private val desc = text(true)
        private val icon = Icon(act, Icon.PARTLY, 0f)
        private val line = DayLine(act)
        private val sunrise = text(false)
        private val sunset = text(false)
        private val ticker = Handler(Looper.getMainLooper())
        private val tick = object : Runnable {
            override fun run() {
                update()
                ticker.postDelayed(this, 20_000L)
            }
        }

        init {
            val pad = dp(if (small) 6f else 10f)
            if (small) {
                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                col.gravity = Gravity.CENTER
                val g = (th * 0.42f).toInt()
                col.addView(icon, LinearLayout.LayoutParams(g, g))
                px(temp, th * 0.24f)
                col.addView(temp)
                addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            } else {
                // top left: the time, big and thin, with the day under it
                val left = LinearLayout(act)
                left.orientation = LinearLayout.VERTICAL
                px(time, th * if (medium) 0.24f else 0.30f)
                left.addView(time)
                px(day, th * if (medium) 0.075f else 0.085f)
                day.alpha = 0.9f
                left.addView(day)
                val llp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                llp.setMargins(pad, (pad * 0.6f).toInt(), pad, 0)
                addView(left, llp)

                // the weather, always on the tile: top right on wide tiles, middle on medium ones
                val wx = LinearLayout(act)
                wx.orientation = LinearLayout.VERTICAL
                wx.gravity = if (medium) Gravity.START else Gravity.END
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val g = (th * if (medium) 0.17f else 0.22f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(g, g))
                px(temp, th * if (medium) 0.17f else 0.22f)
                temp.setPadding(dp(4f), 0, 0, 0)
                row.addView(temp)
                wx.addView(row)
                px(desc, th * if (medium) 0.07f else 0.08f)
                desc.alpha = 0.9f
                wx.addView(desc)
                val wlp = if (medium) {
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START)
                        .also { it.setMargins(pad, (th * 0.14f).toInt(), pad, 0) }
                } else {
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
                        .also { it.setMargins(pad, pad, pad, 0) }
                }
                addView(wx, wlp)

                // bottom: sunrise, the day line with the sun on it, sunset
                val bottom = LinearLayout(act)
                bottom.gravity = Gravity.CENTER_VERTICAL
                px(sunrise, th * if (medium) 0.07f else 0.075f)
                px(sunset, th * if (medium) 0.07f else 0.075f)
                bottom.addView(sunrise)
                val lh = (th * 0.12f).toInt()
                val lineLp = LinearLayout.LayoutParams(0, lh, 1f)
                lineLp.setMargins(dp(6f), 0, dp(6f), 0)
                bottom.addView(line, lineLp)
                bottom.addView(sunset)
                val blp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
                blp.setMargins(pad, 0, pad, (pad * 0.7f).toInt())
                addView(bottom, blp)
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

        private fun px(v: TextView, size: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)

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
            val h24 = DateFormat.is24HourFormat(act)
            val lc = Locale.getDefault()
            val clock = SimpleDateFormat(if (h24) "HH:mm" else "h:mm", lc)
            time.text = clock.format(now)
            day.text = SimpleDateFormat(if (medium) "EEE d MMM" else "EEEE d MMMM", lc).format(now).lowercase(lc)

            val w = act.weather
            when {
                !w.hasPlace() -> {
                    icon.setType(Icon.PARTLY)
                    temp.text = ""
                    desc.text = "tap to choose your city"
                }
                !w.hasReading() -> {
                    icon.setType(Icon.CLOUD)
                    temp.text = "--°"
                    desc.text = act.shortCity()
                }
                else -> {
                    icon.setType(Weather.icon(w.code(), w.isDay()))
                    temp.text = "${w.temp()}°"
                    desc.text = if (medium) "${w.high()}° / ${w.low()}°"
                    else "${Weather.describe(w.code())} · ${w.high()}° / ${w.low()}°"
                }
            }

            if (small) return
            val sun = if (w.hasPlace()) {
                sunTimes(act.sp.getFloat("wxLat", 0f).toDouble(), act.sp.getFloat("wxLon", 0f).toDouble(), LocalDate.now())
            } else null
            if (sun == null) {
                sunrise.text = if (medium) "↑ --:--" else "sunrise --:--"
                sunset.text = if (medium) "↓ --:--" else "sunset --:--"
                line.progress(-1f)
                return
            }
            val (up, down) = sun
            sunrise.text = (if (medium) "↑ " else "sunrise ") + clock.format(Date(up))
            sunset.text = (if (medium) "↓ " else "sunset ") + clock.format(Date(down))
            val t = System.currentTimeMillis()
            line.progress(((t - up).toFloat() / (down - up).coerceAtLeast(1L)).let { if (it < 0f || it > 1f) -1f else it })
        }
    }

    /** A thin line from sunrise to sunset: the part of the day that has passed is solid, the sun is a dot. */
    private class DayLine(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private var at = -1f

        fun progress(f: Float) {
            if (f != at) {
                at = f
                invalidate()
            }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val y = height / 2f
            val stroke = (height * 0.12f).coerceAtLeast(2f)
            p.strokeWidth = stroke
            p.alpha = 90
            c.drawLine(0f, y, w, y, p)
            if (at < 0f) return // night: just the empty line
            val x = w * at
            p.alpha = 255
            c.drawLine(0f, y, x, y, p)
            c.drawCircle(x, y, height * 0.32f, p)
        }
    }
}
