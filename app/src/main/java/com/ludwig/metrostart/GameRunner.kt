package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Runs one [Game] on one [DotScreen]: the tick loop, the touch controls (tap, swipe, drag) and
 * the game-over handling. Used by the arcade page and by the arcade tile on Start, so a game
 * plays the same in both. When [act] is given, the loop sleeps while Start is hidden.
 */
class GameRunner(
    private val act: MainActivity?,
    val game: Game,
    val screen: DotScreen,
    private val prefs: SharedPreferences?,
    private val onUpdate: (Game) -> Unit,
) {
    private val h = Handler(Looper.getMainLooper())
    private var running = false
    private var wasOver = false

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            runCatching {
                game.tick()
                redraw()
            }.onFailure { CrashGuard.record("arcade", it) }
            schedule()
        }
    }

    private fun schedule() {
        if (!running) return
        val a = act
        if (a != null && !a.resumed) Wake.park(h, loop, game.tickMs) else h.postDelayed(loop, game.tickMs)
    }

    /** Starts a fresh round. */
    fun start() {
        stop()
        runCatching { game.reset() }.onFailure {
            CrashGuard.record("arcade ${game.name}", it)
            return
        }
        running = true
        wasOver = false
        screen.alpha = 1f
        redraw()
        schedule()
    }

    fun stop() {
        running = false
        h.removeCallbacks(loop)
        Wake.cancel(loop)
    }

    private fun restart() {
        runCatching { game.reset() }.onFailure { CrashGuard.record("arcade ${game.name}", it) }
        wasOver = false
        screen.alpha = 1f
        redraw()
    }

    fun redraw() {
        game.draw(screen)
        screen.invalidate()
        if (game.over && !wasOver) {
            wasOver = true
            Arcade.saveBest(prefs, game.name, game.score)
            screen.alpha = 0.45f
        }
        onUpdate(game)
    }

    /**
     * Touch controls on the screen. [canTouch] false (the tile is being edited, say) lets the
     * touch fall through to the tile. While a finger is down the parent never scrolls.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun wire(canTouch: () -> Boolean) {
        var ox = 0f
        var oy = 0f
        var moved = false
        screen.setOnTouchListener { _, ev ->
            if (!canTouch()) return@setOnTouchListener false
            val pt = screen.toGrid(ev.x, ev.y) ?: return@setOnTouchListener false
            val pitch = screen.pitch().coerceAtLeast(1f)
            runCatching {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        screen.parent?.requestDisallowInterceptTouchEvent(true)
                        ox = ev.x
                        oy = ev.y
                        moved = false
                        if (!game.over) {
                            game.drag(pt.first)
                            if (game.instantTap) game.tap(pt.first, pt.second)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!game.over) {
                            game.drag(pt.first)
                            val dx = ev.x - ox
                            val dy = ev.y - oy
                            if (abs(dx) >= pitch * 2f || abs(dy) >= pitch * 2f) {
                                game.swipe((dx / pitch).roundToInt(), (dy / pitch).roundToInt())
                                ox = ev.x
                                oy = ev.y
                                moved = true
                            }
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (game.over) {
                            restart()
                        } else {
                            if (!moved && !game.instantTap && abs(ev.x - ox) < pitch * 2f && abs(ev.y - oy) < pitch * 2f) {
                                game.tap(pt.first, pt.second)
                            }
                            redraw()
                        }
                    }
                }
                Unit
            }.onFailure { CrashGuard.record("arcade touch", it) }
            true
        }
    }
}
