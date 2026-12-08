package com.ludwig.metrostart

import android.content.SharedPreferences
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The next hours of weather for the clock tile's hourly strip. Weather's refresh hands over the
 * Open-Meteo answer; the hours are kept in one pref so the tile can draw them without a fetch.
 */
object HourlyWx {

    class Hour(val at: Long, val code: Int, val day: Boolean, val temp: Int)

    private const val KEY = "wxHours"

    /** Keeps the hourly part of an Open-Meteo answer (times are local, with utc_offset_seconds). */
    @JvmStatic
    fun store(sp: SharedPreferences, j: JSONObject) {
        runCatching {
            val h = j.optJSONObject("hourly") ?: return
            val times = h.optJSONArray("time") ?: return
            val codes = h.optJSONArray("weather_code") ?: return
            val temps = h.optJSONArray("temperature_2m") ?: return
            val days = h.optJSONArray("is_day")
            val off = ZoneOffset.ofTotalSeconds(j.optInt("utc_offset_seconds", 0))
            val now = System.currentTimeMillis()
            val out = StringBuilder()
            for (i in 0 until times.length()) {
                val at = LocalDateTime.parse(times.getString(i)).toEpochSecond(off) * 1000L
                if (at < now - 3_600_000L) continue
                if (out.isNotEmpty()) out.append(';')
                out.append(at).append('|').append(codes.optInt(i)).append('|')
                    .append(days?.optInt(i, 1) ?: 1).append('|').append(Math.round(temps.optDouble(i)))
            }
            sp.edit().putString(KEY, out.toString()).apply()
        }
    }

    /** Up to [count] hours after now, oldest first. Empty when nothing is stored yet. */
    fun next(sp: SharedPreferences, count: Int): List<Hour> {
        val raw = sp.getString(KEY, null).orEmpty()
        if (raw.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return raw.split(';').mapNotNull { e ->
            val p = e.split('|')
            if (p.size < 4) return@mapNotNull null
            val at = p[0].toLongOrNull() ?: return@mapNotNull null
            Hour(at, p[1].toIntOrNull() ?: 0, p[2] == "1", p[3].toIntOrNull() ?: 0)
        }.filter { it.at > now }.take(count)
    }
}
