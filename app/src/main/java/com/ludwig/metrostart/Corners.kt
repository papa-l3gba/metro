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

    /**
     * Optional user override for corner radius:
     * "auto" (follow tile style), "sharp" (0dp WP8),
     * "small" (8dp/5dp, nearly square cards), "soft" (12dp/8dp), or "rounded" (20dp/12dp).
     */
    @JvmStatic
    @Volatile
    var preset: String = "auto"

    /** Effective tile corner radius in dp. */
    @JvmStatic
    fun tileDp(): Float = when (preset) {
        "sharp" -> 0f
        "small" -> 8f
        "soft" -> 12f
        "rounded" -> TILE_DP
        else -> if (round()) TILE_DP else 0f
    }

    /** Effective inner box corner radius in dp (app list, jump grid, cards). */
    @JvmStatic
    fun innerDp(): Float = when (preset) {
        "sharp" -> 0f
        "small" -> 5f
        "soft" -> 8f
        "rounded" -> INNER_DP
        else -> if (round()) INNER_DP else 0f
    }

    /** True when the current tile style (or corner preset) has rounded corners. */
    @JvmStatic
    fun round(): Boolean = when (preset) {
        "sharp" -> false
        "small", "soft", "rounded" -> true
        else -> if (NothingLook.enabled) !NothingLook.square else styleRound
    }

    @JvmStatic
    fun tile(ctx: Context): Float = tileDp() * ctx.resources.displayMetrics.density

    @JvmStatic
    fun inner(ctx: Context): Float = inner(ctx.resources.displayMetrics.density)

    @JvmStatic
    fun inner(density: Float): Float = innerDp() * density
}
