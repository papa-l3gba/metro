package com.ludwig.metrostart

import android.view.ViewGroup
import android.widget.ScrollView

/**
 * The app list slides in like Windows Phone (Ludwig, Dec 11): while you swipe over to it, the
 * rows you can see trail a little behind each other, top row first, so the list glides in as a
 * smooth cascade and settles exactly in place when the page arrives. It only moves rows
 * sideways, on top of the page's own motion, and is tied to the finger (no timers).
 */
object AppListMotion {

    /** Extra trail of the first visible row and per row after it, as a share of the screen width. */
    private const val FIRST = 0.03f
    private const val STEP = 0.022f
    private const val MAX = 0.3f

    /** [fr] is 0 on Start and 1 when the app list is fully shown; [w] is the page width. */
    @JvmStatic
    fun follow(list: ViewGroup?, scroll: ScrollView?, fr: Float, w: Int) {
        val l = list ?: return
        val left = (1f - fr).coerceIn(0f, 1f)
        val top = scroll?.scrollY ?: 0
        val bottom = top + (scroll?.height ?: 0)
        var i = 0
        for (k in 0 until l.childCount) {
            val row = l.getChildAt(k) ?: continue
            val seen = left > 0f && row.bottom > top && row.top < bottom
            val tx = if (seen) {
                val share = (FIRST + STEP * i).coerceAtMost(MAX)
                i++
                left * w * share
            } else {
                0f
            }
            if (row.translationX != tx) row.translationX = tx
        }
    }
}
