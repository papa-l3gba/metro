package com.ludwig.metrostart

import android.app.WallpaperManager
import android.view.View
import android.widget.FrameLayout

/**
 * Slow parallax behind Start, Windows Phone style: while you scroll the tiles (or swipe to the
 * calendar or the app list) the background drifts a little, much slower than the tiles.
 * Your own picture moves inside a slightly larger frame; the phone wallpaper moves through
 * Android's normal launcher wallpaper offsets (never the zoom API).
 */
object Parallax {

    /** How far a picture background can drift, as a share of the screen. */
    private const val ROOM = 0.06f
    private var framed = false
    private var lastY = -1f
    private var lastX = -1f

    @JvmStatic
    fun apply(act: MainActivity) {
        val scroll = act.startScroll ?: return
        val content = scroll.getChildAt(0)
        val max = ((content?.height ?: 0) - scroll.height).coerceAtLeast(1)
        val y = (scroll.scrollY.toFloat() / max).coerceIn(0f, 1f)
        val pg = act.pager
        val w = pg?.width ?: 0
        // -1 calendar, 0 Start, 1 apps -> 0..1 across the three pages
        val f = if (pg == null || w == 0) 0f else (-pg.offset / w).coerceIn(-1f, 1f)
        val x = (f + 1f) / 2f

        val img = act.bgImage
        if ("picture" == act.wall && img != null && img.visibility == View.VISIBLE && !act.glass) {
            val root = act.root
            if (!framed && root != null && root.width > 0) {
                // a frame a bit larger than the screen, so the picture has room to drift
                val lp = img.layoutParams as? FrameLayout.LayoutParams
                if (lp != null) {
                    val mx = (root.width * ROOM).toInt()
                    val my = (root.height * ROOM).toInt()
                    lp.setMargins(-mx, -my, -mx, -my)
                    img.layoutParams = lp
                    framed = true
                }
            }
            if (framed && root != null) {
                img.translationY = (0.5f - y) * 2f * root.height * ROOM * 0.9f
                img.translationX = (0.5f - x) * 2f * root.width * ROOM * 0.9f
            }
        }

        if ("system" == act.wall) {
            if (y == lastY && x == lastX) return
            lastY = y
            lastX = x
            val token = scroll.windowToken ?: return
            runCatching {
                val wm = WallpaperManager.getInstance(act)
                wm.setWallpaperOffsetSteps(0.5f, 1f)
                wm.setWallpaperOffsets(token, x, y)
            }
        }
    }
}
