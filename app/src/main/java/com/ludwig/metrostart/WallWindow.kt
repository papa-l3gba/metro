package com.ludwig.metrostart

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View

/**
 * "Wallpaper in tiles" (Windows Phone 8.1 style, Ludwig): the page is black and each tile is a
 * window onto one big picture that stays put, so the gaps between tiles stay black.
 */
class WallWindowDrawable(
    private val host: View,
    private val root: View,
    private val source: () -> Bitmap?,
) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val scrim = Paint().apply { color = 0x2E000000 } // keeps white text readable
    private val src = Rect()
    private val hostLoc = IntArray(2)
    private val rootLoc = IntArray(2)

    override fun draw(c: Canvas) {
        val bd = bounds
        if (bd.isEmpty) return
        val pic = source()
        val rw = root.width
        val rh = root.height
        if (pic == null || rw <= 0 || rh <= 0) {
            c.drawColor(0xFF101418.toInt())
            return
        }
        root.getLocationOnScreen(rootLoc)
        host.getLocationOnScreen(hostLoc)
        val x = hostLoc[0] - rootLoc[0]
        val y = hostLoc[1] - rootLoc[1]
        val w = bd.width() * host.scaleX
        val h = bd.height() * host.scaleY
        // the picture is cropped to the screen: map the tile's spot on screen onto it
        val kx = pic.width / rw.toFloat()
        val ky = pic.height / rh.toFloat()
        src.set((x * kx).toInt(), (y * ky).toInt(), ((x + w) * kx).toInt(), ((y + h) * ky).toInt())
        c.drawBitmap(pic, src, bd, paint)
        c.drawRect(bd, scrim)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

object WallWindow {
    /** A screen-sized picture of a gradient background, for when no photo is chosen. */
    @JvmStatic
    fun gradientBitmap(grad: Drawable?, w: Int, h: Int): Bitmap? {
        if (grad == null || w <= 0 || h <= 0) return null
        return runCatching {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            grad.setBounds(0, 0, w, h)
            grad.draw(Canvas(b))
            b
        }.getOrNull()
    }
}
