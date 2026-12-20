package com.ludwig.metrostart

import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.ScrollView

/**
 * The app list slides in like Windows Phone (Ludwig, Dec 11): while you swipe over to it, the
 * rows you can see trail a little behind each other, top row first, so the list glides in as a
 * smooth cascade and settles exactly in place when the page arrives.
 * Dec 17 ("Do all"): the rows also slide up into place, lower rows from a little further, and
 * the letter squares fade in one after another, top first. Everything is tied to the page's own
 * motion (no timers), so it costs nothing at rest and always lands exactly in place.
 */
object AppListMotion {

    const val LETTER_ROW_TAG = "metro_letter_row"

    /** Extra trail of the first visible row and per row after it, as a share of the screen width. */
    private const val FIRST = 0.03f
    private const val STEP = 0.022f
    private const val MAX = 0.3f

    /** How far below its spot the first visible row starts, in dp; lower rows a bit more. */
    private const val RISE_DP = 70f
    private const val RISE_STEP = 0.12f
    private const val RISE_MAX = 2.5f

    /** Letters start to show at this part of the way in, each one a little later than the last. */
    private const val LETTER_FROM = 0.45f
    private const val LETTER_STEP = 0.05f
    private const val LETTER_LAST = 0.8f

    private const val CASCADE_ROWS = 10

    /** Search results (Dec 17): the first rows slide up and fade in one after another. */
    @JvmStatic
    fun cascade(list: ViewGroup?) {
        val l = list ?: return
        val d = l.resources.displayMetrics.density
        val n = minOf(l.childCount, CASCADE_ROWS)
        for (k in 0 until n) {
            val row = l.getChildAt(k) ?: continue
            row.animate().cancel()
            row.alpha = 0f
            row.translationY = 24f * d
            row.animate().alpha(1f).translationY(0f).setStartDelay(k * 30L).setDuration(220L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
    }

    /** Fast path for virtualized [ListView]: inspects only the ~12 visible children on screen. */
    @JvmStatic
    fun followList(list: ListView?, fr: Float, w: Int) {
        val l = list ?: return
        val f = fr.coerceIn(0f, 1f)
        val left = 1f - f
        val rise = RISE_DP * l.resources.displayMetrics.density
        var i = 0
        for (k in 0 until l.childCount) {
            val row = l.getChildAt(k) ?: continue
            val seen = left > 0f && row.bottom > 0 && row.top < l.height
            val letter = row.tag == LETTER_ROW_TAG
            var tx = 0f
            var ty = 0f
            var a = 1f
            if (seen) {
                val share = (FIRST + STEP * i).coerceAtMost(MAX)
                tx = left * w * share
                ty = left * rise * (1f + RISE_STEP * i).coerceAtMost(RISE_MAX)
                if (letter) {
                    val from = (LETTER_FROM + LETTER_STEP * i).coerceAtMost(LETTER_LAST)
                    a = ((f - from) / (1f - from)).coerceIn(0f, 1f)
                }
                i++
            }
            if (row.translationX != tx) row.translationX = tx
            if (row.translationY != ty) row.translationY = ty
            if (row.alpha != a) row.alpha = a
        }
    }

    /**
     * The sports page glides in the same way (Ludwig, Dec 20: "make it like app drawer"): [items]
     * are the page's rows, [fr] is 0 away and 1 when the page is fully shown.
     */
    fun followPage(page: View, items: List<View>, fr: Float, w: Int) {
        val f = fr.coerceIn(0f, 1f)
        val left = 1f - f
        val h = page.height
        val rise = RISE_DP * page.resources.displayMetrics.density
        var i = 0
        for (row in items) {
            var tx = 0f
            var ty = 0f
            if (left > 0f && row.visibility == View.VISIBLE) {
                val y = PageMotion.posIn(row, page)?.second
                if (y != null && y + row.height > 0 && y < h) {
                    tx = left * w * (FIRST + STEP * i).coerceAtMost(MAX)
                    ty = left * rise * (1f + RISE_STEP * i).coerceAtMost(RISE_MAX)
                    i++
                }
            }
            if (row.translationX != tx) row.translationX = tx
            if (row.translationY != ty) row.translationY = ty
        }
    }

    @JvmStatic
    fun follow(list: ViewGroup?, scroll: ScrollView?, fr: Float, w: Int) = follow(list, scroll, fr, w, null)

    /** [fr] is 0 on Start and 1 when the app list is fully shown; [w] is the page width. */
    @JvmStatic
    fun follow(list: ViewGroup?, scroll: ScrollView?, fr: Float, w: Int, letters: Collection<View>?) {
        val l = list ?: return
        val f = fr.coerceIn(0f, 1f)
        val left = 1f - f
        val top = scroll?.scrollY ?: 0
        val bottom = top + (scroll?.height ?: 0)
        val rise = RISE_DP * l.resources.displayMetrics.density
        var i = 0
        for (k in 0 until l.childCount) {
            val row = l.getChildAt(k) ?: continue
            val seen = left > 0f && row.bottom > top && row.top < bottom
            val letter = (letters != null && letters.contains(row)) || row.tag == LETTER_ROW_TAG
            var tx = 0f
            var ty = 0f
            var a = 1f
            if (seen) {
                val share = (FIRST + STEP * i).coerceAtMost(MAX)
                tx = left * w * share
                ty = left * rise * (1f + RISE_STEP * i).coerceAtMost(RISE_MAX)
                if (letter) {
                    val from = (LETTER_FROM + LETTER_STEP * i).coerceAtMost(LETTER_LAST)
                    a = ((f - from) / (1f - from)).coerceIn(0f, 1f)
                }
                i++
            }
            if (row.translationX != tx) row.translationX = tx
            if (row.translationY != ty) row.translationY = ty
            if (letter && row.alpha != a) row.alpha = a
        }
    }
}
