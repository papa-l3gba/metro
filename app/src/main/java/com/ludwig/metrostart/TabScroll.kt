package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView

/**
 * A sideways scrolling row (the sports pivot names) that lives inside the page swiper:
 * it keeps the swipe while it can still scroll that way, and hands it to the pages at its ends.
 */
@SuppressLint("ViewConstructor")
class TabScroll(ctx: Context) : HorizontalScrollView(ctx) {

    private var downX = 0f

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFillViewport = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                parent?.requestDisallowInterceptTouchEvent(canScrollHorizontally(1) || canScrollHorizontally(-1))
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val stuck = (dx < 0 && !canScrollHorizontally(1)) || (dx > 0 && !canScrollHorizontally(-1))
                if (stuck) parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Brings [child] fully into view, smoothly. */
    fun reveal(child: View?) {
        val c = child ?: return
        post {
            if (width <= 0) return@post
            val want = when {
                c.left < scrollX -> c.left
                c.right > scrollX + width -> c.right - width
                else -> scrollX
            }
            smoothScrollTo(want, 0)
        }
    }
}
