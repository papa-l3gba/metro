package com.ludwig.metrostart

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable

/**
 * The music card's picture when the playing app gives no cover (a video in a shopping app,
 * a Short): the app's own icon on its colour, instead of an old cover from another player.
 * Any failure returns null, so the card just shows no cover.
 */
object PlayerCover {

    private const val SIZE = 300

    private var cachedPkg: String? = null
    private var cachedColor = 0
    private var cached: Bitmap? = null

    @JvmStatic
    fun make(act: MainActivity, pkg: String?): Bitmap? {
        val p = pkg ?: return null
        return runCatching {
            val entry = act.apps.firstOrNull { it.pkg == p }
            val color = act.autoColor(entry)
            val hit = cached
            if (hit != null && cachedPkg == p && cachedColor == color) return@runCatching hit
            val icon: Drawable = (if (entry != null) AppCatalog.ensureIcon(act, entry) else null)
                ?: act.packageManager.getApplicationIcon(p)
            val glyph = Glyphs.original(icon, SIZE * 45 / 100)
            val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(color or -0x1000000)
            if (glyph != null) {
                c.drawBitmap(glyph, (SIZE - glyph.width) / 2f, (SIZE - glyph.height) / 2f, null)
            }
            cachedPkg = p
            cachedColor = color
            cached = out
            out
        }.getOrNull()
    }

    /** True for a picture made here (never kept as the "last song" cover or used for the album colour). */
    @JvmStatic
    fun isMine(b: Bitmap?): Boolean = b != null && b === cached
}
