package com.ludwig.metrostart

import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import kotlin.math.min

/**
 * Corner size that follows the tile's size (Ludwig, Dec 17: small tiles looked too round).
 * A fixed 20dp corner turned a small 1x1 tile into a near circle while the big tiles stayed
 * softly rounded. Every tile now gets the same rounding in proportion: about 18% of its
 * shorter side, never more than the style's normal corner. Big tiles look exactly as before.
 */
object TileCorners {

    private const val RATIO = 0.18f

    @JvmStatic
    fun fit(maxR: Float, w: Int, h: Int): Float {
        if (maxR <= 0f) return 0f
        val side = min(w, h)
        if (side <= 0) return maxR
        return min(maxR, side * RATIO)
    }

    /** A solid rounded tile background whose corner follows its own size. */
    @JvmStatic
    fun solid(color: Int, maxR: Float): GradientDrawable = Fitted(maxR).apply { setColor(color) }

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
