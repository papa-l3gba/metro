package com.ludwig.metrostart

import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * The one card entrance used everywhere in Fenêtres (Ludwig, Dec 2026: every popup and every new
 * screen must open like the other cards). The card rises a little and fades in, quick.
 * Use [rise] for any new popup, menu, reader or full-screen page instead of a custom animation.
 */
object CardMotion {

    /** How long a card takes to land, in ms. */
    const val RISE_MS = 160L

    /** How far below its spot a card starts, in dp. */
    const val RISE_DP = 30f

    private val EASE = DecelerateInterpolator(1.5f)

    /** Call right after the card's dialog is shown. */
    @JvmStatic
    fun rise(card: View?) {
        val v = card ?: return
        v.animate().cancel()
        v.alpha = 0f
        v.translationY = RISE_DP * v.resources.displayMetrics.density
        v.animate().alpha(1f).translationY(0f).setDuration(RISE_MS).setInterpolator(EASE).start()
    }
}
