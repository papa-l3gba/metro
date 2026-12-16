package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup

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

    /**
     * The play button filled with Nothing red, white glyph and white ring on top, so it stays
     * visible on any tile colour (Ludwig, Dec 16: "put the play button in red").
     */
    @JvmStatic
    fun redPlay(v: View): View {
        v.background = Ring(0xFFFFFFFF.toInt(), NothingLook.RED)
        // the glyph stays white on the red disc, also in the light Nothing style
        v.setTag(R.id.metro_tint, NothingColors.INK_LIGHT)
        v.isClickable = true
        return v
    }

    private class Ring(private val color: Int, private val solid: Int? = null) : Drawable() {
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
            if (solid != null) {
                // darker red while pressed
                fill.color = if (pressed) darker(solid) else solid
                c.drawCircle(cx, cy, r, fill)
            } else if (pressed) {
                fill.color = (color and 0x00FFFFFF) or 0x40000000
                c.drawCircle(cx, cy, r, fill)
            }
            stroke.color = color
            stroke.strokeWidth = sw
            c.drawCircle(cx, cy, r, stroke)
        }

        private fun darker(c: Int): Int {
            val r = ((c shr 16) and 0xFF) * 3 / 4
            val g = ((c shr 8) and 0xFF) * 3 / 4
            val b = (c and 0xFF) * 3 / 4
            return (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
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

    /**
     * Keeps a row of round buttons fully inside [panel]: on small screens (FiiO M21 and the like)
     * the music card is short, so the buttons shrink until the row ends above the panel's bottom
     * padding instead of being cut off (Ludwig, Dec 11). They only ever shrink, never grow.
     */
    @JvmStatic
    fun fitInside(panel: ViewGroup, row: ViewGroup) {
        val min = (18 * panel.resources.displayMetrics.density).toInt()
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val over = row.bottom - (panel.height - panel.paddingBottom)
            if (over <= 0) return@addOnLayoutChangeListener
            var changed = false
            for (i in 0 until row.childCount) {
                val lp = row.getChildAt(i).layoutParams ?: continue
                if (lp.height <= min) continue
                val size = (lp.height - over).coerceAtLeast(min)
                if (size < lp.height) {
                    lp.width = size
                    lp.height = size
                    changed = true
                }
            }
            if (changed) row.post { row.requestLayout() }
        }
    }
}
