package com.ludwig.metrostart

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One page of the Home Assistant live tile, Windows Phone style: a big thin number with what it
 * means and which ones, no icon (Ludwig: no repeated info).
 */
object HaFace {
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

    /** The page and the texts MainActivity fills in. */
    class Views(val page: FrameLayout, val count: TextView, val what: TextView, val names: TextView?)

    fun page(ctx: Context, doors: Boolean, small: Boolean, wide: Boolean): Views {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        fun tv(size: Float, face: String, alpha: Float = 1f) = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = size
            this.alpha = alpha
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            typeface = Typeface.create(face, Typeface.NORMAL)
        }
        val w = FrameLayout(ctx)
        val count = tv(if (small) 30f else if (wide) 56f else 48f, "sans-serif-light")
        val what = tv(if (small) 11f else if (wide) 18f else 16f, "sans-serif")

        if (small) {
            val col = LinearLayout(ctx)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            col.addView(count, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.CENTER_HORIZONTAL })
            col.addView(what, LinearLayout.LayoutParams(WRAP, WRAP).also { it.gravity = Gravity.CENTER_HORIZONTAL })
            w.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
            return Views(w, count, what, null)
        }

        // no glyph or label on top: it said the same thing twice (Ludwig)
        // bottom: the big number with what it means (and which ones). Nothing may touch the
        // edges (Ludwig: it was cut): normal font padding, no negative margins.
        // modern two-weight look (Ludwig: make it better): bold condensed number and CAPS label,
        // the door/light names lighter underneath
        val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        count.includeFontPadding = true
        count.typeface = bold
        what.typeface = bold
        what.isAllCaps = true
        what.letterSpacing = 0.05f
        what.textSize = if (wide) 17f else 15f
        val names = tv(if (wide) 15f else 13f, "sans-serif", 0.7f)
        names.setSingleLine(false)
        names.maxLines = if (wide) 2 else 1
        names.setPadding(0, dp(1f), 0, 0)
        val block: LinearLayout
        if (wide) {
            // wide: number on the left, words beside it, centred on each other
            block = LinearLayout(ctx)
            block.gravity = Gravity.CENTER_VERTICAL
            block.addView(count)
            val side = LinearLayout(ctx)
            side.orientation = LinearLayout.VERTICAL
            side.addView(what)
            side.addView(names)
            block.addView(side, LinearLayout.LayoutParams(0, WRAP, 1f).also { it.leftMargin = dp(12f) })
        } else {
            // medium: Windows Phone stack, number then words, all at the bottom left
            block = LinearLayout(ctx)
            block.orientation = LinearLayout.VERTICAL
            block.addView(count)
            block.addView(what)
            block.addView(names)
        }
        // centred top to bottom, left aligned, now that nothing sits above it
        val blp = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_VERTICAL)
        blp.setMargins(dp(14f), dp(8f), dp(14f), dp(8f))
        w.addView(block, blp)
        return Views(w, count, what, names)
    }
}
