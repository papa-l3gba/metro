package com.ludwig.metrostart

import android.animation.ValueAnimator
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Nothing styles: a short accent blink on an app's tile when a new notification for that app
 * comes in (like Nothing's glyph light). One quick glow in, then out, about 0.7 s; nothing keeps
 * running afterwards. Only new notifications blink: the first look at an app never does.
 */
object AccentPulse {

    private val seen = HashMap<String, Long>()

    /** Called with each app tile after the notifications changed. */
    @JvmStatic
    fun check(pkg: String?, tile: View?) {
        val p = pkg ?: return
        val newest = runCatching { NotifStore.latest(p)?.time }.getOrNull() ?: 0L
        val before = seen[p]
        seen[p] = maxOf(newest, before ?: 0L)
        if (before == null || newest <= before) return
        // only fresh ones (not an old message that got updated hours later)
        if (System.currentTimeMillis() - newest > 60_000L) return
        val v = tile ?: return
        if (!v.isAttachedToWindow || !v.isShown || v.windowVisibility != View.VISIBLE) return
        runCatching { hop(v) } // every style: the tile hops (Dec 17)
        if (NothingLook.enabled) runCatching { blink(v) }
    }

    /** A quick hop: the tile pops a little bigger and springs back. Only from rest. */
    private fun hop(v: View) {
        if (v.getTag(R.id.metro_hop) != null) return
        if (v.scaleX != 1f || v.scaleY != 1f || v.rotationX != 0f || v.rotationY != 0f) return
        v.setTag(R.id.metro_hop, true)
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 520L
        a.addUpdateListener {
            val f = it.animatedValue as? Float ?: 0f
            // up fast, then a small bounce down and settle
            val s = 1f + 0.09f * kotlin.math.sin(f * Math.PI * 2.0).toFloat() * (1f - f) * if (f < 0.5f) 1f else 0.5f
            v.scaleX = s
            v.scaleY = s
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                v.scaleX = 1f
                v.scaleY = 1f
                v.setTag(R.id.metro_hop, null)
            }
        })
        a.start()
    }

    private fun blink(v: View) {
        if (v.getTag(R.id.metro_pulse) != null) return
        val d = v.resources.displayMetrics.density
        val radius = ((v.background as? GradientDrawable)?.cornerRadius) ?: NothingLook.r(20f * d)
        val glow = GradientDrawable().apply {
            cornerRadius = radius
            setColor((NothingLook.RED and 0x00FFFFFF) or 0x59000000)
            setStroke(maxOf(2, (2f * d).toInt()), NothingLook.RED)
            alpha = 0
        }
        val old: Drawable? = v.foreground
        v.foreground = glow
        v.setTag(R.id.metro_pulse, true)
        val a = ValueAnimator.ofFloat(0f, 1f, 0f)
        a.duration = 700L
        a.interpolator = DecelerateInterpolator()
        a.addUpdateListener { glow.alpha = ((it.animatedValue as? Float ?: 0f) * 255f).toInt().coerceIn(0, 255) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                restore()
            }

            override fun onAnimationCancel(animation: android.animation.Animator) {
                restore()
            }

            private fun restore() {
                if (v.foreground === glow) v.foreground = old
                v.setTag(R.id.metro_pulse, null)
            }
        })
        a.start()
    }
}
