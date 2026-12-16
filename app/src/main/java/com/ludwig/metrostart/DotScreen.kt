package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.min

/**
 * A little dot-matrix screen (Nothing's glyph toys): a grid of round dots that are either off
 * (faint) or lit in a colour. Games and the arcade tile draw on it with [set], [text] and the
 * shape helpers; [invalidate] shows the result. Text uses a built-in 5x7 pixel font.
 */
class DotScreen(ctx: Context, val cols: Int, val rows: Int) : View(ctx) {

    private val px = IntArray(cols.coerceAtLeast(1) * rows.coerceAtLeast(1))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Colour of the unlit dots. */
    var dim: Int = 0x26FFFFFF

    fun clear() {
        px.fill(0)
    }

    fun set(x: Int, y: Int, c: Int = ON) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return
        px[y * cols + x] = c
    }

    fun get(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return 0
        return px[y * cols + x]
    }

    fun rect(x: Int, y: Int, w: Int, h: Int, c: Int = ON) {
        for (yy in y until y + h) for (xx in x until x + w) set(xx, yy, c)
    }

    /** Width in dots of [s] drawn with [text]. */
    fun textWidth(s: String): Int = if (s.isEmpty()) 0 else s.length * 6 - 1

    /** Draws [s] (letters, digits and a few signs, upper case) with its top left at [x], [y]. */
    fun text(s: String, x: Int, y: Int, c: Int = ON) {
        var cx = x
        for (ch in s.uppercase()) {
            val i = ch.code - 0x20
            if (i in 0 until GLYPHS) {
                for (col in 0 until 5) {
                    val bits = FONT[i * 5 + col]
                    for (row in 0 until 7) if ((bits shr row) and 1 == 1) set(cx + col, y + row, c)
                }
            }
            cx += 6
        }
    }

    fun textCentered(s: String, y: Int, c: Int = ON) {
        text(s, (cols - textWidth(s)) / 2, y, c)
    }

    override fun onDraw(canvas: Canvas) {
        val p = min(width.toFloat() / cols, height.toFloat() / rows)
        if (p <= 0f) return
        val ox = (width - p * cols) / 2f
        val oy = (height - p * rows) / 2f
        val r = p * 0.36f
        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val v = px[y * cols + x]
                paint.color = if (v == 0) dim else v
                canvas.drawCircle(ox + (x + 0.5f) * p, oy + (y + 0.5f) * p, r, paint)
            }
        }
    }

    /** Touch position in dot units (fractions), or null when the view has no size yet. */
    fun toGrid(vx: Float, vy: Float): Pair<Float, Float>? {
        val p = min(width.toFloat() / cols, height.toFloat() / rows)
        if (p <= 0f) return null
        val ox = (width - p * cols) / 2f
        val oy = (height - p * rows) / 2f
        return Pair((vx - ox) / p, (vy - oy) / p)
    }

    /** Size of one dot in pixels. */
    fun pitch(): Float = min(width.toFloat() / cols, height.toFloat() / rows)

    companion object {
        const val ON: Int = Color.WHITE
        /** The nothing accent (red unless another colour was picked). */
        val RED: Int get() = NothingLook.RED

        private const val GLYPHS = 59 // ' ' (0x20) .. 'Z' (0x5A)

        // classic 5x7 font, five columns per character, bit 0 = top row
        private val FONT = intArrayOf(
            0x00, 0x00, 0x00, 0x00, 0x00, // space
            0x00, 0x00, 0x5F, 0x00, 0x00, // !
            0x00, 0x07, 0x00, 0x07, 0x00, // "
            0x14, 0x7F, 0x14, 0x7F, 0x14, // #
            0x24, 0x2A, 0x7F, 0x2A, 0x12, // $
            0x23, 0x13, 0x08, 0x64, 0x62, // %
            0x36, 0x49, 0x55, 0x22, 0x50, // &
            0x00, 0x05, 0x03, 0x00, 0x00, // '
            0x00, 0x1C, 0x22, 0x41, 0x00, // (
            0x00, 0x41, 0x22, 0x1C, 0x00, // )
            0x14, 0x08, 0x3E, 0x08, 0x14, // *
            0x08, 0x08, 0x3E, 0x08, 0x08, // +
            0x00, 0x50, 0x30, 0x00, 0x00, // ,
            0x08, 0x08, 0x08, 0x08, 0x08, // -
            0x00, 0x60, 0x60, 0x00, 0x00, // .
            0x20, 0x10, 0x08, 0x04, 0x02, // /
            0x3E, 0x51, 0x49, 0x45, 0x3E, // 0
            0x00, 0x42, 0x7F, 0x40, 0x00, // 1
            0x42, 0x61, 0x51, 0x49, 0x46, // 2
            0x21, 0x41, 0x45, 0x4B, 0x31, // 3
            0x18, 0x14, 0x12, 0x7F, 0x10, // 4
            0x27, 0x45, 0x45, 0x45, 0x39, // 5
            0x3C, 0x4A, 0x49, 0x49, 0x30, // 6
            0x01, 0x71, 0x09, 0x05, 0x03, // 7
            0x36, 0x49, 0x49, 0x49, 0x36, // 8
            0x06, 0x49, 0x49, 0x29, 0x1E, // 9
            0x00, 0x36, 0x36, 0x00, 0x00, // :
            0x00, 0x56, 0x36, 0x00, 0x00, // ;
            0x08, 0x14, 0x22, 0x41, 0x00, // <
            0x14, 0x14, 0x14, 0x14, 0x14, // =
            0x00, 0x41, 0x22, 0x14, 0x08, // >
            0x02, 0x01, 0x51, 0x09, 0x06, // ?
            0x32, 0x49, 0x79, 0x41, 0x3E, // @
            0x7E, 0x11, 0x11, 0x11, 0x7E, // A
            0x7F, 0x49, 0x49, 0x49, 0x36, // B
            0x3E, 0x41, 0x41, 0x41, 0x22, // C
            0x7F, 0x41, 0x41, 0x22, 0x1C, // D
            0x7F, 0x49, 0x49, 0x49, 0x41, // E
            0x7F, 0x09, 0x09, 0x09, 0x01, // F
            0x3E, 0x41, 0x49, 0x49, 0x7A, // G
            0x7F, 0x08, 0x08, 0x08, 0x7F, // H
            0x00, 0x41, 0x7F, 0x41, 0x00, // I
            0x20, 0x40, 0x41, 0x3F, 0x01, // J
            0x7F, 0x08, 0x14, 0x22, 0x41, // K
            0x7F, 0x40, 0x40, 0x40, 0x40, // L
            0x7F, 0x02, 0x0C, 0x02, 0x7F, // M
            0x7F, 0x04, 0x08, 0x10, 0x7F, // N
            0x3E, 0x41, 0x41, 0x41, 0x3E, // O
            0x7F, 0x09, 0x09, 0x09, 0x06, // P
            0x3E, 0x41, 0x51, 0x21, 0x5E, // Q
            0x7F, 0x09, 0x19, 0x29, 0x46, // R
            0x46, 0x49, 0x49, 0x49, 0x31, // S
            0x01, 0x01, 0x7F, 0x01, 0x01, // T
            0x3F, 0x40, 0x40, 0x40, 0x3F, // U
            0x1F, 0x20, 0x40, 0x20, 0x1F, // V
            0x3F, 0x40, 0x38, 0x40, 0x3F, // W
            0x63, 0x14, 0x08, 0x14, 0x63, // X
            0x07, 0x08, 0x70, 0x08, 0x07, // Y
            0x61, 0x51, 0x49, 0x45, 0x43, // Z
        )
    }
}
