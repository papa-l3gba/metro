package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * The forecast, Windows Phone style, opened by tapping the weather on the clock tile:
 * the city, now, the next hours in a sideways row, then the week. Open-Meteo, no key.
 */
object Forecast {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @JvmStatic
    fun show(act: MainActivity) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        val scroll = ScrollView(act)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(36), dp(22), dp(28))
        scroll.addView(col)

        val head = text(act, "FORECAST", 14f, false)
        head.alpha = 0.7f
        col.addView(head)
        val city = text(act, act.shortCity().lowercase(Locale.getDefault()), 44f, true)
        col.addView(city)

        val now = LinearLayout(act)
        now.gravity = Gravity.CENTER_VERTICAL
        now.setPadding(0, dp(14), 0, dp(6))
        val nowIcon = WxIcon(act, Icon.PARTLY)
        now.addView(nowIcon, LinearLayout.LayoutParams(dp(72), dp(72)))
        val nowTemp = text(act, "--°", 64f, true)
        nowTemp.setPadding(dp(12), 0, 0, 0)
        now.addView(nowTemp)
        col.addView(now)
        val nowDesc = text(act, "loading…", 18f, true)
        nowDesc.alpha = 0.8f
        col.addView(nowDesc)

        val hoursHead = section(act, "next hours")
        col.addView(hoursHead)
        val hoursScroll = HorizontalScrollView(act)
        hoursScroll.isHorizontalScrollBarEnabled = false
        val hours = LinearLayout(act)
        hoursScroll.addView(hours)
        col.addView(hoursScroll)

        col.addView(section(act, "this week"))
        val days = LinearLayout(act)
        days.orientation = LinearLayout.VERTICAL
        col.addView(days)

        val change = text(act, "change city", 18f, false)
        change.setTextColor(NothingLook.textAccentOr(act.accent))
        change.setPadding(0, dp(26), 0, dp(10))
        change.setOnClickListener {
            dlg.dismiss()
            act.showCityPicker()
        }
        col.addView(change)

        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.show()
        CardMotion.rise(scroll)

        val lat = act.sp.getFloat("wxLat", 0f)
        val lon = act.sp.getFloat("wxLon", 0f)
        val f = act.weather.fahrenheit()
        io.execute {
            val j = runCatching {
                JSONObject(
                    get(
                        String.format(
                            Locale.ROOT,
                            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                                "&current=temperature_2m,weather_code,is_day,apparent_temperature,wind_speed_10m" +
                                "&hourly=temperature_2m,weather_code,is_day" +
                                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                                "&forecast_days=7&timezone=auto%s",
                            lat, lon, if (f) "&temperature_unit=fahrenheit" else "",
                        ),
                    ),
                )
            }.getOrNull()
            main.post {
                if (!dlg.isShowing) return@post
                if (j == null) {
                    nowDesc.text = "couldn't load the forecast"
                    return@post
                }
                runCatching { fill(act, j, nowIcon, nowTemp, nowDesc, hours, days) }
                    .onFailure { nowDesc.text = "couldn't read the forecast" }
            }
        }
    }

    private fun fill(
        act: MainActivity, j: JSONObject, nowIcon: WxIcon, nowTemp: TextView, nowDesc: TextView,
        hours: LinearLayout, days: LinearLayout,
    ) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val cur = j.getJSONObject("current")
        val code = cur.getInt("weather_code")
        nowIcon.kind = Weather.icon(code, cur.optInt("is_day", 1) == 1)
        nowTemp.text = "${cur.getDouble("temperature_2m").roundToInt()}°"
        nowDesc.text = "${Weather.describe(code)} · feels ${cur.optDouble("apparent_temperature", 0.0).roundToInt()}° · wind ${cur.optDouble("wind_speed_10m", 0.0).roundToInt()} km/h"

        // the next 12 hours, starting with this one
        val h = j.getJSONObject("hourly")
        val times = h.getJSONArray("time")
        val hourNow = cur.optString("time").take(13)
        var start = 0
        for (i in 0 until times.length()) if (times.getString(i).startsWith(hourNow)) { start = i; break }
        hours.removeAllViews()
        for (i in start until minOf(start + 13, times.length())) {
            val cell = LinearLayout(act)
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.setPadding(0, 0, dp(18), 0)
            val hh = times.getString(i).substring(11, 13).toIntOrNull() ?: 0
            val label = if (i == start) "now" else if (android.text.format.DateFormat.is24HourFormat(act)) "%02d".format(hh)
            else "${if (hh % 12 == 0) 12 else hh % 12}${if (hh < 12) "a" else "p"}"
            cell.addView(text(act, label, 14f, false).also { it.alpha = 0.75f })
            val ic = WxIcon(act, Weather.icon(h.getJSONArray("weather_code").getInt(i), h.getJSONArray("is_day").getInt(i) == 1))
            cell.addView(ic, LinearLayout.LayoutParams(dp(34), dp(34)).also { it.setMargins(0, dp(6), 0, dp(6)) })
            cell.addView(text(act, "${h.getJSONArray("temperature_2m").getDouble(i).roundToInt()}°", 18f, true))
            hours.addView(cell)
        }

        // the week
        val dd = j.getJSONObject("daily")
        val dt = dd.getJSONArray("time")
        days.removeAllViews()
        for (i in 0 until dt.length()) {
            val date = runCatching { LocalDate.parse(dt.getString(i)) }.getOrNull()
            val name = when (i) {
                0 -> "today"
                1 -> "tomorrow"
                else -> date?.dayOfWeek?.getDisplayName(TextStyle.FULL, Locale.getDefault())?.lowercase(Locale.getDefault()) ?: ""
            }
            val c = dd.getJSONArray("weather_code").getInt(i)
            val row = LinearLayout(act)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(10), 0, dp(10))
            row.addView(WxIcon(act, Weather.icon(c, true)), LinearLayout.LayoutParams(dp(42), dp(42)))
            val mid = LinearLayout(act)
            mid.orientation = LinearLayout.VERTICAL
            mid.setPadding(dp(14), 0, dp(8), 0)
            mid.addView(text(act, name, 22f, true))
            val rain = dd.optJSONArray("precipitation_probability_max")?.optInt(i, -1) ?: -1
            val sub = Weather.describe(c) + if (rain > 0) " · $rain% rain" else ""
            mid.addView(text(act, sub, 14f, false).also { it.alpha = 0.7f })
            row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val hi = dd.getJSONArray("temperature_2m_max").getDouble(i).roundToInt()
            val lo = dd.getJSONArray("temperature_2m_min").getDouble(i).roundToInt()
            row.addView(text(act, "$hi°", 22f, true))
            row.addView(text(act, "  $lo°", 22f, true).also { it.alpha = 0.55f })
            days.addView(row)
        }
    }

    private fun section(act: MainActivity, s: String): TextView =
        text(act, s, 20f, true).also {
            it.setTextColor(NothingLook.textAccentOr(act.accent))
            it.setPadding(0, (24 * act.density).toInt(), 0, (10 * act.density).toInt())
        }

    private fun text(act: MainActivity, s: String, size: Float, light: Boolean) = TextView(act).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create(if (light) "sans-serif-light" else "sans-serif", Typeface.NORMAL)
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        return try {
            c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }
}
