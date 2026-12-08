package com.ludwig.metrostart

import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * A FrameLayout that shows every touch to [spy] before its children get it. When the spy
 * returns true (it took the gesture, like the pull-down to the notification shade), the rest of
 * the gesture is taken from the children, so a tile under the finger is cancelled, not opened.
 */
class TouchSpyFrame(c: Context, private val spy: (MotionEvent) -> Boolean) : FrameLayout(c) {

    private var steal = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) steal = false
        if (spy(ev)) steal = true
        return super.dispatchTouchEvent(ev) || steal
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = steal || super.onInterceptTouchEvent(ev)
}
