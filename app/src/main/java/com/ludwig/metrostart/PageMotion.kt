package com.ludwig.metrostart

import android.view.View
import android.view.ViewGroup

/**
 * Helpers for the side pages' motion. The sports page's rows glide in like the app list
 * (AppListMotion.followPage); the calendar's day squares turn in like Start tiles (in its MonthView).
 */
object PageMotion {

    /** Where [v] sits inside [page] (x, y), scrolling included; null if it isn't inside it. */
    internal fun posIn(v: View, page: View): Pair<Int, Int>? {
        var x = 0
        var y = 0
        var c: View = v
        while (c !== page) {
            x += c.left
            y += c.top
            val p = c.parent as? View ?: return null
            x -= p.scrollX
            y -= p.scrollY
            c = p
        }
        return x to y
    }

    /** The rows of a page: the children of [col], with [list]'s own children in its place. */
    fun cards(col: ViewGroup, list: ViewGroup): List<View> {
        val out = ArrayList<View>()
        for (i in 0 until col.childCount) {
            val c = col.getChildAt(i) ?: continue
            if (c === list) {
                for (j in 0 until list.childCount) list.getChildAt(j)?.let { out.add(it) }
            } else {
                out.add(c)
            }
        }
        return out
    }
}
