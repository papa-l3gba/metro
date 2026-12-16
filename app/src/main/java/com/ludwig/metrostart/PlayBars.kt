package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.random.Random

/**
 * The little "playing" bars on a music app's tile, redone to feel like real sound: four rounded
 * bars that each chase their own random level and glide there (fast up, slower down, like a
 * VU meter). When the music stops they settle smoothly into four soft dots instead of freezing.
 * The app icon breathes a little with the bars.
 */
class PlayBars(c: Context) : View(c) {

    /** The app icon on the tile: swells very gently with the sound. */
    var pulse: View? = null

    private val n = 4
    private val level = FloatArray(n) { REST }
    private val target = FloatArray(n) { REST }
    private val nextPick = LongArray(n)
    private val rnd = Random(SystemClock.uptimeMillis())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var playing = false
    private var lastFrame = 0L
    private var running = false

    fun setPlaying(p: Boolean) {
        if (p == playing && (running || !p)) return
        playing = p
        if (!p) for (i in 0 until n) target[i] = REST
        kick()
    }

    private fun kick() {
        if (running) return
        running = true
        lastFrame = SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        running = false
        pulse?.scaleX = 1f
        pulse?.scaleY = 1f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (playing) kick()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrame).coerceIn(0L, 64L)) / 1000f
        lastFrame = now
        var moving = false
        var sum = 0f
        for (i in 0 until n) {
            if (playing && now >= nextPick[i]) {
                // a new level every 90-260 ms: the middle bars a bit livelier, like real music
                val lively = if (i == 1 || i == 2) 1f else 0.8f
                target[i] = 0.22f + rnd.nextFloat() * 0.78f * lively
                nextPick[i] = now + 90L + rnd.nextLong(170L)
            }
            val up = target[i] > level[i]
            val speed = if (up) 18f else 9f // rise fast, fall slower
            level[i] += (target[i] - level[i]) * (1f - kotlin.math.exp(-speed * dt))
            if (kotlin.math.abs(target[i] - level[i]) > 0.003f) moving = true
            sum += level[i]
        }

        val w = width.toFloat()
        val h = height.toFloat()
        val step = w / n
        val bw = step * 0.62f
        val r = bw / 2f
        // the accent (the picked nothing accent in the nothing styles), white if the tile is that colour
        paint.color = EqColor.pick(this)
        if (NothingLook.enabled) {
            drawDots(c, w, h, step)
        } else for (i in 0 until n) {
            val bh = (h * level[i]).coerceAtLeast(bw)
            val x = i * step + (step - bw) / 2f
            paint.alpha = (150 + 105 * ((level[i] - REST) / (1f - REST)).coerceIn(0f, 1f)).toInt()
            c.drawRoundRect(x, h - bh, x + bw, h, r, r, paint)
        }

        pulse?.let {
            val k = 1f + if (playing) 0.035f * ((sum / n) - 0.2f).coerceAtLeast(0f) else 0f
            it.scaleX = k
            it.scaleY = k
        }

        if (playing || moving) postInvalidateOnAnimation() else running = false
    }

    /** Nothing styles: each bar is a column of glyph dots that light up from the bottom. */
    private fun drawDots(c: Canvas, w: Float, h: Float, step: Float) {
        val rows = 4
        val pitch = minOf(step, h / rows)
        val r = pitch * 0.36f
        val lit = paint.color
        val y0 = h - pitch / 2f
        for (i in 0 until n) {
            val on = (kotlin.math.ceil(level[i] * rows).toInt()).coerceIn(1, rows)
            val x = i * step + step / 2f
            for (j in 0 until rows) {
                paint.color = lit
                paint.alpha = if (j < on) 255 else 60
                c.drawCircle(x, y0 - j * pitch, r, paint)
            }
        }
        paint.alpha = 255
    }

    companion object {
        private const val REST = 0.0f
    }
}
