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
 * plays the same in both. When [act] is given, the game PAUSES when Start is hidden or the
 * screen goes off, and [onScreen] (if given) pauses it when its tile leaves the view; a tap on
 * the screen plays on. The best score per game is kept (on game over, and on a pause or stop).
 */
class GameRunner(
    private val act: MainActivity?,
    val game: Game,
    val screen: DotScreen,
    private val prefs: SharedPreferences?,
    private val onUpdate: (Game) -> Unit,
    private val onScreen: (() -> Boolean)? = null,
) {
    private val h = Handler(Looper.getMainLooper())
    private var running = false
    private var wasOver = false

    /** The game is frozen until the next tap (Start was left, or the tile scrolled away). */
    var paused = false
        private set

    /** The round that just ended beat the saved best score. */
    var newBest = false
        private set

    private val loop = object : Runnable {
        override fun run() {
            if (!running || paused) return
            if (!stillShown()) {
                pause()
                return
            }
            runCatching {
                game.tick()
                redraw()
            }.onFailure { CrashGuard.record("arcade", it) }
            schedule()
        }
    }

    private fun schedule() {
        if (!running || paused) return
        if (!stillShown()) pause() else h.postDelayed(loop, game.tickMs)
    }

    /** Start is on screen (and the screen is on), and the tile is in view. */
    private fun stillShown(): Boolean {
        val a = act
        if (a != null && (!a.resumed || !ScreenState.on)) return false
        val f = onScreen ?: return true
        return runCatching { f() }.getOrDefault(true)
    }

    /** Freezes the game (it waits for a tap). The egg has nothing to pause. */
    fun pause() {
        if (game.name == "egg") {
            // the egg only wobbles: it sleeps while Start is hidden, else keeps its slow tick
            if (!running) return
            val a = act
            if (a != null && (!a.resumed || !ScreenState.on)) Wake.park(h, loop, game.tickMs) else h.postDelayed(loop, game.tickMs)
            return
        }
        if (!running || paused || game.over) return
        paused = true
        h.removeCallbacks(loop)
        Wake.cancel(loop)
        keepBest()
        redraw()
    }

    private fun playOn() {
        if (!paused) return
        paused = false
        screen.alpha = 1f
        redraw()
        h.removeCallbacks(loop)
        schedule()
    }

    /** Saves the score so far if it is a new best (a round left half way still counts). */
    private fun keepBest() {
        if (game.name == "egg") return
        Arcade.saveBest(prefs, game.name, game.score)
    }

    /** Starts a fresh round. */
    fun start() {
        stop()
        runCatching { game.reset() }.onFailure {
            CrashGuard.record("arcade ${game.name}", it)
            return
        }
        running = true
        paused = false
        wasOver = false
        newBest = false
        screen.alpha = 1f
        redraw()
        schedule()
    }

    fun stop() {
        if (running && !game.over) runCatching { keepBest() }
        running = false
        paused = false
        h.removeCallbacks(loop)
        Wake.cancel(loop)
    }

    private fun restart() {
        runCatching { game.reset() }.onFailure { CrashGuard.record("arcade ${game.name}", it) }
        paused = false
        wasOver = false
        newBest = false
        screen.alpha = 1f
        redraw()
        // the loop may have stopped while the round was over (Start left): run it again
        h.removeCallbacks(loop)
        Wake.cancel(loop)
        schedule()
    }

    fun redraw() {
        game.draw(screen)
        if (paused) {
            val y = (game.rows - 7) / 2
            if (screen.textWidth("PAUSED") <= game.cols) screen.textCentered("PAUSED", y, DotScreen.RED)
        }
        screen.invalidate()
        if (game.over && !wasOver) {
            wasOver = true
            newBest = game.name != "egg" && game.score > 0 && game.score > Arcade.best(prefs, game.name)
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
                        if (!game.over && !paused) {
                            game.drag(pt.first)
                            if (game.instantTap) game.tap(pt.first, pt.second)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!game.over && !paused) {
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
                        } else if (paused) {
                            playOn()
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
