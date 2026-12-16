package com.ludwig.metrostart

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.max

/**
 * The arcade tile (Ludwig's Nothing glyph-toy picture): a little dot-matrix screen with a wobbling
 * egg and "TAP ME!". Tapping it opens the arcade page with the mini games. The egg is the same
 * one as in the egg game, so it shows how far it has hatched. Pinned from Settings > tiles.
 */
object ArcadeTile {

    const val KEY = "arcade"

    @JvmStatic
    fun build(act: MainActivity, t: FrameLayout, size: Char, tw: Int, th: Int) {
        val d = act.density
        val pad = (8f * d).toInt()
        val pitch = max(6f * d, tw / 46f)
        val cols = ((tw - 2 * pad) / pitch).toInt().coerceIn(8, 60)
        val rows = ((th - 2 * pad) / pitch).toInt().coerceIn(6, 60)

        val lcd = FrameLayout(act)
        lcd.background = GradientDrawable().apply {
            cornerRadius = 12f * d
            setColor(0x66000000)
        }
        val screen = DotScreen(act, cols, rows)
        lcd.addView(screen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        t.addView(lcd, FrameLayout.LayoutParams(tw - pad, th - pad).also {
            it.setMargins(pad / 2, pad / 2, pad / 2, pad / 2)
        })

        val h = Handler(Looper.getMainLooper())
        var phase = 0

        fun draw() {
            val taps = Arcade.eggTaps(act.sp)
            screen.clear()
            val wob = if (phase % 3 == 1) 1 else 0
            val hatched = taps >= Arcade.HATCH
            val ry = ((rows - 4) / 2f).coerceIn(3f, 8f)
            val rx = ry * 0.8f
            val sideBySide = cols >= 34 && rows < cols * 0.7f
            if (sideBySide) {
                val msgs = if (hatched) listOf("HELLO!", "HI!") else if ((phase / 6) % 2 == 0) listOf("TAP ME!", "TAP") else listOf("PLAY!", "PLAY")
                val avail = cols - (rx * 2).toInt() - 8
                msgs.firstOrNull { screen.textWidth(it) <= avail }?.let { screen.text(it, 2, 2) }
                if (screen.textWidth("ARCADE") <= avail) screen.text("ARCADE", 2, rows - 9, 0xFF9A9A9A.toInt())
                Arcade.drawEgg(screen, cols - rx.toInt() - 4, rows / 2, rx, ry, taps, wob)
            } else {
                var top = 1
                val msg = if (hatched) "HI!" else "PLAY"
                if (rows >= 16 && screen.textWidth(msg) <= cols - 2) {
                    screen.textCentered(msg, 2)
                    top = 11
                }
                val cy = top + (rows - top) / 2
                Arcade.drawEgg(screen, cols / 2, cy, rx, minOf(ry, (rows - top) / 2f - 1f).coerceAtLeast(3f), taps, wob)
            }
            screen.invalidate()
        }

        val tick = object : Runnable {
            override fun run() {
                phase++
                runCatching { draw() }.onFailure { CrashGuard.record("arcade tile", it) }
                // hidden Start: no ticking, the egg wakes up the moment you come back
                if (act.resumed) h.postDelayed(this, 650L) else Wake.park(h, this, 0L)
            }
        }
        screen.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                h.removeCallbacks(tick)
                h.post(tick)
            }

            override fun onViewDetachedFromWindow(v: View) {
                h.removeCallbacks(tick)
                Wake.cancel(tick)
            }
        })
        runCatching { draw() }.onFailure { CrashGuard.record("arcade tile", it) }
    }
}
