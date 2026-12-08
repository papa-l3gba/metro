package com.ludwig.metrostart

import android.app.WallpaperManager
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View

/**
 * One UI style background recession while an app opens or closes: the tile grid and the
 * background blur a little (Android 12+), and the phone's wallpaper zooms with them (Android 11+),
 * in step with Metro's own scale and dim so every layer finishes together.
 */
object HomeRecede {

    private var lastRadius = -1f

    /** [p] is 0 (home at rest) to 1 (app fully open). */
    fun apply(root: View?, p: Float, views: Array<View?>) {
        if (root == null) return
        val d = root.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= 31) {
            val r = Motion.HOME_BLUR_DP * d * p.coerceIn(0f, 1f)
            if (r != lastRadius) {
                lastRadius = r
                val fx = if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                for (v in views) v?.setRenderEffect(fx)
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val token = root.windowToken ?: return
            try {
                WallpaperManager.getInstance(root.context).setWallpaperZoomOut(token, p.coerceIn(0f, 1f))
            } catch (e: Exception) {
                // no wallpaper service: nothing to zoom
            }
        }
    }
}
