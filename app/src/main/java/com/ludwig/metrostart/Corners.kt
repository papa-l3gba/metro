package com.ludwig.metrostart

import android.content.Context

/**
 * One corner look across Fenêtres (Ludwig, Dec 19): every tile uses [TILE_DP] (eased on small
 * tiles by TileCorners.fit) and every box inside a card or popup (app list squares, home control
 * cells, arcade rows, match chips, colour strips) uses [INNER_DP]. Square styles (windows,
 * nothing rectangular) are square everywhere. Nothing is saved here; the style comes from the
 * prefs already loaded, so old data can't break it.
 */
object Corners {

    /** A tile's corner in the rounded styles (glass, modern, nothing), in dp. */
    const val TILE_DP = 20f

    /** A box inside a card or popup, in dp. */
    const val INNER_DP = 12f

    /** Glass or modern is on; set by MainActivity each time Start is built. */
    @JvmStatic
    @Volatile
    var styleRound = false

    /** True when the current tile style has rounded corners. */
    @JvmStatic
    fun round(): Boolean =
        if (NothingLook.enabled) !NothingLook.square else styleRound

    @JvmStatic
    fun tile(ctx: Context): Float = if (round()) TILE_DP * ctx.resources.displayMetrics.density else 0f

    @JvmStatic
    fun inner(ctx: Context): Float = inner(ctx.resources.displayMetrics.density)

    @JvmStatic
    fun inner(density: Float): Float = if (round()) INNER_DP * density else 0f
}
