package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The arcade: a full-screen page with a list of dot-matrix mini games (opened from the arcade
 * tile). Pick one, play it on a dot screen with taps, swipes and drags; high scores are saved.
 * Back goes from a game to the list, and from the list out. The page opens with the same card
 * motion as every other page.
 */
object ArcadePage {

    /** The launcher's settings, for the egg's tap count and the high scores. */
    @JvmStatic
    var prefs: SharedPreferences? = null

    private val main = Handler(Looper.getMainLooper())
    private var current: Session? = null

    private class Session(val act: MainActivity, val dlg: Dialog, val body: FrameLayout) {
        var game: Game? = null
        var screen: DotScreen? = null
        var status: TextView? = null
        var hint: TextView? = null
        var best: TextView? = null
        var wasOver = false
        val loop = object : Runnable {
            override fun run() {
                val g = game ?: return
                runCatching {
                    g.tick()
                    redraw(this@Session)
                }.onFailure { CrashGuard.record("arcade", it) }
                main.postDelayed(this, g.tickMs)
            }
        }
    }

    @JvmStatic
    fun show(act: MainActivity) {
        prefs = act.sp
        current?.dlg?.dismiss()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        val body = FrameLayout(act)
        body.setBackgroundColor(Color.BLACK)
        dlg.setContentView(body)
        val s = Session(act, dlg, body)
        current = s
        dlg.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP && s.game != null) {
                menu(s)
                true
            } else false
        }
        dlg.setOnDismissListener {
            main.removeCallbacks(s.loop)
            s.game = null
            if (current === s) current = null
            CrashGuard.safe("arcade tile") { act.rebuildStart() } // the tile shows the egg's new state
        }
        menu(s)
        dlg.show()
        CardMotion.rise(body)
    }

    private fun dp(s: Session, v: Int) = (v * s.act.density).toInt()

    private fun label(s: Session, txt: String, sp: Float, mono: Boolean, color: Int = Color.WHITE): TextView =
        TextView(s.act).apply {
            text = txt
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            includeFontPadding = false
            val f = if (mono) NothingLook.monoFont(this) else NothingLook.dotsFont(this)
            typeface = f ?: Typeface.MONOSPACE
        }

    // ---------------------------------------------------------------------------- the list

    private fun menu(s: Session) {
        main.removeCallbacks(s.loop)
        s.game = null
        s.screen = null
        s.body.removeAllViews()
        val scroll = ScrollView(s.act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val col = LinearLayout(s.act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(s, 18), dp(s, 36), dp(s, 18), dp(s, 28))
        scroll.addView(col)
        col.addView(label(s, "ARCADE", 34f, false))
        val sub = label(s, "PICK A GAME", 12f, true, 0xFF9A9A9A.toInt())
        sub.setPadding(0, dp(s, 6), 0, dp(s, 18))
        col.addView(sub)
        for (name in Arcade.NAMES) {
            val row = LinearLayout(s.act)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(s, 18), dp(s, 18), dp(s, 18), dp(s, 18))
            row.background = GradientDrawable().apply {
                cornerRadius = dp(s, 18).toFloat()
                setColor(0xFF1C1C1C.toInt())
            }
            val t = label(s, name.uppercase(), 17f, true)
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val b = if (name == "egg") Arcade.eggTaps(prefs) else Arcade.best(prefs, name)
            val bt = label(s, if (b > 0) b.toString() else "-", 18f, false, DotScreen.RED)
            row.addView(bt)
            row.setOnClickListener { play(s, name) }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(s, 8)
            col.addView(row, lp)
        }
        s.body.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // ----------------------------------------------------------------------------- a game

    @SuppressLint("ClickableViewAccessibility")
    private fun play(s: Session, name: String) {
        val g = Arcade.create(name) ?: return
        runCatching { g.reset() }.onFailure {
            CrashGuard.record("arcade $name", it)
            return
        }
        s.game = g
        s.wasOver = false
        s.body.removeAllViews()
        val col = LinearLayout(s.act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(s, 18), dp(s, 30), dp(s, 18), dp(s, 22))

        val top = LinearLayout(s.act)
        top.gravity = Gravity.CENTER_VERTICAL
        val back = label(s, "<", 26f, false)
        back.setPadding(0, 0, dp(s, 16), 0)
        back.setOnClickListener { menu(s) }
        top.addView(back)
        top.addView(label(s, g.name.uppercase(), 16f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val st = label(s, g.status(), 20f, false, DotScreen.RED)
        top.addView(st)
        col.addView(top)
        val best = label(s, "", 11f, true, 0xFF9A9A9A.toInt())
        best.setPadding(0, dp(s, 6), 0, dp(s, 10))
        col.addView(best)

        val panel = FrameLayout(s.act)
        panel.background = GradientDrawable().apply {
            cornerRadius = dp(s, 20).toFloat()
            setColor(0xFF1C1C1C.toInt())
        }
        panel.setPadding(dp(s, 12), dp(s, 12), dp(s, 12), dp(s, 12))
        val screen = DotScreen(s.act, g.cols, g.rows)
        panel.addView(screen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        col.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val hint = label(s, g.hint.uppercase(), 11f, true, 0xFF9A9A9A.toInt())
        hint.gravity = Gravity.CENTER
        hint.setPadding(0, dp(s, 12), 0, 0)
        col.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        s.screen = screen
        s.status = st
        s.hint = hint
        s.best = best
        s.body.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wireTouch(s, screen)
        redraw(s)
        main.removeCallbacks(s.loop)
        main.postDelayed(s.loop, g.tickMs)
    }

    private fun redraw(s: Session) {
        val g = s.game ?: return
        val sc = s.screen ?: return
        g.draw(sc)
        sc.invalidate()
        s.status?.text = g.status()
        val b = if (g.name == "egg") 0 else Arcade.best(prefs, g.name)
        s.best?.text = if (g.name == "egg") "" else "BEST $b"
        if (g.over && !s.wasOver) {
            s.wasOver = true
            Arcade.saveBest(prefs, g.name, g.score)
            sc.alpha = 0.45f
            s.hint?.text = "GAME OVER - TAP TO PLAY AGAIN"
            s.hint?.setTextColor(DotScreen.RED)
        }
    }

    private fun restart(s: Session) {
        val g = s.game ?: return
        g.reset()
        s.wasOver = false
        s.screen?.alpha = 1f
        s.hint?.text = g.hint.uppercase()
        s.hint?.setTextColor(0xFF9A9A9A.toInt())
        redraw(s)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun wireTouch(s: Session, screen: DotScreen) {
        var ox = 0f
        var oy = 0f
        var moved = false
        screen.setOnTouchListener { _, ev ->
            val g = s.game ?: return@setOnTouchListener false
            val pt = screen.toGrid(ev.x, ev.y) ?: return@setOnTouchListener false
            val pitch = screen.pitch().coerceAtLeast(1f)
            runCatching {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        ox = ev.x
                        oy = ev.y
                        moved = false
                        if (g.over) return@runCatching
                        g.drag(pt.first)
                        if (g.instantTap) g.tap(pt.first, pt.second)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (g.over) return@runCatching
                        g.drag(pt.first)
                        val dx = ev.x - ox
                        val dy = ev.y - oy
                        if (abs(dx) >= pitch * 2f || abs(dy) >= pitch * 2f) {
                            g.swipe((dx / pitch).roundToInt(), (dy / pitch).roundToInt())
                            ox = ev.x
                            oy = ev.y
                            moved = true
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (g.over) {
                            restart(s)
                        } else if (!moved && !g.instantTap && abs(ev.x - ox) < pitch * 2f && abs(ev.y - oy) < pitch * 2f) {
                            g.tap(pt.first, pt.second)
                        }
                        redraw(s)
                    }
                }
                Unit
            }.onFailure { CrashGuard.record("arcade touch", it) }
            true
        }
    }
}
