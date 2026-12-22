package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * Tiles set to "auto" in the colour picker (Ludwig, Dec 22: auto takes the accent, like before).
 * Tiles with no pick at all still start in their app's original logo colour.
 * Saved as one string of keys, one per line; a missing or broken pref just means "none".
 */
object AutoAccent {
    private const val PREF = "accentTiles"
    private var cached: Set<String>? = null

    private fun keys(sp: SharedPreferences?): Set<String> {
        cached?.let { return it }
        val raw = try { sp?.getString(PREF, "") } catch (e: Exception) { "" }.orEmpty()
        val s = raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        cached = s
        return s
    }

    @JvmStatic
    fun has(sp: SharedPreferences?, key: String?): Boolean = key != null && key in keys(sp)

    /** [on] true when "auto" was picked, false when any colour (or original) was picked. */
    @JvmStatic
    fun set(sp: SharedPreferences?, key: String?, on: Boolean) {
        if (sp == null || key == null) return
        val now = keys(sp).toMutableSet()
        val changed = if (on) now.add(key) else now.remove(key)
        if (!changed) return
        cached = now
        try { sp.edit().putString(PREF, now.joinToString("\n")).apply() } catch (e: Exception) { }
    }

    @JvmStatic
    fun clear(sp: SharedPreferences?) {
        cached = emptySet()
        try { sp?.edit()?.remove(PREF)?.apply() } catch (e: Exception) { }
    }
}
