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

    /**
     * A rounded tile background with a whisper of top-to-bottom light (classic Windows modern feel)
     * so solid colour tiles have subtle depth without losing their flat Metro look.
     */
    @JvmStatic
    fun solidSheen(color: Int, maxR: Float): GradientDrawable {
        val top = lift(color, 0.06f)
        val bot = shade(color, 0.04f)
        return Fitted(maxR, intArrayOf(top, color, bot))
    }

    /** A top-to-bottom gradient tile background whose corner follows its own size. */
    @JvmStatic
    fun gradient(colors: IntArray, maxR: Float): GradientDrawable = Fitted(maxR, colors)

    private fun lift(c: Int, amount: Float): Int = android.graphics.Color.argb(
        android.graphics.Color.alpha(c),
        (android.graphics.Color.red(c) + (255 - android.graphics.Color.red(c)) * amount).toInt().coerceIn(0, 255),
        (android.graphics.Color.green(c) + (255 - android.graphics.Color.green(c)) * amount).toInt().coerceIn(0, 255),
        (android.graphics.Color.blue(c) + (255 - android.graphics.Color.blue(c)) * amount).toInt().coerceIn(0, 255),
    )

    private fun shade(c: Int, amount: Float): Int = android.graphics.Color.argb(
        android.graphics.Color.alpha(c),
        (android.graphics.Color.red(c) * (1f - amount)).toInt().coerceIn(0, 255),
        (android.graphics.Color.green(c) * (1f - amount)).toInt().coerceIn(0, 255),
        (android.graphics.Color.blue(c) * (1f - amount)).toInt().coerceIn(0, 255),
    )

    private class Fitted : GradientDrawable {
        private val maxR: Float

        constructor(maxR: Float) : super() {
            this.maxR = maxR
            cornerRadius = maxR
        }

        constructor(maxR: Float, colors: IntArray) : super(Orientation.TOP_BOTTOM, colors) {
            this.maxR = maxR
            cornerRadius = maxR
        }

        override fun onBoundsChange(r: Rect) {
            cornerRadius = fit(maxR, r.width(), r.height())
            super.onBoundsChange(r)
        }
    }
}
