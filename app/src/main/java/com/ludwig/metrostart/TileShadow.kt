package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider

/**
 * A soft, subtle shadow under every Start tile (Ludwig, Dec 11), so tiles lift a little off a
 * picture or gradient background. On plain black it simply can't be seen. See-through and glass
 * tiles cast a lighter shadow, so it never muddies them.
 */
object TileShadow {

    private const val LIFT_DP = 2.5f

    @JvmStatic
    fun apply(v: View, wall: String?, glass: Boolean, alphaPct: Int) {
        runCatching {
            val inner = v.outlineProvider ?: ViewOutlineProvider.BOUNDS
            val seeThrough = TileLook.hasBackground(wall) && alphaPct in 1..99
            val lightNothing = NothingLook.enabled && NothingLook.light
            val strength = when {
                glass -> 0.45f
                seeThrough -> (alphaPct / 100f) * 0.7f
                lightNothing -> 0.35f
                else -> 0.85f
            }
            v.outlineProvider = Shaped(inner, strength)
            v.elevation = (if (lightNothing) 1.5f else LIFT_DP) * v.resources.displayMetrics.density
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                v.outlineAmbientShadowColor = Color.BLACK
                v.outlineSpotShadowColor = Color.BLACK
            }
        }
    }

    /** Same shape as the tile's own outline (square or rounded); its alpha sets how dark the shadow is. */
    private class Shaped(private val inner: ViewOutlineProvider, private val strength: Float) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            inner.getOutline(view, outline)
            outline.alpha = strength
        }
    }
}
