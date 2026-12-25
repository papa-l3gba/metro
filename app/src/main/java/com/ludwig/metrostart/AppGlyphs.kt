package com.ludwig.metrostart

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/**
 * Hand-drawn white line glyphs for apps whose own icon doesn't turn into a clean one (soft edges,
 * leftovers of the icon's plate). Same line weight and size as the icon pack's glyphs.
 *
 * Only used where the glyph would be made from the app's own icon: an icon pack that covers the
 * app and an icon picked for the tile both win.
 */
object AppGlyphs {

    private const val ANTIGRAVITY = "com.google.android.apps.antigravity"

    /** The drawings live on a 24 x 24 grid that fills this share of the glyph. */
    private const val FILL = 0.74f
    private const val GRID = 24f
    private const val STROKE = 1.98f

    /** The drawn glyph for [pkg], or null when there is none (the caller then uses the app's icon). */
    @JvmStatic
    fun draw(pkg: String?, size: Int): Bitmap? {
        if (pkg != ANTIGRAVITY || size <= 0) return null
        return runCatching {
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val s = size * FILL / GRID
            c.translate(size / 2f, size / 2f)
            c.scale(s, s)
            c.translate(-GRID / 2f, -GRID / 2f)
            c.drawPath(antigravity(), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = STROKE
                strokeJoin = Paint.Join.ROUND
            })
            out
        }.getOrNull()
    }

    /** The Antigravity arch as an outline. */
    private fun antigravity() = Path().apply {
        moveTo(12f, 2.2f)
        cubicTo(17.4f, 2.2f, 17f, 13.2f, 21.9f, 18.1f)
        cubicTo(23.9f, 20.1f, 21.6f, 22.8f, 19.2f, 21.3f)
        cubicTo(15.6f, 19f, 15.6f, 14f, 12f, 14f)
        cubicTo(8.4f, 14f, 8.4f, 19f, 4.8f, 21.3f)
        cubicTo(2.4f, 22.8f, 0.1f, 20.1f, 2.1f, 18.1f)
        cubicTo(7f, 13.2f, 6.6f, 2.2f, 12f, 2.2f)
        close()
    }
}
