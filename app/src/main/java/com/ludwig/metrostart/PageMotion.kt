package com.ludwig.metrostart

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import java.util.WeakHashMap

/**
 * The calendar and sports pages open like Start (Ludwig, Dec 20: "on the main page you can see
 * the cards move, on calendar and sport it does nothing"): each card on the page swings in on a
 * hinge at the left edge of the screen, top first, one after the other, the same turnstile-in
 * the Start tiles do (WpMotion). Follows the Settings "tile turn animation" switch; when that is
 * off the page simply rises in like every other card (CardMotion).
 */
object PageMotion {

    private const val IN_MS = 320L
    private const val STAGGER_MS = 35L
    private const val MAX_DELAY_MS = 300L
    private const val FROM_DEG = 80f
    private const val FROM_SCALE = 0.86f

    /** Cards drawn this long after the page opened (late data, a re-render) turn in too. */
    const val ARRIVE_WINDOW_MS = 900L

    private val EASE = PathInterpolator(0.1f, 0.9f, 0.2f, 1f)

    /** Which opening each card already turned in for, so a re-render only turns the new ones. */
    private val done = WeakHashMap<View, Long>()

    /** A number for this opening of a page. */
    @JvmStatic
    fun newArrival(): Long = SystemClock.uptimeMillis()

    @JvmStatic
    fun arriving(arrival: Long): Boolean =
        arrival > 0L && SystemClock.uptimeMillis() - arrival < ARRIVE_WINDOW_MS

    /**
     * Turns [items] (cards inside [page]) in, top first. Cards already turned in for [arrival]
     * are left alone. Never throws: a card that can't animate just shows.
     */
    fun turnIn(page: View, items: List<View>, arrival: Long) {
        val fresh = items.filter { it.visibility == View.VISIBLE && done[it] != arrival }
        if (fresh.isEmpty()) return
        if (!WpMotion.enabled) {
            fresh.forEach { done[it] = arrival }
            CardMotion.rise(page as? ViewGroup)
            return
        }
        // hidden right away, so a card never flashes in place before it turns
        for (v in fresh) {
            done[v] = arrival
            v.animate().cancel()
            v.alpha = 0f
        }
        page.post {
            runCatching {
                val h = page.height
                var n = 0
                for (v in fresh) {
                    if (!v.isAttachedToWindow) continue
                    val pos = posIn(v, page)
                    val top = pos?.second ?: 0
                    if (pos == null || h <= 0 || top + v.height < 0 || top > h) {
                        WpMotion.rest(v) // off screen: just show it
                        continue
                    }
                    v.cameraDistance = 12000f * v.resources.displayMetrics.density
                    v.pivotX = -pos.first.toFloat() // hinge on the screen's left edge, like Start
                    v.pivotY = v.height / 2f
                    v.rotationY = FROM_DEG
                    v.scaleX = FROM_SCALE
                    v.scaleY = FROM_SCALE
                    v.alpha = 0f
                    v.animate().rotationY(0f).alpha(1f).scaleX(1f).scaleY(1f)
                        .setStartDelay((n * STAGGER_MS).coerceAtMost(MAX_DELAY_MS))
                        .setDuration(IN_MS)
                        .setInterpolator(EASE)
                        .withLayer()
                        .withEndAction { WpMotion.rest(v) }
                        .start()
                    n++
                }
            }.onFailure { fresh.forEach { v -> WpMotion.rest(v) } }
        }
    }

    /** Where [v] sits inside [page] (x, y), scrolling included; null if it isn't inside it. */
    private fun posIn(v: View, page: View): Pair<Int, Int>? {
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

    /** The cards of a page: the children of [col], with [list]'s own children in its place. */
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
