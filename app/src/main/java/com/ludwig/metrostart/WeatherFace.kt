package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The weather face of the clock tile when it is the notification tile (Ludwig, Dec 15): when
 * there is no notification and no call, the tile turns into a modern weather card with the
 * date, the big temperature and colour icon, the high and low, sunrise and sunset, and the next
 * days along the bottom. It reads only the saved weather, so a failed download keeps the last
 * reading and nothing here can stop the tile from showing.
 */
@SuppressLint("ViewConstructor")
class WeatherFace(private val act: MainActivity, private val size: Char, private val tw: Int, private val th: Int) :
    FrameLayout(act) {

    companion object {
        private val shown = ArrayList<WeakReference<WeatherFace>>()

        /** A new minute or new weather: every weather face redraws (called from ClockFace.refresh). */
        @JvmStatic
        fun refreshAll() {
            shown.removeAll { it.get() == null }
            shown.toList().forEach { r -> r.get()?.let { f -> runCatching { f.update() }.onFailure { CrashGuard.record("weather face", it) } } }
        }
    }

    private val d = act.density
    private val small = size == 's'
    private val medium = size == 'm'
    private val large = size == 'l'
    private val wide = size == 'w' || size == 'f'

    private val bgFade = View(act)
    private val icon = WxIcon(act)
    private val temp = text(true).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = -0.03f
        fontFeatureSettings = "tnum"
    }
    private val desc = text(false)
    private val hiLo = text(false)
    private val date = text(false)
    private val city = text(false)
    private val sun = text(false)
    private val days = LinearLayout(act)
    private var daysKey: String? = null

    private fun dp(v: Float) = (v * d).toInt()

    private fun text(light: Boolean) = TextView(act).apply {
        setTextColor(Color.WHITE)
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        typeface = Typeface.create(if (light) "sans-serif-thin" else "sans-serif-light", Typeface.NORMAL)
    }

    private fun TextView.px(v: Float): TextView {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, v)
        return this
    }

    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val match = ViewGroup.LayoutParams.MATCH_PARENT

    init {
        runCatching { build() }.onFailure { CrashGuard.record("weather face", it) }
    }

    private fun build() {
        // soft weather-reactive atmospheric tint gradient (updated in update())
        addView(bgFade, LayoutParams(match, match))
        desc.alpha = 0.95f
        hiLo.alpha = 0.85f
        city.alpha = 0.7f
        sun.alpha = 0.8f
        date.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        val pad = dp(if (small) 6f else 12f)
        when {
            small -> {
                val ig = (minOf(tw, th) * 0.62f).toInt()
                addView(icon, LayoutParams(ig, ig, Gravity.CENTER).also { it.bottomMargin = (th * 0.10f).toInt() })
                temp.px(th * 0.24f)
                addView(temp, LayoutParams(wrap, wrap, Gravity.BOTTOM or Gravity.END).also { it.setMargins(0, 0, pad, pad) })
            }
            medium -> {
                date.px(th * 0.085f)
                addView(date, LayoutParams(match, wrap, Gravity.TOP).also { it.setMargins(pad, pad, pad, 0) })
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                val ig = (th * 0.36f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(ig, ig))
                temp.px(th * 0.30f)
                temp.setPadding(dp(4f), 0, 0, 0)
                row.addView(temp)
                addView(row, LayoutParams(match, wrap, Gravity.CENTER_VERTICAL).also { it.setMargins(pad - dp(4f), 0, pad, 0) })
                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                desc.px(th * 0.085f)
                sun.px(th * 0.07f)
                sun.setPadding(0, dp(2f), 0, 0)
                col.addView(desc)
                col.addView(sun)
                addView(col, LayoutParams(match, wrap, Gravity.BOTTOM).also { it.setMargins(pad, 0, pad, pad) })
            }
            wide -> {
                // left: icon and big thin temperature; right: date, weather words, sun line
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(pad, 0, pad, 0)
                val ig = (th * 0.52f).toInt()
                row.addView(icon, LinearLayout.LayoutParams(ig, ig))
                temp.px(th * 0.40f)
                temp.setPadding(dp(6f), 0, 0, 0)
                row.addView(temp, LinearLayout.LayoutParams(wrap, wrap))
                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                col.gravity = Gravity.END
                date.px(th * 0.12f)
                date.gravity = Gravity.END
                desc.px(th * 0.11f)
                desc.gravity = Gravity.END
                desc.setPadding(0, dp(6f), 0, 0)
                hiLo.px(th * 0.095f)
                hiLo.gravity = Gravity.END
                hiLo.setPadding(0, dp(3f), 0, 0)
                sun.px(th * 0.09f)
                sun.gravity = Gravity.END
                sun.setPadding(0, dp(3f), 0, 0)
                col.addView(date, LinearLayout.LayoutParams(match, wrap))
                col.addView(desc, LinearLayout.LayoutParams(match, wrap))
                col.addView(hiLo, LinearLayout.LayoutParams(match, wrap))
                col.addView(sun, LinearLayout.LayoutParams(match, wrap))
                row.addView(col, LinearLayout.LayoutParams(0, wrap, 1f).also { it.marginStart = dp(8f) })
                addView(row, LayoutParams(match, match, Gravity.CENTER))
            }
            else -> {
                // large: the full modern card
                val top = LinearLayout(act)
                top.orientation = LinearLayout.VERTICAL
                top.setPadding(pad + dp(2f), pad + dp(2f), pad + dp(2f), 0)
                date.px(th * 0.058f)
                city.px(th * 0.042f)
                city.setPadding(0, dp(3f), 0, 0)
                top.addView(date, LinearLayout.LayoutParams(match, wrap))
                top.addView(city, LinearLayout.LayoutParams(match, wrap))

                val now = LinearLayout(act)
                now.gravity = Gravity.CENTER_VERTICAL
                now.setPadding(0, dp(6f), 0, 0)
                val ig = (th * 0.26f).toInt()
                now.addView(icon, LinearLayout.LayoutParams(ig, ig))
                temp.px(th * 0.25f)
                temp.setPadding(dp(8f), 0, 0, 0)
                now.addView(temp, LinearLayout.LayoutParams(wrap, wrap))
                top.addView(now, LinearLayout.LayoutParams(match, wrap))

                desc.px(th * 0.055f)
                desc.setPadding(0, dp(4f), 0, 0)
                hiLo.px(th * 0.045f)
                hiLo.setPadding(0, dp(4f), 0, 0)
                sun.px(th * 0.042f)
                sun.setPadding(0, dp(4f), 0, 0)
                top.addView(desc, LinearLayout.LayoutParams(match, wrap))
                top.addView(hiLo, LinearLayout.LayoutParams(match, wrap))
                top.addView(sun, LinearLayout.LayoutParams(match, wrap))
                addView(top, LayoutParams(match, wrap, Gravity.TOP))

                // hairline divider separating current reading from daily forecast
                val div = View(act)
                div.setBackgroundColor(0x2EFFFFFF)
                addView(div, LayoutParams(match, maxOf(1, (d * 0.8f).toInt()), Gravity.BOTTOM).also {
                    it.setMargins(pad, 0, pad, (th * 0.25f).toInt())
                })
                // the next days along the bottom
                days.orientation = LinearLayout.HORIZONTAL
                days.setPadding(pad, dp(6f), pad, pad)
                addView(days, LayoutParams(match, (th * 0.25f).toInt(), Gravity.BOTTOM))
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        shown.removeAll { it.get() == null || it.get() === this }
        shown.add(WeakReference(this))
        runCatching { update() }.onFailure { CrashGuard.record("weather face", it) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        shown.removeAll { it.get() == null || it.get() === this }
    }

    fun update() {
        val lc = Locale.getDefault()
        val nowD = Date()
        date.text = when {
            medium -> SimpleDateFormat("EEE d MMM", lc).format(nowD)
            else -> SimpleDateFormat("EEEE d MMMM", lc).format(nowD)
        }
        val w = act.weather
        when {
            !w.hasPlace() -> {
                icon.kind = Icon.PARTLY
                temp.text = ""
                desc.text = "tap to set your city"
                hiLo.text = ""
                city.text = ""
            }
            !w.hasReading() -> {
                icon.kind = Icon.CLOUD
                temp.text = "--°"
                desc.text = "updating…"
                hiLo.text = ""
                city.text = runCatching { act.shortCity() }.getOrDefault("")
            }
            else -> {
                icon.kind = Weather.icon(w.code(), w.isDay())
                temp.text = "${w.temp()}°"
                desc.text = if (medium) "${Weather.describe(w.code())} · ${w.high()}°/${w.low()}°" else Weather.describe(w.code())
                hiLo.text = "↑ ${w.high()}°   ↓ ${w.low()}°"
                city.text = runCatching { act.shortCity() }.getOrDefault("")
                bgFade.background = weatherTint(icon.kind, w.isDay())
            }
        }
        icon.invalidate()
        if (small) return
        val clock = SimpleDateFormat(if (DateFormat.is24HourFormat(act)) "HH:mm" else "h:mm", lc)
        val st = if (w.hasPlace()) runCatching {
            ClockFace.sunTimes(act.sp.getFloat("wxLat", 0f).toDouble(), act.sp.getFloat("wxLon", 0f).toDouble(), LocalDate.now())
        }.getOrNull() else null
        sun.visibility = if (st == null) View.GONE else View.VISIBLE
        if (st != null) {
            sun.text = if (medium) "↑ ${clock.format(Date(st.first))}  ↓ ${clock.format(Date(st.second))}"
            else "sunrise ${clock.format(Date(st.first))} · sunset ${clock.format(Date(st.second))}"
        }
        if (large) fillDays(w.hasPlace())
    }

    private fun weatherTint(kind: Int, day: Boolean): GradientDrawable {
        val colors = when {
            !day -> intArrayOf(0x280D1B3E, 0x42050A18)
            kind == Icon.SUN -> intArrayOf(0x28FFB347, 0x26000000)
            kind == Icon.PARTLY -> intArrayOf(0x1E87CEFA, 0x28000000)
            kind == Icon.RAIN || kind == Icon.STORM -> intArrayOf(0x2A1E3A5F, 0x400A1424)
            else -> intArrayOf(0x1C3B4F66, 0x2E000000)
        }
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
    }

    private class Cell(val label: String, val kind: Int, val hi: Int, val lo: Int?)

    private fun cells(): List<Cell> {
        val loc = Locale.getDefault()
        val ds = runCatching { DailyWx.next(act.sp, 5) }.getOrDefault(emptyList())
        if (ds.isNotEmpty()) return ds.map {
            Cell(it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, loc).lowercase(loc).trimEnd('.'), Weather.icon(it.code, true), it.hi, it.lo)
        }
        val h24 = DateFormat.is24HourFormat(act)
        return runCatching { HourlyWx.next(act.sp, 5) }.getOrDefault(emptyList()).map {
            val hh = Calendar.getInstance().apply { timeInMillis = it.at }.get(Calendar.HOUR_OF_DAY)
            val label = if (h24) "%02d".format(hh) else "${if (hh % 12 == 0) 12 else hh % 12}${if (hh < 12) "a" else "p"}"
            Cell(label, Weather.icon(it.code, it.day), it.temp, null)
        }
    }

    private fun fillDays(hasPlace: Boolean) {
        val cs = if (hasPlace) cells() else emptyList()
        val key = cs.joinToString(",") { "${it.label}:${it.kind}:${it.hi}:${it.lo}" }
        if (key == daysKey) return
        daysKey = key
        days.removeAllViews()
        val inner = (th * 0.25f).toInt() - days.paddingTop - days.paddingBottom
        for (c in cs) {
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER_HORIZONTAL
            val name = text(false).px(inner * 0.20f)
            name.text = c.label
            name.alpha = 0.8f
            col.addView(name)
            val ig = (inner * 0.42f).toInt()
            col.addView(WxIcon(act, c.kind), LinearLayout.LayoutParams(ig, ig).also { it.setMargins(0, dp(2f), 0, dp(2f)) })
            val t = text(false).px(inner * 0.20f)
            t.text = if (c.lo != null) "${c.hi}° ${c.lo}°" else "${c.hi}°"
            col.addView(t)
            days.addView(col, LinearLayout.LayoutParams(0, match, 1f))
        }
    }
}
