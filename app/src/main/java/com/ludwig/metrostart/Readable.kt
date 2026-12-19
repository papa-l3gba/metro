package com.ludwig.metrostart

import android.graphics.drawable.GradientDrawable
import android.widget.TextView

/**
 * Text that reads on busy tiles (Ludwig, Dec 19, like the YouTube title fix of Dec 18): words that
 * sit on a picture get a deep dark fade behind them and a solid black shadow. Purely visual,
 * nothing saved.
 */
object Readable {

    /** Clear at the top, near black at the bottom: the YouTube tile's fade. */
    @JvmStatic
    fun fade(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x00000000, 0x00000000, 0x66000000, 0xB3000000.toInt(), 0xE0000000.toInt()),
    )

    /** A low fade for a small name in the bottom corner (photos, Immich): the picture stays clear. */
    @JvmStatic
    fun footFade(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x00000000, 0x00000000, 0x00000000, 0x4D000000, 0xA6000000.toInt()),
    )

    /** A solid black shadow under the letters, so they stand out on any picture. */
    @JvmStatic
    fun lift(vararg views: TextView?) {
        for (v in views) {
            val t = v ?: continue
            runCatching {
                val r = 8f * t.resources.displayMetrics.density / 2.5f
                t.setShadowLayer(r.coerceAtLeast(4f), 0f, 1f, 0xFF000000.toInt())
            }
        }
    }
}
