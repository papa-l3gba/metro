package com.ludwig.metrostart

import android.content.SharedPreferences
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The Windows 10 Mobile unit grid. One cell is one small tile and is always square, so:
 *  - small  = 1x1 cells
 *  - medium = 2x2 cells (exactly four small tiles with their gaps)
 *  - wide   = 4x2 cells (two mediums side by side, same height as a medium)
 *  - large  = 4x4 cells (two wides stacked)
 * The screen width decides the cell size; the height never stretches a tile, so tall phones
 * just show more rows.
 */
object TileGrid {

    /** Small tiles per row the user can pick. 6 is the Windows 10 Mobile "more tiles" look. */
    val COLUMN_CHOICES = intArrayOf(4, 6, 8)

    /** Bumped when the grid changes so existing layouts move to the new default once. */
    private const val GRID_VERSION = 2

    /** Columns to use: the Windows 10 Mobile 6-column grid by default, or what the user picked. */
    fun columns(sp: SharedPreferences): Int {
        if (sp.getInt("gridVersion", 0) < GRID_VERSION) {
            sp.edit().putInt("cols", 6).putInt("gridVersion", GRID_VERSION).apply()
            return 6
        }
        val c = sp.getInt("cols", 6)
        return if (c in COLUMN_CHOICES) c else 6
    }

    fun spanW(size: Char, cols: Int): Int = min(
        cols, when (size) {
            's' -> 1
            'm' -> 2
            'f' -> cols // full row
            else -> 4 // wide and large
        }
    )

    fun spanH(size: Char): Int = when (size) {
        's' -> 1
        'l' -> 4
        else -> 2
    }

    /**
     * The gap between tiles, Windows 10 Mobile style: about 1% of the screen width
     * (10-11 px on a 1080 px phone). The side margins use the same gap, like on Windows Phone.
     */
    /** Current grid spacing preset: "tight" (2.5dp), "classic" (4dp), or "airy" (6dp). */
    @JvmStatic
    @Volatile
    var gapPreset: String = "classic"

    fun gapPx(density: Float): Int {
        val dp = when (gapPreset) {
            "tight" -> 2.5f
            "airy" -> 6f
            else -> 4f
        }
        return (dp * density).roundToInt().coerceAtLeast(2)
    }

    /**
     * How much to shrink the text of the clock, music and info tiles so they stay compact when
     * cells are small (6 or 8 per row). The old 4-per-row grid (about 96 dp cells) is 1.
     */
    fun textScale(unitPx: Int, density: Float): Float {
        val cellDp = unitPx / max(1f, density)
        return (cellDp / 96f).coerceIn(0.62f, 1f)
    }

    /**
     * Never shrinks a text below this (Ludwig, Dec 19: "the writing of all cards seems too small";
     * at 6 columns the old scale made song times and HA names about 7 sp).
     */
    private const val MIN_SP = 10.5f

    /** Tile names and counts: the same size on every tile, never shrunk with the info text. */
    @JvmStatic
    fun keepSize(v: View?) {
        runCatching { v?.setTag(R.id.metro_keep_size, true) }
    }

    /** Info tiles (Home Assistant) that have room: shrink less than the clock and music card. */
    @JvmStatic
    fun roomyScale(k: Float): Float = max(k, 0.82f)

    /** Scales every text inside [v] by [k], never below [MIN_SP] (or its own size, if smaller). */
    fun scaleText(v: View?, k: Float) {
        if (v == null || k >= 0.999f) return
        if (v.getTag(R.id.metro_keep_size) == true) return
        when (v) {
            is TextView -> {
                val now = v.textSize
                val floor = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MIN_SP, v.resources.displayMetrics)
                v.setTextSize(TypedValue.COMPLEX_UNIT_PX, max(now * k, min(now, floor)))
            }
            is ViewGroup -> for (i in 0 until v.childCount) scaleText(v.getChildAt(i), k)
        }
    }
}
