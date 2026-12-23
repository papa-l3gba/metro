package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * Which apps you open most from Fenêtres (Ludwig, Dec 23), for the "most used" row on top of the
 * app list and the order of search results. Counted on the phone only, from what the launcher
 * itself opens, so it needs no access. Older opens slowly count for less.
 * Saved as "key=score;..." in the "appOpens" pref; anything unreadable is simply skipped.
 */
object AppUse {

    private const val PREF = "appOpens"
    private const val PREF_ON = "appTop"
    private const val FADE = 0.985f
    private const val KEEP = 60

    /** Apps in the row, the least needed before it shows, and the opens an app needs to get in. */
    const val ROW = 5
    private const val ROW_MIN = 3
    private const val SCORE_MIN = 1.5f

    private var raw: String? = null
    private var cache: Map<String, Float> = emptyMap()

    fun scores(sp: SharedPreferences): Map<String, Float> {
        val s = runCatching { sp.getString(PREF, "") }.getOrNull().orEmpty()
        if (s == raw) return cache
        val out = LinkedHashMap<String, Float>()
        for (part in s.split(';')) {
            val i = part.lastIndexOf('=')
            if (i <= 0) continue
            val v = part.substring(i + 1).toFloatOrNull() ?: continue
            if (v.isFinite() && v > 0f) out[part.substring(0, i)] = v
        }
        raw = s
        cache = out
        return out
    }

    fun count(sp: SharedPreferences, key: String) {
        val now = HashMap(scores(sp).mapValues { it.value * FADE })
        now[key] = (now[key] ?: 0f) + 1f
        val text = now.entries.sortedByDescending { it.value }.take(KEEP).joinToString(";") { "${it.key}=${it.value}" }
        sp.edit().putString(PREF, text).apply()
    }

    @JvmStatic
    fun on(sp: SharedPreferences): Boolean = runCatching { sp.getBoolean(PREF_ON, true) }.getOrDefault(true)

    @JvmStatic
    fun toggle(act: MainActivity) {
        act.sp.edit().putBoolean(PREF_ON, !on(act.sp)).apply()
        act.appDrawer?.rebuild()
    }

    /** The keys for the row, most used first; empty while there is too little to go on. */
    fun top(sp: SharedPreferences, known: (String) -> Boolean): List<String> {
        if (!on(sp)) return emptyList()
        val keys = scores(sp).entries.filter { it.value >= SCORE_MIN && known(it.key) }
            .sortedByDescending { it.value }.take(ROW).map { it.key }
        return if (keys.size >= ROW_MIN) keys else emptyList()
    }

    /** Called from [MainActivity.launch]. The row is refreshed once the app has covered the list. */
    @JvmStatic
    fun opened(act: MainActivity, e: MainActivity.AppEntry?) {
        runCatching {
            val key = e?.key ?: return
            count(act.sp, key)
            act.handler.postDelayed({ act.appDrawer?.refreshTop() }, 1500L)
        }
    }
}
