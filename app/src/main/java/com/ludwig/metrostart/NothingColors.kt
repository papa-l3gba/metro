package com.ludwig.metrostart

import android.content.SharedPreferences
import android.graphics.Color

/**
 * Tile colours picked while the nothing style is on (Ludwig, Dec 16: "choose color of the tile or
 * default like it is"). Kept apart from the Windows tile colours (pref "colors"), so colours picked
 * in the Windows style never suddenly show up on the grey Nothing tiles, and the other way round.
 * No entry = default = the plain Nothing grey (or white). Pref "nothingColors": key=hex;key=hex;
 * read null-safe, a broken entry is skipped and never wipes the others.
 */
object NothingColors {

    private const val PREF = "nothingColors"
    private val colors = HashMap<String, Int>()

    /** Text and icons on the tile: the style's own, keep them light, or turn them dark. */
    const val INK_STYLE = 0
    const val INK_LIGHT = 1
    const val INK_DARK = 2

    @JvmStatic
    fun load(sp: SharedPreferences?) {
        colors.clear()
        val s = runCatching { sp?.getString(PREF, "") }.getOrNull() ?: return
        for (part in s.split(';')) {
            val i = part.lastIndexOf('=')
            if (i <= 0) continue
            val v = part.substring(i + 1).toLongOrNull(16) ?: continue
            colors[part.substring(0, i)] = v.toInt()
        }
    }

    private fun save(sp: SharedPreferences?) {
        val p = sp ?: return
        val sb = StringBuilder()
        for ((k, v) in colors) sb.append(k).append('=').append(Integer.toHexString(v)).append(';')
        runCatching { p.edit().putString(PREF, sb.toString()).apply() }
    }

    /** The colour picked for this tile, or null for the default Nothing tile. */
    @JvmStatic
    fun get(key: String?): Int? = if (key == null) null else colors[key]

    @JvmStatic
    fun set(sp: SharedPreferences?, key: String?, color: Int?) {
        val k = key ?: return
        if (color == null) colors.remove(k) else colors[k] = color
        save(sp)
    }

    /** How text should look on [color]: dark ink on light colours, light text on dark ones. */
    @JvmStatic
    fun inkFor(color: Int?): Int {
        val c = color ?: return INK_STYLE
        val l = 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))
        // contrast with white vs. with near black: pick the stronger one
        return if ((1.05 / (l + 0.05)) >= ((l + 0.05) / 0.05)) INK_LIGHT else INK_DARK
    }

    private fun lin(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
    }
}
