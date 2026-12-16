package com.ludwig.metrostart

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import java.util.Locale

/**
 * The red accents of the nothing style's clock tile (Ludwig: "make it look way nicer"):
 * separators become a small round red dot (the same dot as before the date) and a red slash,
 * labels go a little quieter and the numbers stay bright, all in the monospace uppercase type.
 * Only used while the nothing style is on; the Windows look keeps its plain "·" and "/".
 */
object NothingAccent {

    /** "CLOUDY ● 4° / -2°": condition a bit dim, red dot, temperatures bright, red slash. */
    fun weather(cond: String, high: String, low: String): CharSequence {
        val b = SpannableStringBuilder()
        dim(b, up(cond), 0.7f)
        dot(b)
        b.append(high)
        slash(b)
        b.append(low)
        return b
    }

    /** "SUNRISE 7:29 ● SUNSET 4:11": labels quiet, times bright, a red dot between. */
    fun sun(rise: String, set: String): CharSequence {
        val b = SpannableStringBuilder()
        dim(b, "SUNRISE ", 0.55f)
        b.append(rise)
        dot(b)
        dim(b, "SUNSET ", 0.55f)
        b.append(set)
        return b
    }

    /**
     * The music card's play/pause button in the nothing styles: glyph and round outline in the
     * accent (Ludwig picked blue, so it follows the pick). Prev/next stay white. No-op elsewhere.
     */
    @JvmStatic
    fun playButton(i: android.view.View?, round: Boolean) {
        if (!NothingLook.enabled) return
        val b = i as? Icon ?: return
        runCatching {
            b.setColor(NothingLook.RED)
            if (round) RoundIcon.ring(b, NothingLook.RED)
        }
    }

    /**
     * The nothing clock, two-tone like Nothing's own widgets: hours in the tile's ink, minutes in
     * the accent. Works for "8:25" and the medium tile's "08\n25".
     */
    fun time(s: String): CharSequence {
        val cut = s.indexOfFirst { it == ':' || it == '\n' }
        if (cut < 0 || cut >= s.length - 1) return s
        val b = SpannableStringBuilder(s)
        b.setSpan(ForegroundColorSpan(NothingLook.RED), cut + 1, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    /** "3°" with the degree sign in the accent. */
    fun temp(s: String): CharSequence {
        val i = s.lastIndexOf('°')
        if (i < 0) return s
        val b = SpannableStringBuilder(s)
        b.setSpan(ForegroundColorSpan(NothingLook.RED), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    /** A tile name with its first letter in the accent ("PHONE" -> red P). */
    @JvmStatic
    fun firstLetter(s: String): CharSequence {
        val i = s.indexOfFirst { it.isLetterOrDigit() }
        if (i < 0) return s
        val b = SpannableStringBuilder(s)
        b.setSpan(ForegroundColorSpan(NothingLook.RED), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return b
    }

    private fun up(s: String) = s.uppercase(Locale.getDefault())

    private fun dim(b: SpannableStringBuilder, s: String, f: Float) {
        val start = b.length
        b.append(s)
        b.setSpan(Fade(f), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun dot(b: SpannableStringBuilder) {
        val start = b.length
        b.append("·")
        b.setSpan(RedDot(), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun slash(b: SpannableStringBuilder) {
        b.append(" ")
        val start = b.length
        b.append("/")
        b.setSpan(ForegroundColorSpan(NothingLook.RED), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        b.append(" ")
    }

    /** Dims the text relative to whatever ink the tile uses (dark, light or a picked colour). */
    private class Fade(private val f: Float) : CharacterStyle() {
        override fun updateDrawState(tp: TextPaint) {
            tp.alpha = (tp.alpha * f).toInt().coerceIn(0, 255)
        }
    }

    /** A filled red circle with even room on both sides, centred on the capitals. */
    private class RedDot : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            return (paint.textSize * 1.05f).toInt().coerceAtLeast(1)
        }

        override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val sz = paint.textSize
            val r = (sz * 0.13f).coerceAtLeast(1.5f)
            // the middle of a capital letter: about a third of the text size above the baseline
            val cy = y - sz * 0.36f
            val old = paint.color
            val oldStyle = paint.style
            paint.color = NothingLook.RED
            paint.style = Paint.Style.FILL
            c.drawCircle(x + getSize(paint, text, start, end, null) / 2f, cy, r, paint)
            paint.color = old
            paint.style = oldStyle
        }
    }
}
