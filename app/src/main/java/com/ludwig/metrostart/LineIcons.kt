package com.ludwig.metrostart

import android.content.SharedPreferences
import android.graphics.Bitmap

/**
 * Thin white line icons for the nothing styles (like Nothing's own monochrome icon pack): the
 * white glyph keeps only its outline, so filled shapes become thin strokes and holes become
 * rings. Parts that are already thin stay as they are.
 *
 * Pref "nothingLineIcons" (boolean, default on) only matters while a nothing style is on.
 * An icon pack or a tile's own icon choice always wins.
 */
object LineIcons {

    const val PREF = "nothingLineIcons"

    @JvmStatic
    fun on(sp: SharedPreferences?): Boolean =
        NothingLook.enabled && runCatching { sp?.getBoolean(PREF, true) ?: true }.getOrDefault(true)

    @JvmStatic
    fun set(sp: SharedPreferences?, on: Boolean) {
        runCatching { sp?.edit()?.putBoolean(PREF, on)?.apply() }
    }

    /** The outline of a white glyph, or the glyph itself if anything goes wrong. */
    @JvmStatic
    fun outline(src: Bitmap?): Bitmap? {
        val b = src ?: return null
        return runCatching { stroke(b) }.getOrDefault(b)
    }

    private fun stroke(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return b
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val a = IntArray(w * h) { px[it] ushr 24 }
        // the line is about 1/22 of the icon, at least 1.5 pixels
        val t = maxOf(1, Math.round(maxOf(w, h) / 44f))
        val eroded = minFilter(minFilter(a, w, h, t, true), w, h, t, false)
        val out = IntArray(w * h)
        for (i in out.indices) {
            val v = (a[i] - eroded[i]).coerceIn(0, 255)
            out[i] = (v shl 24) or 0x00FFFFFF
        }
        val r = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        r.setPixels(out, 0, w, 0, 0, w, h)
        return r
    }

    /** Smallest alpha within [r] pixels along one direction (outside the picture counts as 0). */
    private fun minFilter(a: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean): IntArray {
        val out = IntArray(a.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var m = 255
                for (k in -r..r) {
                    val xx = if (horizontal) x + k else x
                    val yy = if (horizontal) y else y + k
                    val v = if (xx < 0 || yy < 0 || xx >= w || yy >= h) 0 else a[yy * w + xx]
                    if (v < m) {
                        m = v
                        if (m == 0) break
                    }
                }
                out[y * w + x] = m
            }
        }
        return out
    }
}
