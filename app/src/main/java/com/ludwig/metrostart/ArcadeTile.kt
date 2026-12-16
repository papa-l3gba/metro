package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/**
 * The arcade tile (Ludwig's Nothing glyph-toy picture): a little dot-matrix screen with a wobbling
 * egg and "TAP ME!". Tap it and the games play right on the tile (Ludwig: "play on the tile, not
 * open it"): a small bar shows the game's name with arrows to switch, the score, and X to stop.
 * While playing, touches on the screen are the game's controls and Start does not scroll;
 * X (or edit mode) gives the tile back, so it can still be held, dragged and resized.
 * The name opens the full arcade page. A bigger tile gives the dots more room.
 */
object ArcadeTile {

    const val KEY = "arcade"
    private const val PREF_GAME = "arcGame"

    @JvmStatic
    fun build(act: MainActivity, t: FrameLayout, size: Char, tw: Int, th: Int) {
        ArcadePage.prefs = act.sp
        val st = State(act, t, tw, th)
        t.setTag(R.id.metro_arcade, st)
        st.showDemo()
    }

    /** A tap on the tile (not on its bar): start playing where it is. */
    @JvmStatic
    fun tap(act: MainActivity, tile: View?) {
        val st = tile?.getTag(R.id.metro_arcade) as? State
        if (st == null) {
            ArcadePage.show(act) // no tile state: fall back to the page
            return
        }
        if (!st.playing) st.startPlay()
    }

    private class State(val act: MainActivity, val t: FrameLayout, val tw: Int, val th: Int) {
        val d = act.density
        val pad = (8f * d).toInt()
        val h = Handler(Looper.getMainLooper())
        val holder = FrameLayout(act)
        val header = LinearLayout(act)
        val nameView = label("", 12f, true, Color.WHITE)
        val statusView = label("", 14f, false, DotScreen.RED)
        var playing = false
        var runner: GameRunner? = null
        var phase = 0
        var gameName: String = savedGame()

