package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View

/**
 * Windows Phone music buttons: the glyph inside a thin outline circle, like the
 * previous / play / next buttons of the WP music player. Pressing fills the circle softly.
 */
object RoundIcon {

    /** Glyph padding inside the ring, so the glyph sits small in the circle like on WP. */
    const val PAD = 0.31f

    /** Gives [v] (an [Icon] with [PAD]) its round outline. */
    @JvmStatic
    @JvmOverloads
    fun ring(v: View, color: Int = 0xFFFFFFFF.toInt()): View {
        v.background = Ring(color)
        v.isClickable = true
        return v
    }

    private class Ring(private val color: Int) : Drawable() {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var pressed = false

        override fun draw(c: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            val sw = maxOf(1.5f, s * 0.045f)
            val r = s / 2f - sw
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            if (pressed) {
                fill.color = (color and 0x00FFFFFF) or 0x40000000
                c.drawCircle(cx, cy, r, fill)
            }
            stroke.color = color
            stroke.strokeWidth = sw
            c.drawCircle(cx, cy, r, stroke)
        }

        override fun isStateful() = true

        override fun onStateChange(state: IntArray): Boolean {
            val p = state.contains(android.R.attr.state_pressed)
            if (p == pressed) return false
            pressed = p
            invalidateSelf()
            return true
        }

        override fun setAlpha(alpha: Int) {
            stroke.alpha = alpha
        }

        override fun setColorFilter(cf: ColorFilter?) {
            stroke.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
