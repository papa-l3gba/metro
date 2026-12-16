package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.abs

/**
 * The colour of the little playing bars on a music app's tile (Ludwig: "music animation take the
 * accent color"): the nothing accent in the nothing styles, else the Start accent. If the tile
 * itself is (nearly) that colour, the bars stay white so they never vanish.
 */
object EqColor {

    @JvmStatic
    fun pick(v: View?): Int {
        val view = v ?: return Color.WHITE
        val accent = if (NothingLook.enabled) NothingLook.RED
        else (view.context as? MainActivity)?.accent ?: return Color.WHITE
        val bg = tileColor(view) ?: return accent
        return if (close(bg, accent)) Color.WHITE else accent
    }

    /** The first solid colour behind [v], a few parents up (the tile's own fill). */
    private fun tileColor(v: View): Int? {
        var p: View? = v.parent as? View
        var steps = 0
        while (p != null && steps < 5) {
            when (val d = p.background) {
                is ColorDrawable -> return d.color
                is GradientDrawable -> d.color?.defaultColor?.let { return it }
                else -> {}
            }
            p = p.parent as? View
            steps++
        }
        return null
    }

    private fun close(a: Int, b: Int): Boolean =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b)) < 90
}
