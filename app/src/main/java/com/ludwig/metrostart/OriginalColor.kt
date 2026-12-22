package com.ludwig.metrostart

import android.content.Context
import android.graphics.drawable.Drawable

/**
 * An app's own colour for the "original" swatch in the tile colour picker (Ludwig, Dec 19:
 * "choose original colors of apps"): the Windows Phone brand list first (Spotify green,
 * Reddit orange...), else the colour of the app's icon. Null when the icon has no colour.
 * Unlike the automatic tile colour, phone apps are not skipped: the pick is explicit.
 */
object OriginalColor {
    /** YouTube's bright brand red (Ludwig, Dec 19), also for patched YouTube builds. */
    private const val YT_RED = 0xFFFF0000.toInt()

    @JvmStatic
    fun of(ctx: Context, pkg: String?, icon: Drawable?): Int? {
        if (pkg.isNullOrEmpty()) return null
        return try {
            TileColors.brand(pkg)
                ?: (if (YtSubs.isYouTube(pkg, null)) YT_RED else null) // Morphe, ReVanced...
                ?: TileColors.fromIcon(TileColors.rawIcon(ctx, pkg) ?: icon)
        } catch (e: Exception) {
            null
        }
    }
}
