package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View

/**
 * Modern full colour weather icons (warm sun, soft white clouds, blue rain) for the weather
 * tile and the forecast page. Takes the same kinds as [Icon] (Icon.SUN, Icon.RAIN...) so
 * Weather.icon(code, day) picks them. Drawn in a 24 unit box, scaled to the view.
 */
class WxIcon(ctx: Context, kind: Int = Icon.PARTLY) : View(ctx) {

    var kind: Int = kind
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cloudShape = Path()
    private val tmp = Path()

    init {
        // cloud: a round puff on a soft flat base, made once
        val base = Path().apply { addRoundRect(3f, 11.5f, 21f, 19f, 3.75f, 3.75f, Path.Direction.CW) }
        val a = Path().apply { addCircle(8.5f, 12.5f, 4f, Path.Direction.CW) }
        val b = Path().apply { addCircle(13.5f, 10.2f, 5.4f, Path.Direction.CW) }
        val c = Path().apply { addCircle(17.6f, 13.6f, 3.6f, Path.Direction.CW) }
        cloudShape.set(base)
        cloudShape.op(a, Path.Op.UNION)
        cloudShape.op(b, Path.Op.UNION)
        cloudShape.op(c, Path.Op.UNION)
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        c.save()
        c.translate((width - s) / 2f, (height - s) / 2f)
        c.scale(s / 24f, s / 24f)
        when (kind) {
            Icon.SUN -> sun(c, 12f, 12f, 5f, true)
            Icon.MOON -> moon(c, 12f, 12f, 7f)
            Icon.PARTLY -> {
                sun(c, 8.5f, 8f, 3.9f, true)
                cloud(c, 1.8f, 3.2f, 0.82f, false)
            }
            Icon.CLOUD -> {
                cloud(c, 2.6f, -1.6f, 0.62f, false, back = true)
                cloud(c, 0f, 1f, 1f, false)
            }
            Icon.RAIN -> {
                cloud(c, 0f, -2.5f, 1f, false)
                drop(c, 8f, 19.2f)
                drop(c, 12.5f, 20.6f)
                drop(c, 17f, 19.2f)
            }
            Icon.SNOW -> {
                cloud(c, 0f, -2.5f, 1f, false)
                flake(c, 7.8f, 19.6f)
                flake(c, 12.2f, 21.4f)
                flake(c, 16.6f, 19.6f)
            }
            Icon.STORM -> {
                cloud(c, 0f, -2.5f, 1f, true)
                bolt(c)
            }
            Icon.FOG -> {
                cloud(c, 0f, -3.5f, 1f, false)
                line.shader = null
                line.color = 0xCCFFFFFF.toInt()
                line.strokeWidth = 1.7f
                c.drawLine(4.5f, 18.4f, 19.5f, 18.4f, line)
                line.color = 0x88FFFFFF.toInt()
                c.drawLine(6.5f, 21.4f, 17.5f, 21.4f, line)
            }
            else -> cloud(c, 0f, 0f, 1f, false)
        }
        c.restore()
    }

    private fun sun(c: Canvas, cx: Float, cy: Float, r: Float, glow: Boolean) {
        paint.alpha = 255
        if (glow) {
            paint.shader = RadialGradient(cx, cy, r * 2.1f, intArrayOf(0x66FFC83D, 0x00FFC83D), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 2.1f, paint)
        }
        paint.alpha = 255
        paint.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r,
            Color.rgb(255, 224, 102), Color.rgb(255, 152, 28), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, paint)
        paint.shader = null
    }

    private fun moon(c: Canvas, cx: Float, cy: Float, r: Float) {
        tmp.reset()
        tmp.addCircle(cx, cy, r, Path.Direction.CW)
        val cut = Path().apply { addCircle(cx + r * 0.62f, cy - r * 0.5f, r * 0.86f, Path.Direction.CW) }
        tmp.op(cut, Path.Op.DIFFERENCE)
        paint.alpha = 255
        paint.shader = RadialGradient(cx, cy, r * 1.9f, intArrayOf(0x44FFF1B8, 0x00FFF1B8), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.9f, paint)
        paint.alpha = 255
        paint.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r,
            Color.rgb(255, 246, 204), Color.rgb(240, 208, 112), Shader.TileMode.CLAMP)
        c.drawPath(tmp, paint)
        paint.shader = null
    }

    private fun cloud(c: Canvas, dx: Float, dy: Float, scale: Float, dark: Boolean, back: Boolean = false) {
        c.save()
        c.translate(dx, dy)
        c.scale(scale, scale, 12f, 12f)
        // subtle lift under the cloud (resets alpha right after so the cloud stays pure bright white!)
        c.save()
        c.translate(0f, 0.7f)
        paint.shader = null
        paint.color = 0x1A000000
        c.drawPath(cloudShape, paint)
        c.restore()
        val top: Int
        val bottom: Int
        when {
            dark -> { top = Color.rgb(232, 238, 246); bottom = Color.rgb(186, 198, 214) }
            back -> { top = 0xE6FFFFFF.toInt(); bottom = 0xCCE8EEF6.toInt() }
            else -> { top = Color.WHITE; bottom = Color.rgb(236, 242, 250) }
        }
        paint.alpha = 255
        paint.shader = LinearGradient(0f, 5f, 0f, 19f, top, bottom, Shader.TileMode.CLAMP)
        c.drawPath(cloudShape, paint)
        paint.shader = null
        c.restore()
    }

    private fun drop(c: Canvas, x: Float, y: Float) {
        tmp.reset()
        tmp.moveTo(x, y - 2.6f)
        tmp.quadTo(x + 1.6f, y - 0.2f, x + 1.25f, y + 0.6f)
        tmp.arcTo(x - 1.25f, y - 0.65f, x + 1.25f, y + 1.85f, 0f, 180f, false)
        tmp.quadTo(x - 1.6f, y - 0.2f, x, y - 2.6f)
        tmp.close()
        paint.alpha = 255
        paint.shader = LinearGradient(x, y - 2.6f, x, y + 1.9f,
            Color.rgb(150, 220, 255), Color.rgb(58, 160, 255), Shader.TileMode.CLAMP)
        c.drawPath(tmp, paint)
        paint.shader = null
    }

    private fun flake(c: Canvas, x: Float, y: Float) {
        line.shader = null
        line.color = Color.WHITE
        line.strokeWidth = 0.9f
        val r = 1.5f
        for (i in 0 until 3) {
            val a = Math.toRadians(i * 60.0)
            val ex = (Math.cos(a) * r).toFloat()
            val ey = (Math.sin(a) * r).toFloat()
            c.drawLine(x - ex, y - ey, x + ex, y + ey, line)
        }
    }

    private fun bolt(c: Canvas) {
        tmp.reset()
        tmp.moveTo(13.4f, 14.2f)
        tmp.lineTo(9.6f, 19.4f)
        tmp.lineTo(12.1f, 19.4f)
        tmp.lineTo(10.6f, 23.4f)
        tmp.lineTo(15.2f, 17.6f)
        tmp.lineTo(12.6f, 17.6f)
        tmp.close()
        paint.alpha = 255
        paint.shader = LinearGradient(12f, 14f, 12f, 23.4f,
            Color.rgb(255, 230, 110), Color.rgb(255, 170, 20), Shader.TileMode.CLAMP)
        c.drawPath(tmp, paint)
        paint.shader = null
    }
}
