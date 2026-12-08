package com.ludwig.metrostart

import android.graphics.Bitmap
import android.graphics.Canvas

/** The picture the open card grows from when the tile itself shouldn't be stretched: just the app's icon, centred. */
object LaunchGlyph {
    fun card(glyph: Bitmap, w: Int, h: Int): Bitmap? = runCatching {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(glyph, (w - glyph.width) / 2f, (h - glyph.height) / 2f, null)
        b
    }.getOrNull()
}
