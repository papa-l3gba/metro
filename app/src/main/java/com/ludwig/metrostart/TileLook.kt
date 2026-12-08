package com.ludwig.metrostart

import android.graphics.Color

/**
 * How tiles sit on the background. The background (your picture, a gradient or the phone's
 * wallpaper) is drawn once as one full-screen layer behind the whole grid; see-through tiles
 * simply let it show through, with the same dark tint on every tile so text stays readable.
 * AMOLED black keeps the Windows Phone 8 look: pure black, solid tiles.
 */
object TileLook {

    /** Tile opacity choices in percent (100 = solid). */
    val ALPHAS = intArrayOf(100, 85, 70, 55)
    val ALPHA_NAMES = arrayOf("solid", "slightly see-through", "see-through", "very see-through")

    /** How much darker every see-through tile gets, so white text reads on any picture. */
    private const val TINT = 0.22f

    fun hasBackground(wall: String?): Boolean = wall != null && wall != "black"

    /** The colour a flat tile paints with. */
    fun tileColor(c: Int, wall: String?, alphaPct: Int, glass: Boolean): Int {
        // glass over the phone's wallpaper: Metro can't blur that, so use a clear tinted tile
        val pct = if (glass && wall == "system") minOf(alphaPct, 55) else alphaPct
        if (!hasBackground(wall) || pct >= 100) return c
        val r = (Color.red(c) * (1f - TINT)).toInt()
        val g = (Color.green(c) * (1f - TINT)).toInt()
        val b = (Color.blue(c) * (1f - TINT)).toInt()
        return Color.argb(pct * 255 / 100, r, g, b)
    }

    fun amoled(wall: String?, glass: Boolean, alphaPct: Int): Boolean =
        !hasBackground(wall) && !glass && alphaPct >= 100
}
