package com.ludwig.metrostart

import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Corner size that follows the tile's size (Ludwig, Dec 17). A fixed 20dp corner made a small
 * 1x1 tile look nearly round; a plain 18% of its side (build 541) looked too tight next to the
 * big tiles. The eye wants the SAME curve: the corner shrinks with the square root of the
 * size, so a small tile keeps about 3/4 of the big corner (~15dp on a phone) and big tiles
 * keep the style's normal corner.
 */
object TileCorners {

    private const val RATIO = 0.18f

    @JvmStatic
    fun fit(maxR: Float, w: Int, h: Int): Float {
        if (maxR <= 0f) return 0f
        val side = min(w, h)
        if (side <= 0) return maxR
        // the side at which a tile gets the full corner; smaller tiles ease off gently
        val full = maxR / RATIO
        if (side >= full) return maxR
        return maxR * sqrt(side / full)
    }

    /** A solid rounded tile background whose corner follows its own size. */
    @JvmStatic
    fun solid(color: Int, maxR: Float): GradientDrawable = Fitted(maxR).apply { setColor(color) }

    /** A solid rounded tile background with an optional hairline border. */
    @JvmStatic
    fun solid(color: Int, maxR: Float, strokePx: Int, strokeColor: Int): GradientDrawable =
        Fitted(maxR).apply {
            setColor(color)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    private class Fitted(private val maxR: Float) : GradientDrawable() {
        init {
            cornerRadius = maxR
        }

        override fun onBoundsChange(r: Rect) {
            cornerRadius = fit(maxR, r.width(), r.height())
            super.onBoundsChange(r)
        }
    }
}
