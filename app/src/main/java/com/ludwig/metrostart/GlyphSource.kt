package com.ludwig.metrostart

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.DisplayMetrics
import kotlin.math.max

/**
 * The white glyph of an app the icon pack doesn't cover. It is made from the icon inside the app
 * itself: the one the phone hands out can be redrawn (Samsung adds a rim and a soft shadow), and
 * that left a contour around the glyph. [GlyphMaker] then keeps only the logo.
 */
object GlyphSource {

    /** Share of the glyph that is filled, the same as the icon pack's glyphs. */
    private const val FILL = 0.74f

    /** The glyph, or null when the app has no readable logo (the caller then draws a letter). */
    @JvmStatic
    fun white(ctx: Context, pkg: String, cn: ComponentName?, phoneIcon: Drawable?, size: Int): Bitmap? = try {
        val n = if (size <= 200) 288 else 384
        val px = appIcon(ctx, pkg, cn)?.let { glyph(it, n) } ?: phoneIcon?.let { glyph(it, n) }
        px?.let { fit(it, n, size) }
    } catch (e: Throwable) {
        // never lose a tile over its icon
        try {
            phoneIcon?.let { Glyphs.white(it, size) }
        } catch (e2: Throwable) {
            null
        }
    }

    private fun appIcon(ctx: Context, pkg: String, cn: ComponentName?): Drawable? = try {
        val pm = ctx.packageManager
        val ai = pm.getApplicationInfo(pkg, 0)
        val own = cn?.let { c -> runCatching { pm.getActivityInfo(c, 0).icon }.getOrDefault(0) } ?: 0
        val res = if (own != 0) own else ai.icon
        if (res == 0) null
        else pm.getResourcesForApplication(ai).getDrawableForDensity(res, DisplayMetrics.DENSITY_XXXHIGH, null)
    } catch (e: Throwable) {
        null
    }

    private fun glyph(d: Drawable, n: Int): IntArray? {
        if (d !is AdaptiveIconDrawable) return GlyphMaker.make(pixels(d, n, false), null, n)
        if (Build.VERSION.SDK_INT >= 33) {
            d.monochrome?.let { GlyphMaker.shape(pixels(it, n, true), n) }?.let { return it }
        }
        val front = d.foreground?.let { pixels(it, n, true) } ?: IntArray(n * n)
        val back = d.background?.let { pixels(it, n, true) } ?: IntArray(n * n)
        // a see-through background shows as white
        for (i in back.indices) if ((back[i] ushr 24) < 255) back[i] = onWhite(back[i])
        return GlyphMaker.make(front, back, n)
    }

    /** Draws an icon, or one layer of an adaptive icon cropped to its visible 72 of 108 parts. */
    private fun pixels(d: Drawable, n: Int, layer: Boolean): IntArray {
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (layer) {
            c.translate(-n / 4f, -n / 4f)
            d.setBounds(0, 0, n * 3 / 2, n * 3 / 2)
        } else {
            d.setBounds(0, 0, n, n)
        }
        d.draw(c)
        val px = IntArray(n * n)
        b.getPixels(px, 0, n, 0, 0, n, n)
        b.recycle()
        return px
    }

    private fun onWhite(p: Int): Int {
        val a = p ushr 24
        fun mix(s: Int) = (((p shr s) and 255) * a + 255 * (255 - a)) / 255
        return (255 shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** Crops to the logo and centres it at one size for every app. */
    private fun fit(px: IntArray, n: Int, size: Int): Bitmap? {
        var l = n
        var t = n
        var r = 0
        var b = 0
        for (i in px.indices) {
            if ((px[i] ushr 24) < 40) continue
            val x = i % n
            val y = i / n
            if (x < l) l = x
            if (x >= r) r = x + 1
            if (y < t) t = y
            if (y >= b) b = y + 1
        }
        if (r <= l || b <= t) return null
        val src = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val s = size * FILL / max(r - l, b - t)
        val w = (r - l) * s / 2f
        val h = (b - t) * s / 2f
        val m = size / 2f
        Canvas(out).drawBitmap(
            src, Rect(l, t, r, b), RectF(m - w, m - h, m + w, m + h),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
        )
        return out
    }
}
