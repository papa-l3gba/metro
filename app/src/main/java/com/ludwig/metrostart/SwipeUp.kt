package com.ludwig.metrostart

import android.view.MotionEvent
import kotlin.math.abs

/**
 * Swipe up on Start opens the app list, like Samsung One UI (Ludwig, Dec 14). Mirrors the
 * pull-down to the notification shade: it only fires when the tiles can't scroll further down
 * (already at the end, or they fit on the screen), so normal tile scrolling is untouched. Tile
 * drags, edit mode and the Me / music tile swipes keep their own gestures.
 */
object SwipeUp {
    private var startY = -1f
    private var startX = 0f
    private var fired = false

    /** Returns true once it fired, so the touched tile is cancelled instead of opening. */
    @JvmStatic
    fun handle(act: MainActivity, ev: MotionEvent): Boolean = try {
        track(act, ev)
    } catch (t: Throwable) {
        startY = -1f
        false
    }

    private fun atEnd(act: MainActivity): Boolean =
        act.startScroll?.canScrollVertically(1) == false

    private fun blocked(act: MainActivity): Boolean =
        act.editMode || act.dragging || act.musicSwipe || act.page != 0

    private fun track(act: MainActivity, ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fired = false
                startY = if (!blocked(act) && atEnd(act)) ev.rawY else -1f
                startX = ev.rawX
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (fired) return true
                if (startY < 0f) return false
                if (blocked(act) || !atEnd(act)) {
                    startY = -1f
                    return false
                }
                val up = startY - ev.rawY
                if (up > act.dp(72f) && abs(ev.rawX - startX) < up) {
                    fired = true
                    startY = -1f
                    act.pager?.setPage(1, true)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                startY = -1f // two fingers: not a swipe up
                return fired
            }
            else -> {
                val was = fired
                startY = -1f
                fired = false
                return was
            }
        }
    }
}
