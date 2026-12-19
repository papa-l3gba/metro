package com.ludwig.metrostart

import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ScrollView

/**
 * Windows Phone overscroll (Dec 17): pull past the end of a list and its content squeezes
 * together a little, then springs back when you let go. Only while the finger pulls; nothing
 * runs otherwise. Never takes the touch, so scrolling works exactly as before.
 */
object Squish {

    /** Most the content squeezes, as a share of its height on screen. */
    private const val MAX = 0.07f

    /** How much pull (px) per 1 of squeeze before the limit: higher = stiffer. */
    private const val STIFF_DP = 1400f

    /**
     * Watches [scroll] (a ScrollView or a virtualized ListView). [top] = the top end squishes too
     * (off on Start, where pulling down at the top opens the notification shade).
     */
    @JvmStatic
    fun attach(scroll: View, top: Boolean) {
        scroll.setOnTouchListener(Watcher(top))
    }

    private class Watcher(private val top: Boolean) : View.OnTouchListener {
        private var lastY = Float.NaN
        private var pull = 0f // > 0 pulling past the bottom, < 0 past the top

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val content = (v as? ScrollView)?.getChildAt(0) ?: v
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = e.rawY
                    pull = 0f
                }
                MotionEvent.ACTION_MOVE -> {
                    val y = e.rawY
                    if (lastY.isNaN()) {
                        lastY = y
                        return false
                    }
                    val dy = lastY - y // > 0 finger going up = scrolling down the list
                    lastY = y
                    val atBottom = !v.canScrollVertically(1)
                    val atTop = !v.canScrollVertically(-1)
                    pull = when {
                        pull > 0f || (pull == 0f && dy > 0f && atBottom) -> (pull + dy).coerceAtLeast(0f)
                        top && (pull < 0f || (pull == 0f && dy < 0f && atTop)) -> (pull + dy).coerceAtMost(0f)
                        else -> 0f
                    }
                    apply(v, content, pull)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    lastY = Float.NaN
                    if (pull != 0f || content.scaleY != 1f) {
                        pull = 0f
                        content.animate().scaleY(1f).setDuration(260)
                            .setInterpolator(OvershootInterpolator(0.9f)).start()
                    }
                }
            }
            return false
        }

        private fun apply(container: View, content: View, p: Float) {
            if (p == 0f) {
                if (content.scaleY != 1f) content.scaleY = 1f
                return
            }
            content.animate().cancel()
            val stiff = STIFF_DP * container.resources.displayMetrics.density
            val raw = kotlin.math.abs(p) / stiff
            val s = MAX * (raw / (raw + 0.15f)) * 1.15f // eases into the limit, never past it
            // squeeze toward the far end: pulling at the bottom, the bottom edge stays put
            if (container is ScrollView && content !== container) {
                content.pivotY = if (p > 0f) (container.scrollY + container.height).toFloat() else container.scrollY.toFloat()
            } else {
                content.pivotY = if (p > 0f) content.height.toFloat() else 0f
            }
            content.scaleY = 1f - s.coerceAtMost(MAX)
        }
    }
}
