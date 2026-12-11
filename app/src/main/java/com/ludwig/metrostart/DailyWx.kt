package com.ludwig.metrostart

import android.content.SharedPreferences
import org.json.JSONObject
import java.time.LocalDate

/**
 * The next days of weather for the weather tile's forecast side. Weather's refresh hands over
 * the Open-Meteo answer; the days are kept in one pref so the tile draws without a fetch.
 * Anything missing or odd just gives an empty list (the tile then shows the next hours).
 */
object DailyWx {

    class Day(val date: LocalDate, val code: Int, val hi: Int, val lo: Int, val rain: Int)

    const val KEY = "wxDaily"

    @JvmStatic
    fun store(sp: SharedPreferences, j: JSONObject) {
        runCatching {
            val d = j.optJSONObject("daily") ?: return
            val times = d.optJSONArray("time") ?: return
            val codes = d.optJSONArray("weather_code") ?: return
            val his = d.optJSONArray("temperature_2m_max") ?: return
            val los = d.optJSONArray("temperature_2m_min") ?: return
            val rain = d.optJSONArray("precipitation_probability_max")
            val out = StringBuilder()
            for (i in 0 until times.length()) {
                val day = times.optString(i)
                if (day.isEmpty() || his.isNull(i) || los.isNull(i)) continue
                if (out.isNotEmpty()) out.append(';')
                out.append(day).append('|').append(codes.optInt(i, 3)).append('|')
                    .append(Math.round(his.optDouble(i))).append('|').append(Math.round(los.optDouble(i)))
                    .append('|').append(rain?.optInt(i, -1) ?: -1)
            }
            if (out.isNotEmpty()) sp.edit().putString(KEY, out.toString()).apply()
        }
    }

    /** Up to [count] days after today, in order. Empty when nothing is stored yet. */
    fun next(sp: SharedPreferences, count: Int): List<Day> {
        val raw = runCatching { sp.getString(KEY, null) }.getOrNull().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val today = LocalDate.now()
        return raw.split(';').mapNotNull { e ->
            val p = e.split('|')
            if (p.size < 4) return@mapNotNull null
            val date = runCatching { LocalDate.parse(p[0]) }.getOrNull() ?: return@mapNotNull null
            Day(date, p[1].toIntOrNull() ?: 3, p[2].toIntOrNull() ?: 0, p[3].toIntOrNull() ?: 0,
                p.getOrNull(4)?.toIntOrNull() ?: -1)
        }.filter { it.date.isAfter(today) }.take(count)
    }
}
