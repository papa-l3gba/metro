package com.ludwig.metrostart

import android.app.WallpaperManager
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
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
    const val ROOM = 0.06f

    /**
     * Where the drifting background sits right now, in px from its centred spot (Windows Phone 8.1:
     * the background slides slower than the tiles). Read by the gradient backgrounds and by
     * "wallpaper in tiles".
     */
    @JvmStatic
    var dx = 0f
        private set

    @JvmStatic
    var dy = 0f
        private set
    private var framed = false
    private var lastY = -1f
    private var lastX = -1f

    /** Settings: the background drifts as you scroll. Off = it stays still, centred. */
    @JvmStatic
    var enabled = true

    @JvmStatic
    fun apply(act: MainActivity) {
        if (!enabled) {
            still(act)
            return
        }
        val scroll = act.startScroll ?: return
        val content = scroll.getChildAt(0)
        val max = ((content?.height ?: 0) - scroll.height).coerceAtLeast(1)
        val y = (scroll.scrollY.toFloat() / max).coerceIn(0f, 1f)
        val pg = act.pager
        val w = pg?.width ?: 0
        // -1 calendar, 0 Start, 1 apps -> 0..1 across the three pages
        val f = if (pg == null || w == 0) 0f else (-pg.offset / w).coerceIn(-1f, 1f)
        val x = (f + 1f) / 2f

        val root0 = act.root
        if (root0 != null && root0.width > 0) {
            val nx = (0.5f - x) * 2f * root0.width * ROOM * 0.9f
            val ny = (0.5f - y) * 2f * root0.height * ROOM * 0.9f
            if (nx != dx || ny != dy) {
                dx = nx
                dy = ny
                // a built-in gradient background drifts too
                (root0.background as? Drift)?.invalidateSelf()
            }
        }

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

    /** Puts the background back to its centred spot and leaves it there. */
    private fun still(act: MainActivity) {
        if (dx != 0f || dy != 0f) {
            dx = 0f
            dy = 0f
            (act.root?.background as? Drift)?.invalidateSelf()
        }
        act.bgImage?.let {
            it.translationX = 0f
            it.translationY = 0f
        }
    }

    /** Wraps a gradient background so it drifts with [dx]/[dy] like a picture does. */
    @JvmStatic
    fun wrap(inner: Drawable?): Drawable? = inner?.let { Drift(it) }

    /** Draws [inner] a little larger than the screen, shifted by the current drift. */
    class Drift(private val inner: Drawable) : Drawable() {
        private val box = Rect()

        override fun draw(c: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val mx = (b.width() * ROOM).toInt()
            val my = (b.height() * ROOM).toInt()
            box.set(b.left - mx, b.top - my, b.right + mx, b.bottom + my)
            inner.bounds = box
            c.save()
            c.clipRect(b)
            c.translate(dx, dy)
            inner.draw(c)
            c.restore()
        }

        override fun setAlpha(alpha: Int) {
            inner.alpha = alpha
        }

        override fun setColorFilter(cf: ColorFilter?) {
            inner.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
