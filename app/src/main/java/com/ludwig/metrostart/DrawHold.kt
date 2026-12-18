package com.ludwig.metrostart

import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver

/**
 * Tile text gets its font (thin font, nothing style) right after a layout. Android had already
 * measured that text in the old font, so for one frame the numbers and words showed at the wrong
 * size and spot, then jumped: the small "glitch" on Start when the phone is unlocked or you come
 * back to it (Ludwig, Dec 18). When a font swap asks for a new layout, the next frame is skipped
 * once, so the screen only ever shows the text already laid out in its final font.
 */
object DrawHold {

    /** Never skip frames back to back: at most one skip in this many ms (no frozen screen). */
    private const val GAP_MS = 250L

    private var lastAt = 0L

    /**
     * Runs [change] (a font/style pass) during a layout callback of [root]. If it asked for a new
     * layout, the frame about to be drawn is dropped so the next one shows the settled text.
     */
    @JvmStatic
    fun around(root: View?, change: () -> Unit) {
        val r = root
        if (r == null) {
            change()
            return
        }
        val before = r.isLayoutRequested
        change()
        if (before || !r.isLayoutRequested) return
        val now = SystemClock.uptimeMillis()
        if (now - lastAt < GAP_MS) return
        lastAt = now
        runCatching {
            val vto = r.viewTreeObserver
            if (!vto.isAlive) return
            vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    runCatching { if (r.viewTreeObserver.isAlive) r.viewTreeObserver.removeOnPreDrawListener(this) }
                    // only skip while the new layout is still to come
                    return !r.isLayoutRequested
                }
            })
        }
    }
}
