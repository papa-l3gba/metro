package com.ludwig.metrostart

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.widget.TextView
import java.util.WeakHashMap

/**
 * Long titles on tiles without the "..." cut (Ludwig, Dec 15): the text first shrinks a little to
 * fit, and only if it still doesn't, it slowly scrolls (one line) or uses its last line with a cut
 * (several lines). The tile and its layout never change size. Never throws.
 */
object TextFit {

    /** Each view's own text size (px), so a short title after a long one goes back to full size. */
    private val base = WeakHashMap<TextView, Float>()

    private fun baseOf(tv: TextView): Float = base.getOrPut(tv) { tv.textSize }

    /** What each view was last fitted for (text and width): the same again changes nothing. */
    private val done = WeakHashMap<TextView, String>()

    private fun same(tv: TextView, w: Int): Boolean {
        val k = "$w|${tv.text}"
        if (done[tv] == k) return true
        done[tv] = k
        return false
    }

    /** One line: shrink down to [minScale] of the size, then scroll slowly if still too long. */
    @JvmStatic
    @JvmOverloads
    fun oneLine(tv: TextView?, minScale: Float = 0.72f) {
        val v = tv ?: return
        runCatching { baseOf(v) }
        v.post { runCatching { fitOne(v, minScale) } }
    }

    private fun fitOne(tv: TextView, minScale: Float) {
        val full = baseOf(tv)
        val w = tv.width - tv.totalPaddingLeft - tv.totalPaddingRight
        if (w <= 0 || same(tv, w)) return
        val text = tv.text?.toString().orEmpty()
        val paint = TextPaint(tv.paint)
        var size = full
        val min = full * minScale
        while (size > min) {
            paint.textSize = size
            if (paint.measureText(text) <= w) break
            size -= full * 0.04f
        }
        size = size.coerceAtLeast(min)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        paint.textSize = size
        if (paint.measureText(text) > w) {
            tv.ellipsize = TextUtils.TruncateAt.MARQUEE
            tv.marqueeRepeatLimit = -1
            tv.isSelected = true // a marquee only runs while selected
        } else {
            tv.ellipsize = TextUtils.TruncateAt.END
            tv.isSelected = false
        }
    }

    /** Up to [maxLines] lines: shrink down to [minScale] of the size until the whole text fits. */
    @JvmStatic
    @JvmOverloads
    fun lines(tv: TextView?, maxLines: Int, minScale: Float = 0.75f) {
        val v = tv ?: return
        runCatching { baseOf(v) }
        v.post { runCatching { fitLines(v, maxLines, minScale) } }
    }

    private fun fitLines(tv: TextView, maxLines: Int, minScale: Float) {
        val full = baseOf(tv)
        val w = tv.width - tv.totalPaddingLeft - tv.totalPaddingRight
        if (w <= 0 || same(tv, w)) return
        val text = tv.text ?: return
        val paint = TextPaint(tv.paint)
        var size = full
        val min = full * minScale
        while (size > min) {
            paint.textSize = size
            val lay = StaticLayout.Builder.obtain(text, 0, text.length, paint, w)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(tv.includeFontPadding)
                .build()
            if (lay.lineCount <= maxLines) break
            size -= full * 0.04f
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, size.coerceAtLeast(min))
        tv.maxLines = maxLines
        tv.ellipsize = TextUtils.TruncateAt.END
    }
}
