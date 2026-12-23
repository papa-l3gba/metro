package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Nothing theme polish (Ludwig, Dec 19): the app list header and the Settings pages get the same
 * dot-matrix touches as the Start tiles. Only in the nothing styles; every other style looks exactly
 * as before. Purely visual: reads only the style already loaded, saves nothing, never throws.
 */
object NothingChrome {

    private const val TAG_HEAD = "nothingAppsHead"
    private const val HINT = "search apps, contacts, settings"

    /**
     * The app list header: in nothing, a dot-matrix "142 APPS" line above a rounded grey search box
     * in Space Mono with the accent search glass. Called on every list rebuild, cheap and idempotent.
     */
    @JvmStatic
    fun appsHeader(act: MainActivity) {
        runCatching {
            val search = act.search ?: return
            val box = search.parent as? LinearLayout ?: return
            val bar = box.parent as? LinearLayout ?: return
            val col = bar.parent as? LinearLayout ?: return
            val on = NothingLook.enabled
            // the app count sits above the search box in every style (Ludwig, Dec 19):
            // nothing = dot-matrix "142 APPS", windows phone = light "142 apps" with the number in the accent
            val head: TextView = col.findViewWithTag(TAG_HEAD) ?: TextView(act).apply {
                tag = TAG_HEAD
                includeFontPadding = false
                gravity = Gravity.START
            }.also { col.addView(it, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            head.visibility = View.VISIBLE
            val n = HiddenApps.shown(act).size
            if (on) {
                head.setPadding(act.dp(18f), act.dp(14f), act.dp(18f), 0)
                head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                head.setTextColor(Color.WHITE)
                NothingLook.dotsFont(head)?.let { f -> head.typeface = f }
                head.text = if (n > 0) twoTone(n.toString(), " APPS", NothingLook.RED) else "APPS"
            } else {
                head.setPadding(act.dp(18f), act.dp(14f), act.dp(18f), 0)
                head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                head.setTextColor(Color.WHITE)
                head.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                head.text = if (n > 0) twoTone(n.toString(), " apps", AccentText.readable(act.accent)) else "apps"
            }
            // the bar's top padding drops when the dot line sits above it, so the list keeps its place
            bar.setPadding(act.dp(16f), act.dp(8f), act.dp(6f), act.dp(8f))
            val glass = box.getChildAt(0) as? Icon
            if (on) {
                box.background = TileLook.roundSolid(0xFF1C1C1C.toInt(), Corners.inner(act))
                NothingLook.monoFont(search)?.let { if (search.typeface != it) search.typeface = it }
                search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                val hint = HINT.uppercase(Locale.ROOT)
                if (search.hint?.toString() != hint) search.hint = hint
                glass?.setColor(NothingLook.RED)
            } else {
                box.setBackgroundColor(MainActivity.CHROME)
                if (search.typeface != Typeface.DEFAULT && search.typeface != null) search.typeface = Typeface.DEFAULT
                search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                if (search.hint?.toString() != HINT) search.hint = HINT
                glass?.setColor(MainActivity.DIM_TEXT)
            }
        }
    }

    /** A list section header ("apps", "contacts", "settings") in nothing: dot-matrix capitals with an accent dot. */
    @JvmStatic
    fun section(tv: TextView, text: String) {
        runCatching {
            if (!NothingLook.enabled) return
            NothingLook.dotsFont(tv)?.let { tv.typeface = it }
            tv.text = dotted(text.uppercase(Locale.ROOT))
            tv.setTextColor(Color.WHITE)
        }
    }

    /**
     * Settings page header in nothing: the small line above in Space Mono capitals with an accent
     * dot, the big title in the dot-matrix font. Other styles untouched.
     */
    @JvmStatic
    fun settingsHeader(small: TextView?, title: TextView?) {
        runCatching {
            if (!NothingLook.enabled) return
            small?.let { s ->
                NothingLook.monoFont(s)?.let { s.typeface = it }
                s.text = dotted(s.text.toString().uppercase(Locale.ROOT))
                s.setTextColor(0xFF9A9A9A.toInt())
                s.letterSpacing = 0.06f
            }
            title?.let { t ->
                NothingLook.dotsFont(t)?.let { t.typeface = it }
                t.text = t.text.toString().uppercase(Locale.ROOT)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            }
        }
    }

    /** A Settings row in nothing: the name and its value in Space Mono (values keep their case: URLs, cities). */
    @JvmStatic
    fun settingsRow(name: TextView?, value: TextView?) {
        runCatching {
            if (!NothingLook.enabled) return
            name?.let { n ->
                NothingLook.monoFont(n)?.let { n.typeface = it }
                n.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            }
            value?.let { v ->
                NothingLook.monoFont(v)?.let { v.typeface = it }
                v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
        }
    }

    /** "● TEXT" with the dot in the accent colour. */
    private fun dotted(text: String): CharSequence = SpannableStringBuilder("● ").apply {
        setSpan(ForegroundColorSpan(NothingLook.RED), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        append(text)
    }

    /** The number in the accent, the word in white. */
    private fun twoTone(num: String, word: String, accent: Int): CharSequence = SpannableStringBuilder(num).apply {
        setSpan(ForegroundColorSpan(accent), 0, num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        append(word)
    }
}
