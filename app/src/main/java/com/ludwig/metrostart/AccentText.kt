package com.ludwig.metrostart

import android.graphics.Color

/**
 * The accent as TEXT on the black pages (Ludwig, Dec 19): a dark accent (navy, dark red, brown...)
 * is unreadable as writing on black, so text gets a lighter shade of the same colour, just bright
 * enough to read. Tile fills keep the exact colour he picked; only writing goes through here.
 */
object AccentText {
    private const val MIN_CONTRAST = 4.5 // against black, WCAG AA for normal text

    /** [c] made readable on a black background: same hue, mixed with white only as much as needed. */
    @JvmStatic
    fun readable(c: Int): Int = runCatching {
        if (Color.alpha(c) == 0) return@runCatching Color.WHITE
        val solid = c or 0xFF000000.toInt()
        if (contrastOnBlack(solid) >= MIN_CONTRAST) return@runCatching solid
        // binary search the smallest white mix that reaches the contrast
        var lo = 0f
        var hi = 1f
        repeat(12) {
            val mid = (lo + hi) / 2f
            if (contrastOnBlack(mix(solid, mid)) >= MIN_CONTRAST) hi = mid else lo = mid
        }
        mix(solid, hi)
    }.getOrDefault(c)

    private fun mix(c: Int, t: Float): Int {
        fun ch(v: Int) = (v + (255 - v) * t).toInt().coerceIn(0, 255)
        return Color.rgb(ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
    }

    private fun lin(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
    }

    private fun contrastOnBlack(c: Int): Double {
        val l = 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))
        return (l + 0.05) / 0.05
    }
}
