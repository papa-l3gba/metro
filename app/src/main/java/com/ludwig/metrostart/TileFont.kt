package com.ludwig.metrostart

import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView

/**
 * Optional thin Segoe-style font for all tile text (Selawik, Microsoft's open Segoe UI look-alike,
 * SIL OFL). Tiles keep their exact sizes and spots: only the typeface of the text changes.
 * Light text gets Selawik Light, normal text Selawik, medium/bold text Selawik Semibold.
 * Monospace and anything that fails to load are left as they are.
 */
object TileFont {

    /** Settings: on = thin Segoe-style tile text. */
    @JvmStatic
    var enabled = false

    private var light: Typeface? = null
    private var regular: Typeface? = null
    private var semibold: Typeface? = null
    private var loaded = false

    private fun load(v: View) {
        if (loaded) return
        loaded = true
        val res = v.resources ?: return
        light = runCatching { res.getFont(R.font.selawik_light) }.getOrNull()
        regular = runCatching { res.getFont(R.font.selawik_regular) }.getOrNull()
        semibold = runCatching { res.getFont(R.font.selawik_semibold) }.getOrNull()
    }

    private fun ours(tf: Typeface?): Boolean =
        tf != null && (tf === light || tf === regular || tf === semibold)

    private fun pick(tf: Typeface?): Typeface? {
        if (tf === Typeface.MONOSPACE) return null
        val weight = if (Build.VERSION.SDK_INT >= 28 && tf != null) tf.weight
        else if (tf?.isBold == true) 700 else 400
        return when {
            weight >= 500 || tf?.isBold == true -> semibold
            weight <= 300 -> light
            else -> regular
        } ?: regular
    }

    @JvmStatic
    fun light(v: View): Typeface? {
        if (!enabled || NothingLook.enabled) return null
        load(v)
        return light ?: regular
    }

    @JvmStatic
    fun regular(v: View): Typeface? {
        if (!enabled || NothingLook.enabled) return null
        load(v)
        return regular
    }

    /** Swaps the typeface of every text inside [root] (once per view). */
    @JvmStatic
    fun apply(root: View?) {
        // the nothing style brings its own fonts
        if (!enabled || NothingLook.enabled || root == null) return
        load(root)
        if (regular == null) return
        walk(root)
    }

    private fun walk(v: View) {
        if (v is TextView) {
            val tf = v.typeface
            if (!ours(tf)) {
                val nf = pick(tf)
                if (nf != null) v.typeface = nf
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                walk(c)
            }
        }
    }

    /**
     * Keeps tile text in the thin font, also for text a live tile adds later: after each layout
     * the tiles are checked again (cheap: views already in the font are skipped).
     */
    @JvmStatic
    fun watch(canvas: ViewGroup?) {
        if (canvas == null || canvas.getTag(R.id.metro_font) != null) return
        val l = ViewTreeObserver.OnGlobalLayoutListener {
            // the swapped text is laid out again before it is ever drawn (no flicker)
            CrashGuard.safe("tile font") { DrawHold.around(canvas) { apply(canvas) } }
        }
        canvas.setTag(R.id.metro_font, l)
        canvas.viewTreeObserver.addOnGlobalLayoutListener(l)
    }
}
