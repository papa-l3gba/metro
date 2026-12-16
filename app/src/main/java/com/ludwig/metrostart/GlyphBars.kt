package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.random.Random

/**
 * Nothing Glyph style "playing" bars for the music card (nothing styles only): a few columns of
 * round dots that light up from the bottom in the accent, stepping like Nothing's glyph lights.
 * When the music stops every column rests on one lit dot and the view stops drawing.
 * Battery-light: it steps about 11 times a second (not every frame) and only while it is shown
 * in a visible window.
 */
class GlyphBars(c: Context, private val cols: Int = 5, private val rows: Int = 4) : View(c) {

    private val level = IntArray(cols) { 1 }
    private val rnd = Random(SystemClock.uptimeMillis())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var playing = false
    private var ticking = false

    private val tick = object : Runnable {
        override fun run() {
            ticking = false
            if (!canRun()) {
                rest()
                return
            }
            for (i in 0 until cols) {
                // the middle columns a little livelier, like real music
                val mid = i in 1 until cols - 1
                val top = if (mid) rows else (rows - 1).coerceAtLeast(1)
                val next = 1 + rnd.nextInt(top)
                // move at most two dots at a time so it steps instead of jumping
                level[i] = (level[i] + (next - level[i]).coerceIn(-2, 2)).coerceIn(1, rows)
            }
            invalidate()
            schedule()
        }
    }

    fun setPlaying(p: Boolean) {
        if (p == playing) return
        playing = p
        if (p) schedule() else rest()
    }

    private fun canRun(): Boolean =
        playing && isAttachedToWindow && windowVisibility == VISIBLE && isShown && NothingLook.enabled

    private fun schedule() {
        if (ticking || !canRun()) return
        ticking = true
        postDelayed(tick, 90L)
    }

    private fun rest() {
        removeCallbacks(tick)
        ticking = false
        level.fill(1)
        invalidate()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) schedule() else {
            removeCallbacks(tick)
            ticking = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        schedule()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        ticking = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pitch = minOf(w / cols, h / rows)
        val r = pitch * 0.36f
        val x0 = (w - pitch * cols) / 2f + pitch / 2f
        val y0 = h - (h - pitch * rows) / 2f - pitch / 2f
        val lit = EqColor.pick(this)
        val off = (NothingLook.ink() and 0x00FFFFFF) or 0x33000000
        for (i in 0 until cols) {
            for (j in 0 until rows) {
                paint.color = if (j < level[i]) lit else off
                c.drawCircle(x0 + i * pitch, y0 - j * pitch, r, paint)
            }
        }
    }
}
