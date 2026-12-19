package com.ludwig.metrostart

import android.os.SystemClock
import java.util.Random

/**
 * Calmer Start (Ludwig, Dec 19): every live tile still turns on its own random timing, but two
 * tiles never start a flip or slide in the same moment. Any tile that wants to move asks [take];
 * when another tile moved less than [GAP_MS] ago it waits [retryMs] and asks again.
 * Kept in memory only: nothing is saved, so it can never affect old prefs.
 */
object FlipGate {

    /** Quiet time between two tile flips anywhere on Start, in ms (a slide lasts about 1.2 s). */
    const val GAP_MS = 1600L

    private var lastAt = 0L
    private val rnd = Random()

    /** True (and the slot is taken) when no other tile moved in the last [GAP_MS]. */
    @JvmStatic
    fun take(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - lastAt < GAP_MS) return false
        lastAt = now
        return true
    }

    /** True when another tile is still in its quiet time; does not take the slot. */
    @JvmStatic
    fun busy(): Boolean = SystemClock.uptimeMillis() - lastAt < GAP_MS

    /** Marks a flip that has already started (one that could not wait, such as a forced one). */
    @JvmStatic
    fun mark() {
        lastAt = SystemClock.uptimeMillis()
    }

    /** How long a tile that was turned away waits before asking again, with a little randomness. */
    @JvmStatic
    fun retryMs(): Long {
        val left = (GAP_MS - (SystemClock.uptimeMillis() - lastAt)).coerceAtLeast(0L)
        return left + 400L + rnd.nextInt(1400)
    }
}