        init {
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.background = GradientDrawable().apply {
                cornerRadius = 12f * d
                setColor(0x66000000)
            }
            header.gravity = Gravity.CENTER_VERTICAL
            header.visibility = View.GONE
            header.addView(button("<") { switchGame(-1) })
            nameView.setPadding((4 * d).toInt(), 0, (4 * d).toInt(), 0)
            nameView.setOnClickListener { CrashGuard.safe("arcade") { ArcadePage.show(act) } }
            header.addView(nameView)
            header.addView(button(">") { switchGame(1) })
            header.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            header.addView(statusView)
            header.addView(button("FULL") { fullSize() }.apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f) })
            header.addView(button("X") { stopPlay() })
            box.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (30 * d).toInt()))
            box.addView(holder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            val lp = FrameLayout.LayoutParams(tw - pad, th - pad)
            lp.setMargins(pad / 2, pad / 2, pad / 2, pad / 2)
            t.addView(box, lp)
        }

        fun savedGame(): String {
            val n = runCatching { act.sp.getString(PREF_GAME, null) }.getOrNull()
            return if (n != null && Arcade.NAMES.contains(n)) n else "egg"
        }

        fun label(txt: String, sp: Float, mono: Boolean, color: Int): TextView = TextView(act).apply {
            text = txt
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            includeFontPadding = false
            typeface = (if (mono) NothingLook.monoFont(this) else NothingLook.dotsFont(this)) ?: Typeface.MONOSPACE
        }

        fun button(txt: String, onTap: () -> Unit): TextView = label(txt, 15f, false, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
            setOnClickListener { CrashGuard.safe("arcade") { onTap() } }
        }

        // ------------------------------------------------------------------ the idle egg

        fun showDemo() {
            runner?.stop()
            runner = null
            playing = false
            header.visibility = View.GONE
            holder.removeAllViews()
            val pitch = max(6f * d, tw / 46f)
            val cols = ((tw - 2 * pad) / pitch).toInt().coerceIn(8, 60)
            val rows = ((th - 2 * pad) / pitch).toInt().coerceIn(6, 60)
            val screen = DotScreen(act, cols, rows)
            holder.addView(screen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val tick = object : Runnable {
                override fun run() {
                    if (playing || screen.parent == null) return
                    phase++
                    runCatching { drawDemo(screen, cols, rows) }.onFailure { CrashGuard.record("arcade tile", it) }
                    // idle tile = almost still (battery, Ludwig): one small wobble every 8 seconds,
                    // a quick second frame, then nothing. Hidden Start: no ticking at all.
                    if (!act.resumed) Wake.park(h, this, 0L)
                    else h.postDelayed(this, if (phase % 2 == 1) 350L else 8000L)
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
                    runner?.stop()
                }
            })
            runCatching { drawDemo(screen, cols, rows) }.onFailure { CrashGuard.record("arcade tile", it) }
        }

        fun drawDemo(screen: DotScreen, cols: Int, rows: Int) {
            val taps = Arcade.eggTaps(act.sp)
            screen.clear()
            val wob = if (phase % 2 == 1) 1 else 0
            val hatched = taps >= Arcade.HATCH
            val ry = ((rows - 4) / 2f).coerceIn(3f, 8f)
            val rx = ry * 0.8f
            val sideBySide = cols >= 34 && rows < cols * 0.7f
            if (sideBySide) {
                val msgs = if (hatched) listOf("HELLO!", "HI!") else if ((phase / 2) % 2 == 0) listOf("TAP ME!", "TAP") else listOf("PLAY!", "PLAY")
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

        // ------------------------------------------------------------- playing on the tile

        fun startPlay() {
            playing = true
            runner?.stop()
            header.visibility = View.VISIBLE
            holder.removeAllViews()
            // the game's grid fits the room the tile really has under its bar (whole tile, any shape)
            val w = (tw - pad).toFloat()
            val hh = th - pad - 30f * d
            val g = Arcade.build(gameName, w, hh) ?: Arcade.build("egg", w, hh)
            if (g == null) {
                showDemo()
                return
            }
            nameView.text = g.name.uppercase()
            val screen = DotScreen(act, g.cols, g.rows)
            holder.addView(screen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val r = GameRunner(act, g, screen, act.sp, { gg -> showStatus(gg) }) {
                // leaving the tile pauses the game: another page, edit mode, or scrolled away
                act.page == 0 && !act.editMode && screen.isShown && screen.getGlobalVisibleRect(Rect())
            }
            runner = r
            // the tile was rebuilt or removed: the game must not keep running unseen
            screen.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}

                override fun onViewDetachedFromWindow(v: View) {
                    r.stop()
                }
            })
            // the tile is back in the user's hands while it is being edited
            r.wire { !act.editMode }
            r.start()
        }

        /** Score while playing; at the end the best score (or NEW BEST); PAUSED while frozen. */
        fun showStatus(g: Game) {
            val r = runner
            statusView.text = when {
                g.name == "egg" -> g.status()
                g.over && r?.newBest == true -> "NEW BEST"
                g.over -> "BEST ${Arcade.best(act.sp, g.name)}"
                r?.paused == true -> "PAUSED"
                else -> g.status()
            }
        }

        fun switchGame(delta: Int) {
            val names = Arcade.NAMES
            val i = names.indexOf(gameName).let { if (it < 0) 0 else it }
            gameName = names[Math.floorMod(i + delta, names.size)]
            runCatching { act.sp.edit().putString(PREF_GAME, gameName).apply() }
            startPlay()
        }

        /** The current game on the full-screen page (the tile goes back to its egg). */
        fun fullSize() {
            val n = gameName
            runner?.stop()
            ArcadePage.show(act, n)
        }

        fun stopPlay() {
            showDemo()
        }
    }
}
