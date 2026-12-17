package com.ludwig.metrostart

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView

/**
 * Album covers cross-fade (Ludwig, Dec 17): when the song changes on its own, or a sharper cover
 * of the same song arrives, the old picture melts into the new one instead of snapping.
 * The old cover is a snapshot laid on the view's overlay and faded out, so it works on any
 * ImageView whatever its crop. Runs only when the cover is on screen; nothing stays running.
 */
object CoverFade {

    /** How long the old cover takes to melt away, in ms. */
    const val FADE_MS = 500L

    private val EASE = DecelerateInterpolator(1.4f)

    /** Shows [next] in [iv], fading over from what it showed. Safe with nulls and odd states. */
    @JvmStatic
    fun swap(iv: ImageView?, next: Bitmap?) {
        val v = iv ?: return
        val old = (v.drawable as? BitmapDrawable)?.bitmap
        if (old === next && next != null) return
        if (old != null && next != null && same(old, next)) return // identical picture: nothing to show
        (v.getTag(R.id.metro_fade) as? ValueAnimator)?.end()
        val w = v.width
        val h = v.height
        val canFade = next != null && old != null && !old.isRecycled && v.isShown &&
            w > 0 && h > 0 && w.toLong() * h <= 4_000_000L && v.scrollX == 0
        if (!canFade) {
            v.setImageBitmap(next)
            return
        }
        val snap = runCatching {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }.getOrNull()
        v.setImageBitmap(next)
        if (snap == null) return
        val ghost = BitmapDrawable(v.resources, snap)
        ghost.setBounds(0, 0, w, h)
        runCatching { v.overlay.add(ghost) }.onFailure { return }
        val a = ValueAnimator.ofInt(255, 0)
        a.duration = FADE_MS
        a.interpolator = EASE
        a.addUpdateListener {
            ghost.alpha = it.animatedValue as Int
            v.invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                runCatching { v.overlay.remove(ghost) }
                if (v.getTag(R.id.metro_fade) === animation) v.setTag(R.id.metro_fade, null)
                v.invalidate()
            }
        })
        v.setTag(R.id.metro_fade, a)
        a.start()
    }

    private fun same(a: Bitmap, b: Bitmap): Boolean {
        if (a.isRecycled || b.isRecycled) return false
        if (a.width != b.width || a.height != b.height) return false
        return runCatching { a.sameAs(b) }.getOrDefault(false)
    }
}
