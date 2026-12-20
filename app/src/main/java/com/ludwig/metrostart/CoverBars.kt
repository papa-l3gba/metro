package com.ludwig.metrostart

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build

/**
 * Video thumbnails (YouTube) often come with black bars baked into the picture, above and below
 * or on the sides. On the wide music card that showed as a cut, letterboxed cover (Ludwig, Dec 20).
 * This cuts those plain black bars off so the picture fills its space. Real covers are left as they
 * are: only rows/columns that are black all the way across count, both sides must have them, and
 * the other two sides must have none.
 * Any failure gives back the picture untouched.
 */
object CoverBars {

    private var lastIn: Bitmap? = null
    private var lastOut: Bitmap? = null

    /** [b] without its black letterbox / pillarbox bars; the same picture when it has none. */
    @JvmStatic
    @Synchronized
    fun trim(b: Bitmap?): Bitmap? {
        val src = b ?: return null
        if (src === lastIn) return lastOut ?: src
        val out = try {
            cut(src)
        } catch (e: Throwable) {
            src
        }
        lastIn = src
        lastOut = out
        return out
    }

    private fun cut(b: Bitmap): Bitmap {
        if (b.isRecycled) return b
        if (Build.VERSION.SDK_INT >= 26 && b.config == Bitmap.Config.HARDWARE) return b
        val w = b.width
        val h = b.height
        if (w < 16 || h < 16) return b
        val top = run(h) { y -> blackRow(b, y, w) }
        val bottom = run(h) { y -> blackRow(b, h - 1 - y, w) }
        val left = run(w) { x -> blackCol(b, x, h) }
        val right = run(w) { x -> blackCol(b, w - 1 - x, h) }
        // a real bar: on both sides, at least 4% each, and the picture left is a good size
        // Only one direction: a dark cover with a black frame all round stays as it is.
        val cutV = top >= h * 0.04f && bottom >= h * 0.04f && h - top - bottom >= h * 0.4f && left == 0 && right == 0
        val cutH = left >= w * 0.04f && right >= w * 0.04f && w - left - right >= w * 0.4f && top == 0 && bottom == 0
        if (!cutV && !cutH) return b
        val x0 = if (cutH) left + 1 else 0
        val x1 = if (cutH) w - right - 1 else w
        val y0 = if (cutV) top + 1 else 0
        val y1 = if (cutV) h - bottom - 1 else h
        if (x1 - x0 < 8 || y1 - y0 < 8) return b
        return Bitmap.createBitmap(b, x0, y0, x1 - x0, y1 - y0)
    }

    /** How many lines from the edge are black (stops at half). */
    private inline fun run(n: Int, black: (Int) -> Boolean): Int {
        var i = 0
        while (i < n / 2 && black(i)) i++
        return i
    }

    private fun dark(c: Int): Boolean =
        maxOf(Color.red(c), Color.green(c), Color.blue(c)) < 24

    private fun blackRow(b: Bitmap, y: Int, w: Int): Boolean {
        val step = maxOf(1, w / 24)
        var x = 0
        while (x < w) {
            if (!dark(b.getPixel(x, y))) return false
            x += step
        }
        return dark(b.getPixel(w - 1, y))
    }

    private fun blackCol(b: Bitmap, x: Int, h: Int): Boolean {
        val step = maxOf(1, h / 24)
        var y = 0
        while (y < h) {
            if (!dark(b.getPixel(x, y))) return false
            y += step
        }
        return dark(b.getPixel(x, h - 1))
    }
}
