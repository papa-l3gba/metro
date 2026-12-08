package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One page of the Home Assistant live tile, Windows Phone style (Ludwig: nicer writing): a small
 * door or bulb glyph with "doors"/"lights" at the top, then at the bottom a big thin number with
 * what it means and which ones beside it.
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
        val count = tv(if (small) 30f else if (wide) 52f else 40f, "sans-serif-light")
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

        // top: the glyph and what this page is about, quiet
        val top = LinearLayout(ctx)
        top.gravity = Gravity.CENTER_VERTICAL
        val g = dp(if (wide) 18f else 16f)
        top.addView(Glyph(ctx, doors), LinearLayout.LayoutParams(g, g))
        val label = tv(if (wide) 14f else 12f, "sans-serif", 0.8f)
        label.text = if (doors) "doors" else "lights"
        label.setPadding(dp(7f), 0, 0, 0)
        top.addView(label)
        val tlp = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
        tlp.setMargins(dp(12f), dp(10f), dp(12f), 0)
        w.addView(top, tlp)

        // bottom: the big number with what it means (and which ones). Nothing may touch the
        // edges (Ludwig: it was cut): normal font padding, no negative margins.
        count.includeFontPadding = true
        count.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val names = tv(if (wide) 15f else 13f, "sans-serif-light", 0.85f)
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
        val blp = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM)
        blp.setMargins(dp(12f), 0, dp(12f), dp(10f))
        w.addView(block, blp)
        return Views(w, count, what, names)
    }

    /** A plain white door (with its handle) or light bulb, drawn in thin lines. */
    @SuppressLint("ViewConstructor")
    private class Glyph(ctx: Context, val door: Boolean) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            if (s <= 0f) return
            p.strokeWidth = s * 0.09f
            p.style = Paint.Style.STROKE
            if (door) {
                r.set(s * 0.22f, s * 0.08f, s * 0.78f, s * 0.94f)
                c.drawRect(r, p)
                p.style = Paint.Style.FILL
                c.drawCircle(s * 0.64f, s * 0.54f, s * 0.06f, p)
            } else {
                c.drawCircle(s * 0.5f, s * 0.38f, s * 0.28f, p)
                c.drawLine(s * 0.38f, s * 0.78f, s * 0.62f, s * 0.78f, p)
                c.drawLine(s * 0.42f, s * 0.92f, s * 0.58f, s * 0.92f, p)
            }
        }
    }
}
