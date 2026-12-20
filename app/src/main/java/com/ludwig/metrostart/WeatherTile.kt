package com.ludwig.metrostart

import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * The weather tile: big modern colour icon and the temperature on the front, the next five
 * days on the flip side (Windows Phone live tile, on its own random timing). Reads only the
 * saved weather prefs, so a failed download just keeps the last reading; with no forecast
 * saved yet the back shows the next hours, and with nothing at all it asks for a city.
 */
object WeatherTile {

    const val KEY = "wxtile"

    /** One forecast fetch per app start when the tile has no days saved yet. */
    private var askedDaily = false

    /** The tile's two faces (front, then the forecast); MainActivity adds them as a live tile. */
    @JvmStatic
    fun pages(act: MainActivity, size: Char, tw: Int, th: Int): Array<View> {
        val faces = Faces(act, size, tw, th)
        runCatching { faces.fill() }.onFailure { CrashGuard.record("weather tile", it) }
        if (!askedDaily && act.weather.hasPlace() && DailyWx.next(act.sp, 1).isEmpty()) {
            askedDaily = true
            runCatching { act.weather.refresh(true) { act.updateWeather() } }
        }
        return arrayOf(faces.front, faces.back)
    }

    /** Tap: the phone's weather app (Samsung Weather), else Fenêtres' own forecast. */
    @JvmStatic
    fun tap(act: MainActivity, tile: View?) {
        if (!act.weather.hasPlace()) {
            act.showCityPicker()
            return
        }
        val wx = WeatherApp.launchIntent(act)
        if (wx != null) {
            val pkg = wx.component?.packageName ?: wx.`package`
            act.launchGlyph = if (pkg != null && tile != null) runCatching { act.glyphFor(pkg, tile) }.getOrNull() else null
            val ok = runCatching { act.startFrom(wx, tile, null) }.getOrDefault(false)
            act.launchGlyph = null
            if (ok) return
        }
        Forecast.show(act)
    }

    private class Cell(val label: String, val kind: Int, val hi: Int, val lo: Int?)

    private class Faces(val act: MainActivity, val size: Char, val tw: Int, val th: Int) {
        private val d = act.density
        private val wide = size == 'w' || size == 'f'
        private val small = size == 's'
        private val large = size == 'l'
        private fun dp(v: Float) = (v * d).toInt()

        val front = FrameLayout(act)
        val back = FrameLayout(act)

        private val bgFade = View(act)
        private val icon = WxIcon(act)
        private val temp = text(true).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = -0.03f
            fontFeatureSettings = "tnum"
        }
        private val desc = text(false)
        private val hiLo = text(false)
        private val city = text(false)
        private val days = LinearLayout(act)

