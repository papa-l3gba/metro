package com.ludwig.metrostart

import android.os.Handler

/**
 * Live tile timers that would only wake up to do nothing while Start is hidden (another app
 * open, screen locked) park here instead, and start again the moment Start comes back.
 * Saves battery: no tile timer runs in the background. Main thread only.
 */
object Wake {
    private class Parked(val handler: Handler, val run: Runnable, val delay: Long)

    private val parked = LinkedHashMap<Runnable, Parked>()

    /** Start is on screen and the screen is on: live tiles may tick. */
    @JvmStatic
    var live = true

    /** Timers that tick on their own check this: asleep means park until Start is back. */
    @JvmStatic
    fun sleeping(): Boolean = !live

    /** Runs [run] on [handler] [delay] ms after Start is next shown, instead of now. */
    @JvmStatic
    fun park(handler: Handler, run: Runnable, delay: Long) {
        handler.removeCallbacks(run)
        parked[run] = Parked(handler, run, delay.coerceAtLeast(0L))
    }

    /** The view went away: forget its parked timer. */
    @JvmStatic
    fun cancel(run: Runnable) {
        parked.remove(run)
    }

    /** Start is on screen again: every parked timer goes back to its own handler. */
    @JvmStatic
    fun resumed() {
        if (parked.isEmpty()) return
        val all = parked.values.toList()
        parked.clear()
        for (p in all) {
            runCatching {
                p.handler.removeCallbacks(p.run)
                p.handler.postDelayed(p.run, p.delay)
            }
        }
    }
}
