package com.ludwig.metrostart

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.View

/**
 * The card a live tile opens with: the opened app's own tile colour with its icon in the middle,
 * never a picture of what the tile was showing on a colour picked off that picture (Ludwig, Dec 27:
 * the photos tile opened as a grey card with the photo on it).
 */
object LaunchLook {

    /** Starts [i] from [tile] with the card of the app that will open. */
    @JvmStatic
    fun start(act: MainActivity, i: Intent, tile: View?, error: String?): Boolean {
        val pkg = runCatching {
            act.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        return with(act, pkg, tile) { act.startFrom(i, tile, error) }
    }

    /** Runs [open] while the open card is set to the look of [pkg]. */
    fun <T> with(act: MainActivity, pkg: String?, tile: View?, open: () -> T): T {
        // Android asks which app to use ("android"), or an app Start doesn't list: a plain card
        val known = pkg != null && act.apps.any { it.pkg == pkg }
        if (known) act.musicLaunchLook(pkg, tile)
        if (act.launchGlyph == null) {
            act.launchGlyph = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            act.launchColor = act.accent
        }
        try {
            return open()
        } finally {
            act.launchGlyph = null
            act.launchColor = null
        }
    }

    /** True when an app's tile shows a live face (photo, video, song, message) and not its icon. */
    @JvmStatic
    fun isLive(act: MainActivity, e: MainActivity.AppEntry, tile: View?): Boolean = runCatching {
        tile != null && (act.lives.any { it.tile === tile && it.idx != 0 } ||
            YtSubs.hasVideo(tile) || ImmichTile.isImmich(e.pkg, e.label))
    }.getOrDefault(false)
}
