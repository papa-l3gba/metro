package com.ludwig.metrostart

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView

/**
 * The original Windows Phone moves:
 *  - turnstile out: when an app opens, the tiles swing away one after the other on a hinge at the
 *    left edge of the screen, top rows first (the tapped tile is under the opening card),
 *  - turnstile in: coming back to Start (from an app, the lock screen or the home button), they
 *    swing back in the same order,
 *  - the photos tile's slow pan across each picture.
 * Quick on purpose: Ludwig wants animations snappy.
 */
object WpMotion {

    /** How long each tile takes to swing out and in, in ms. */
    const val OUT_MS = 170L
    const val IN_MS = 420L

    /** Delay between two rows, and the most any tile waits. */
    private const val ROW_STAGGER_MS = 45L
    private const val COL_STAGGER_MS = 15L
    private const val MAX_DELAY_MS = 330L

    /** How far a tile is turned when it is out, in degrees. */
    private const val OUT_DEG = 80f
    private const val IN_FROM_DEG = 80f

    /** Tiles flying in start this small and grow to full size (Dec 17: clearly visible). */
    private const val IN_FROM_SCALE = 0.86f

    private val OUT_EASE = PathInterpolator(0.6f, 0f, 1f, 1f)
    private val IN_EASE = PathInterpolator(0.1f, 0.9f, 0.2f, 1f)

    /** True while the tiles are swung out (an app is opening or open). */
    @JvmStatic
    var out = false
        private set

    /** Settings: tiles turn in/out Windows Phone style. Off = they simply stay put. */
    @JvmStatic
    var enabled = true

    private fun delayFor(v: View, scrollY: Int, cell: Int): Long {
        val row = ((v.translationY - scrollY) / cell.coerceAtLeast(1)).toInt().coerceAtLeast(0)
        val col = (v.translationX / cell.coerceAtLeast(1)).toInt().coerceAtLeast(0)
        return (row * ROW_STAGGER_MS + col * COL_STAGGER_MS).coerceAtMost(MAX_DELAY_MS)
    }

    private fun hinge(v: View, density: Float) {
        v.cameraDistance = 12000f * density
        // the hinge is the left edge of the screen, like Windows Phone
        v.pivotX = -v.translationX
        v.pivotY = v.height / 2f
        v.rotationX = 0f
    }

    /** Tiles swing out, top rows first. [keep] stays (the tile the app grows out of). */
    @JvmStatic
    fun turnstileOut(canvas: ViewGroup, keep: View?, scrollY: Int, viewH: Int, cell: Int, density: Float) {
        if (!enabled) return
        out = true
        for (i in 0 until canvas.childCount) {
            val v = canvas.getChildAt(i)
            if (v === keep) continue
            val top = v.translationY - scrollY
            v.animate().cancel()
            if (top + v.height < 0 || top > viewH) {
                // off screen: just hide it, no need to animate
                v.alpha = 0f
                continue
            }
            hinge(v, density)
            v.animate().rotationY(OUT_DEG).alpha(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(delayFor(v, scrollY, cell)).setDuration(OUT_MS)
                .setInterpolator(OUT_EASE).start()
        }
    }

    /** Every tile swings in, top rows first, and ends exactly flat at full size. */
    @JvmStatic
    fun turnstileIn(canvas: ViewGroup, scrollY: Int, viewH: Int, cell: Int, density: Float) {
        out = false
        for (i in 0 until canvas.childCount) {
            val v = canvas.getChildAt(i)
            v.animate().cancel()
            if (!enabled) {
                rest(v)
                continue
            }
            val top = v.translationY - scrollY
            if (top + v.height < 0 || top > viewH) {
                rest(v)
                continue
            }
            hinge(v, density)
            v.rotationY = IN_FROM_DEG
            v.alpha = 0f
            v.scaleX = IN_FROM_SCALE
            v.scaleY = IN_FROM_SCALE
            v.animate().rotationY(0f).alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(delayFor(v, scrollY, cell)).setDuration(IN_MS)
                .setInterpolator(IN_EASE)
                .withEndAction {
                    v.scaleX = 1f
                    v.scaleY = 1f
                    rest(v)
                }
                .start()
        }
    }

    /** Puts a tile back flat, centred pivot, fully visible. */
    @JvmStatic
    fun rest(v: View) {
        v.rotationY = 0f
        v.rotationX = 0f
        v.alpha = 1f
        v.pivotX = v.width / 2f
        v.pivotY = v.height / 2f
    }

    /** Windows Phone photos tile: the picture drifts slowly across the tile while it shows. */
    @JvmStatic
    fun panPhoto(iv: ImageView) {
        (iv.getTag(R.id.metro_pan) as? ValueAnimator)?.cancel()
        val dirX = if (Math.random() < 0.5) -1f else 1f
        val dirY = if (Math.random() < 0.5) -1f else 1f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 14_000L
        a.interpolator = null
        a.addUpdateListener { va ->
            val f = va.animatedValue as Float
            val s = 1.12f + 0.06f * f
            iv.scaleX = s
            iv.scaleY = s
            iv.translationX = dirX * iv.width * 0.04f * (f - 0.5f) * 2f
            iv.translationY = dirY * iv.height * 0.03f * (f - 0.5f) * 2f
        }
        iv.setTag(R.id.metro_pan, a)
        a.start()
    }
}
