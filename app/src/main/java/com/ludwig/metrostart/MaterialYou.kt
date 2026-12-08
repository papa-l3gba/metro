package com.ludwig.metrostart

import android.app.WallpaperManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build

/**
 * Material You: an accent colour taken from the phone's wallpaper, offered next to the classic
 * Metro colours. On Android 12+ it is the system's own dynamic accent; before that, the
 * wallpaper's main colour.
 */
object MaterialYou {

    const val PREF = "accentYou"

    fun enabled(sp: SharedPreferences): Boolean = sp.getBoolean(PREF, false)

    /** The wallpaper accent, or null when the phone can't tell. */
    fun color(ctx: Context): Int? {
        if (Build.VERSION.SDK_INT >= 31) {
            return try {
                ctx.getColor(android.R.color.system_accent1_600)
            } catch (e: Exception) {
                null
            }
        }
        if (Build.VERSION.SDK_INT >= 27) {
            return try {
                val wc = WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                wc?.primaryColor?.toArgb()?.let { readable(it) }
            } catch (e: Exception) {
                null
            }
        }
        return null
    }

    /**
     * When Material You is on, stores the current wallpaper accent as the accent colour.
     * Returns true when the accent changed (the caller repaints).
     */
    fun sync(ctx: Context, sp: SharedPreferences, fallback: Int): Boolean {
        if (!enabled(sp)) return false
        val c = color(ctx) ?: return false
        if (sp.getInt("accent", fallback) == c) return false
        sp.edit().putInt("accent", c).apply()
        return true
    }

    private fun readable(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[2] = hsv[2].coerceIn(0.35f, 0.8f)
        if (hsv[1] < 0.25f) hsv[1] = 0.25f
        return Color.HSVToColor(hsv)
    }
}
