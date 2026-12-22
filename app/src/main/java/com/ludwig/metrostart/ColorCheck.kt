package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * TEST VERSION ONLY (Dec 22): lists every app tile on Start with where its colour comes from,
 * so a screenshot shows why a tile got the accent instead of its logo colour.
 */
object ColorCheck {

    private val io = Executors.newSingleThreadExecutor()

    @JvmStatic
    fun show(a: MainActivity) {
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar)
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundColor(Color.BLACK)
        col.setPadding(a.dp(16f), a.dp(28f), a.dp(16f), a.dp(8f))

        val head = TextView(a)
        head.text = "TILE COLOUR CHECK"
        head.setTextColor(MainActivity.DIM_TEXT)
        head.textSize = 14f
        col.addView(head)

        val body = TextView(a)
        body.setTextColor(Color.WHITE)
        body.textSize = 14f
        body.text = "checking..."
        val scroll = ScrollView(a)
        scroll.addView(body)
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        dlg.setContentView(col)
        dlg.show()
        CardMotion.rise(col)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        // snapshot on the main thread; the slow icon work happens in the background
        val apps = ArrayList<Triple<String, String, String>>() // key, label, pkg
        try {
            for (p in a.pins) {
                val k = p.key ?: continue
                val e = a.byKey[k] ?: continue
                val pkg = e.pkg ?: continue
                apps.add(Triple(k, e.label ?: pkg, pkg))
            }
        } catch (e: Throwable) {
            body.text = "could not read tiles: ${e.javaClass.simpleName}"
            return
        }
        val accent = a.accent
        val mixed = a.mixed
        io.execute {
            val out = SpannableStringBuilder()
            out.append("accent ")
            square(out, accent)
            out.append(hex(accent)).append("\nwindows phone colours: ").append(if (mixed) "on" else "OFF").append("\n\n")
            for ((_, label, pkg) in apps) {
                val (why, c) = TileColors.explain(a, pkg, null)
                square(out, c ?: accent)
                out.append(label).append("  ").append(c?.let { hex(it) } ?: "accent").append('\n')
                out.append("   ").append(why).append('\n')
            }
            if (apps.isEmpty()) out.append("no app tiles on Start")
            a.runOnUiThread { body.text = out }
        }
    }

    private fun square(sb: SpannableStringBuilder, c: Int) {
        val st = sb.length
        sb.append("\u25A0 ")
        sb.setSpan(ForegroundColorSpan(c or 0xFF000000.toInt()), st, st + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)
}
