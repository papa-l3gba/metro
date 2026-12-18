package com.ludwig.metrostart

import android.content.ComponentCallbacks2

/**
 * Gives memory back when Android asks (onTrimMemory), so Start isn't killed and rebuilt.
 * Only caches are emptied: every picture loads again the next time it is shown, nothing saved is touched.
 */
object MemoryTrim {
    /** Returns true when the app-wide caches (tile glyphs included) should be emptied too. */
    @JvmStatic
    fun trim(level: Int): Boolean {
        // Start went out of sight: the sports page's pictures aren't on screen
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { PlayerPhotos.trim() }
            runCatching { SportsPage.trim() }
        }
        // memory is short, or Start sits in the background: the tile pictures go too
        val deep = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (deep) {
            runCatching { PlayerPhotos.trim() }
            runCatching { SportsPage.trim() }
            runCatching { SportTile.trim() }
            runCatching { YtSubs.trim() }
            runCatching { ImmichTile.trim() }
            runCatching { UniversalSearch.trim() }
        }
        return deep
    }
}