        // the tile follows every new reading on its own, nothing to call from outside
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
            if (k != null && k.startsWith("wx")) front.post { runCatching { fill() } }
        }

        init {
            buildFront()
            buildBack()
            front.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    act.sp.registerOnSharedPreferenceChangeListener(listener)
                    runCatching { fill() }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    act.sp.unregisterOnSharedPreferenceChangeListener(listener)
                }
            })
        }

        private fun text(light: Boolean) = TextView(act).apply {
            setTextColor(Color.WHITE)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            typeface = Typeface.create(if (light) "sans-serif-light" else "sans-serif", Typeface.NORMAL)
        }

        private fun TextView.px(v: Float): TextView {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, v)
            return this
        }

        private fun lp(w: Int, h: Int, g: Int) = FrameLayout.LayoutParams(w, h, g)

        private val pad get() = dp(if (small) 6f else 10f)

        private fun buildFront() {
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val match = ViewGroup.LayoutParams.MATCH_PARENT
            front.addView(bgFade, lp(match, match, Gravity.NO_GRAVITY))
            desc.alpha = 0.95f
            hiLo.alpha = 0.85f
            city.alpha = 0.75f
            when {
                small -> {
                    val ig = (minOf(tw, th) * 0.66f).toInt()
                    front.addView(icon, lp(ig, ig, Gravity.CENTER).also { it.bottomMargin = (th * 0.08f).toInt() })
                    temp.px(th * 0.22f)
                    front.addView(temp, lp(wrap, wrap, Gravity.BOTTOM or Gravity.END).also {
                        it.setMargins(0, 0, pad, pad)
                    })
                }
                wide -> {
                    val row = LinearLayout(act)
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(dp(10f), 0, pad + dp(2f), 0)
                    val ig = (th * 0.70f).toInt()
                    row.addView(icon, LinearLayout.LayoutParams(ig, ig))
                    temp.px(th * 0.40f)
                    temp.setPadding(dp(8f), 0, 0, 0)
                    row.addView(temp, LinearLayout.LayoutParams(wrap, wrap))
                    val col = LinearLayout(act)
                    col.orientation = LinearLayout.VERTICAL
                    col.gravity = Gravity.END
                    desc.px(th * 0.13f)
                    desc.gravity = Gravity.END
                    hiLo.px(th * 0.105f)
                    hiLo.gravity = Gravity.END
                    hiLo.setPadding(0, dp(4f), 0, 0)
                    city.px(th * 0.095f)
                    city.gravity = Gravity.END
                    city.setPadding(0, dp(3f), 0, 0)
                    col.addView(desc, LinearLayout.LayoutParams(match, wrap))
                    col.addView(hiLo, LinearLayout.LayoutParams(match, wrap))
                    col.addView(city, LinearLayout.LayoutParams(match, wrap))
                    row.addView(col, LinearLayout.LayoutParams(0, wrap, 1f))
                    front.addView(row, lp(match, match, Gravity.CENTER))
                }
                else -> {
                    // medium and large: big icon top-left, big thin temperature top-right, words below
                    val ig = (th * if (large) 0.42f else 0.50f).toInt()
                    front.addView(icon, lp(ig, ig, Gravity.TOP or Gravity.START).also { it.setMargins(dp(6f), dp(6f), 0, 0) })
                    temp.px(th * if (large) 0.24f else 0.30f)
                    front.addView(temp, lp(wrap, wrap, Gravity.TOP or Gravity.END).also {
                        it.setMargins(0, pad, pad, 0)
                    })
                    val col = LinearLayout(act)
                    col.orientation = LinearLayout.VERTICAL
                    col.setPadding(pad, 0, pad, pad)
                    desc.px(th * if (large) 0.075f else 0.12f)
                    hiLo.px(th * if (large) 0.058f else 0.095f)
                    hiLo.setPadding(0, dp(3f), 0, 0)
                    city.px(th * if (large) 0.052f else 0.085f)
                    city.setPadding(0, dp(2f), 0, 0)
                    col.addView(desc)
                    col.addView(hiLo)
                    col.addView(city)
                    front.addView(col, lp(match, wrap, Gravity.BOTTOM))
                }
            }
        }

        private fun buildBack() {
            days.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            val p = if (small) dp(4f) else dp(8f)
            days.setPadding(p, p, p, p)
            back.addView(days, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        fun fill() {
            val w = act.weather
            if (!w.hasPlace()) {
                icon.kind = Icon.PARTLY
                temp.text = ""
                desc.text = "weather"
                hiLo.text = if (small) "" else "tap to choose"
                city.text = if (small) "" else "your city"
                fillBack(emptyList())
                return
            }
            if (!w.hasReading()) {
                icon.kind = Icon.CLOUD
                temp.text = "--°"
                desc.text = "updating…"
                hiLo.text = ""
                city.text = act.shortCity()
            } else {
                icon.kind = Weather.icon(w.code(), w.isDay())
                temp.text = "${w.temp()}°"
                desc.text = Weather.describe(w.code())
                hiLo.text = "↑ ${w.high()}°   ↓ ${w.low()}°"
                city.text = act.shortCity()
                bgFade.background = weatherTint(icon.kind, w.isDay())
            }
            fillBack(cells())
        }

        private fun weatherTint(kind: Int, day: Boolean): GradientDrawable {
            val colors = when {
                !day -> intArrayOf(0x280D1B3E, 0x3E050A18)
                kind == Icon.SUN -> intArrayOf(0x28FFB347, 0x24000000)
                kind == Icon.PARTLY -> intArrayOf(0x1E87CEFA, 0x24000000)
                kind == Icon.RAIN || kind == Icon.STORM -> intArrayOf(0x2A1E3A5F, 0x3E0A1424)
                else -> intArrayOf(0x1C3B4F66, 0x2C000000)
            }
            return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
        }

        /** The next 5 days; with none saved yet, the next hours; else empty. */
        private fun cells(): List<Cell> {
            val want = if (small) 1 else 5
            val loc = Locale.getDefault()
            val ds = DailyWx.next(act.sp, want)
            if (ds.isNotEmpty()) {
                val tomorrow = LocalDate.now().plusDays(1)
                return ds.map {
                    val name = if (small && it.date == tomorrow) "tomorrow"
                    else it.date.dayOfWeek.getDisplayName(TextStyle.SHORT, loc).lowercase(loc).trimEnd('.')
                    Cell(name, Weather.icon(it.code, true), it.hi, it.lo)
                }
            }
            val h24 = android.text.format.DateFormat.is24HourFormat(act)
            return runCatching { HourlyWx.next(act.sp, want) }.getOrDefault(emptyList()).map {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = it.at }
                val hh = cal.get(java.util.Calendar.HOUR_OF_DAY)
                val label = if (h24) "%02d".format(hh) else "${if (hh % 12 == 0) 12 else hh % 12}${if (hh < 12) "a" else "p"}"
                Cell(label, Weather.icon(it.code, it.day), it.temp, null)
            }
        }

        private fun fillBack(cs: List<Cell>) {
            days.removeAllViews()
            if (cs.isEmpty()) {
                // nothing to show yet: the back repeats the front's words, never a blank tile
                val t = text(true).px(th * if (small) 0.16f else 0.12f)
                t.text = if (act.weather.hasPlace()) "forecast soon" else "weather"
                t.gravity = Gravity.CENTER
                days.gravity = Gravity.CENTER
                days.addView(t)
                return
            }
            days.gravity = Gravity.NO_GRAVITY
            val inner = th - days.paddingTop - days.paddingBottom
            when {
                small -> smallBack(cs[0], inner)
                wide -> cs.forEach { days.addView(column(it, inner), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)) }
                else -> {
                    val rowH = inner / 5f
                    cs.forEach { days.addView(row(it, rowH), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)) }
                    // fewer than five: keep rows the same height
                    repeat(5 - cs.size) { days.addView(View(act), LinearLayout.LayoutParams(1, 0, 1f)) }
                }
            }
        }

        private fun smallBack(c: Cell, inner: Int) {
            days.gravity = Gravity.CENTER_HORIZONTAL
            val name = text(false).px(inner * 0.17f)
            name.text = c.label
            name.alpha = 0.85f
            days.addView(name)
            val ig = (inner * 0.46f).toInt()
            days.addView(WxIcon(act, c.kind), LinearLayout.LayoutParams(ig, ig).also { it.setMargins(0, dp(2f), 0, dp(2f)) })
            val t = text(true).px(inner * 0.19f)
            t.text = if (c.lo != null) "${c.hi}° ${c.lo}°" else "${c.hi}°"
            days.addView(t)
        }

        /** Medium / large: day name, icon, high, low on one line. */
        private fun row(c: Cell, rowH: Float): View {
            val r = LinearLayout(act)
            r.gravity = Gravity.CENTER_VERTICAL
            val fs = rowH * if (large) 0.40f else 0.52f
            val name = text(false).px(fs)
            name.text = c.label
            r.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val ig = (rowH * 0.86f).toInt()
            r.addView(WxIcon(act, c.kind), LinearLayout.LayoutParams(ig, ig).also { it.setMargins(dp(2f), 0, dp(4f), 0) })
            val hi = text(false).px(fs)
            hi.text = "${c.hi}°"
            hi.gravity = Gravity.END
            r.addView(hi, LinearLayout.LayoutParams((fs * 1.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
            if (c.lo != null) {
                val lo = text(true).px(fs)
                lo.text = "${c.lo}°"
                lo.alpha = 0.6f
                lo.gravity = Gravity.END
                r.addView(lo, LinearLayout.LayoutParams((fs * 1.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            return r
        }

        /** Wide: day name on top, icon, high, low under it. */
        private fun column(c: Cell, inner: Int): View {
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            val name = text(false).px(inner * 0.14f)
            name.text = c.label
            name.alpha = 0.85f
            name.gravity = Gravity.CENTER
            col.addView(name)
            val ig = (minOf(inner * 0.40f, tw / 5f * 0.78f)).toInt()
            col.addView(WxIcon(act, c.kind), LinearLayout.LayoutParams(ig, ig).also { it.setMargins(0, dp(3f), 0, dp(3f)) })
            val hi = text(false).px(inner * 0.15f)
            hi.text = "${c.hi}°"
            hi.gravity = Gravity.CENTER
            col.addView(hi)
            if (c.lo != null) {
                val lo = text(true).px(inner * 0.13f)
                lo.text = "${c.lo}°"
                lo.alpha = 0.6f
                lo.gravity = Gravity.CENTER
                col.addView(lo)
            }
            return col
        }
    }
}
