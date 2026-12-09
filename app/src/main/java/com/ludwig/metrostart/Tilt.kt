package com.ludwig.metrostart

import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Windows Phone's tactile tilt: the tile leans into the screen under your finger, so pressing a
 * corner pushes that corner down. Pressing the middle just sinks the whole tile a little.
 */
object Tilt {

    /** Most a tile leans, in degrees, at its very edge. Big tiles lean a little less. */
    const val MAX_DEG = 10f

    /** How much the tile sinks while pressed. */
    const val PRESS_SCALE = 0.965f

    /** Within this part of the middle the tile only sinks (no lean). */
    private const val DEAD_ZONE = 0.18f

    /** Flip these if a build ever leans the wrong way. */
    private const val SIGN_X = 1f
    private const val SIGN_Y = 1f

    private val IN = PathInterpolator(0.2f, 0f, 0f, 1f)

    /** How long a quick tap holds the lean before it springs back. */
    const val TAP_HOLD_MS = 110L

    /** How long the open waits after a quick tap, so the lean shows before the app grows out. */
    private const val TAP_OPEN_MS = 90L

    /** Delay before opening a tile tapped at [tappedAt] (uptime ms, 0 = no quick tap). */
    fun clickDelay(tappedAt: Long): Long {
        if (tappedAt <= 0L) return 0L
        val left = TAP_OPEN_MS - (android.os.SystemClock.uptimeMillis() - tappedAt)
        return if (left > 0L) left else 0L
    }

    /** Leans [v] toward the touch point ([x], [y] in the view's own coordinates). */
    fun press(v: View, x: Float, y: Float, density: Float) {
        val w = max(1, v.width).toFloat()
        val h = max(1, v.height).toFloat()
        val nx = ((x / w - 0.5f) * 2f).coerceIn(-1f, 1f)
        val ny = ((y / h - 0.5f) * 2f).coerceIn(-1f, 1f)
        // a big tile is stiffer: the same lean on a 4x4 tile would move its edges a lot
        val stiff = min(1f, 160f * density / max(w, h))
        val deg = MAX_DEG * (0.55f + 0.45f * stiff)
        v.cameraDistance = 8000f * density
        v.pivotX = w / 2f
        v.pivotY = h / 2f
        // Android's 3D rotation: +rotationY sends the right edge into the screen and
        // -rotationX sends the top edge in, so the pressed side always goes down
        val ry = if (abs(nx) < DEAD_ZONE) 0f else nx * deg * SIGN_Y
        val rx = if (abs(ny) < DEAD_ZONE) 0f else ny * deg * SIGN_X
        v.animate().rotationY(ry).rotationX(rx)
            .scaleX(PRESS_SCALE).scaleY(PRESS_SCALE)
            .setDuration(110).setInterpolator(IN).start()
    }
}
