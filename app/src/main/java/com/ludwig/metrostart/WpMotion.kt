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
 *  - turnstile in: coming back to Start (from the lock screen or with the home button), they
 *    swing back in the same order; back from an app they are simply in place (settle),
 *  - the photos tile's slow pan across each picture.
 * Quick on purpose: Ludwig wants animations snappy.
 */
object WpMotion {

    /** How long each tile takes to swing out and in, in ms. */
    const val OUT_MS = 170L
    const val IN_MS = 320L

    /** Delay between two rows, and the most any tile waits. */
    private const val ROW_STAGGER_MS = 32L
    private const val COL_STAGGER_MS = 12L
    private const val MAX_DELAY_MS = 220L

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
                .setInterpolator(OUT_EASE).withLayer().start()
        }
    }

    /**
     * Back from an app: every tile is in place at once, so only the app's card moves
     * (Ludwig, Dec 27: he doesn't want the other tiles moving then).
     */
    @JvmStatic
    fun settle(canvas: ViewGroup) {
        out = false
        for (i in 0 until canvas.childCount) {
            val v = canvas.getChildAt(i) ?: continue
            v.animate().cancel()
            rest(v)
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
                .withLayer() // the tile turns as one picture: its numbers and words never shimmer
                .withEndAction {
                    v.scaleX = 1f
                    v.scaleY = 1f
                    rest(v)
                }
                .start()
        }
    }

    /** True while [follow] has the tiles turned (so it puts them back flat exactly once). */
    private var following = false

    /** Most a tile turns while you swipe away from Start; lower rows a bit more. */
    private const val SWIPE_DEG = 55f
    private const val SWIPE_ROW_EXTRA = 0.12f
    private const val SWIPE_MAX_DEG = 85f

    /**
     * Swiping between Start and the app list or calendar (Dec 17, Ludwig: the fly-in only
     * played "when I force it"): the tiles turn on the left-edge hinge with the finger, lower rows
     * turning further, so coming back they fly in every time and all land flat exactly when the
     * page arrives. [away] is 0 on Start, 1 when Start is fully off screen. No timers.
     */
    @JvmStatic
    fun follow(canvas: ViewGroup?, scrollY: Int, viewH: Int, cell: Int, density: Float, away: Float, editing: Boolean) {
        val c = canvas ?: return
        if (out) return // an app is opening: turnstileOut owns the tiles
        val a = away.coerceIn(0f, 1f)
        val on = enabled && !editing && a > 0f
        if (!on && !following) return
        following = on
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i) ?: continue
            if (!on) {
                if (v.rotationY != 0f) v.rotationY = 0f
                if (v.alpha != 1f) v.alpha = 1f
                if (v.scaleX != 1f) v.scaleX = 1f
                if (v.scaleY != 1f) v.scaleY = 1f
                if (v.pivotX != v.width / 2f) rest(v)
                flat(v)
                continue
            }
            val top = v.translationY - scrollY
            if (top + v.height < 0 || top > viewH) continue
            if (v.pivotX != -v.translationX) {
                v.animate().cancel()
                hinge(v, density)
            }
            // while it turns, the tile is drawn once and turned as a picture, so the text on it
            // doesn't redraw at every angle (that made numbers and words flicker, Dec 18)
            if (v.layerType != View.LAYER_TYPE_HARDWARE) v.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            val row = (top / cell.coerceAtLeast(1)).toInt().coerceAtLeast(0)
            v.rotationY = (a * SWIPE_DEG * (1f + SWIPE_ROW_EXTRA * row)).coerceAtMost(SWIPE_MAX_DEG)
            // gentle depth fade & shrink so swipe-away feels cohesive with turnstile out/in
            v.alpha = 1f - 0.55f * a
            val s = 1f - 0.06f * a
            v.scaleX = s
            v.scaleY = s
        }
    }

    /** The tile is back to normal drawing (no picture layer left behind). */
    private fun flat(v: View) {
        if (v.layerType == View.LAYER_TYPE_HARDWARE) v.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    /** Puts a tile back flat, centred pivot, full size and opacity. */
    @JvmStatic
    fun rest(v: View) {
        flat(v)
        v.rotationY = 0f
        v.rotationX = 0f
        v.scaleX = 1f
        v.scaleY = 1f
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
