package com.ludwig.metrostart

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Your own name for a tile (Ludwig, Dec 19: "add a way I can change card name"). Kept per tile in
 * the pref name_<key>; empty or missing = the app's own name. Only the Start tile changes, the app
 * list keeps the real app name. Never throws: a bad pref just shows the normal name.
 */
object TileNames {

    private fun prefKey(key: String) = "name_$key"

    /** The tile's own name if one was set, else [fallback]. */
    @JvmStatic
    fun of(sp: SharedPreferences?, key: String?, fallback: String?): String {
        val base = fallback.orEmpty()
        val p = sp ?: return base
        val k = key ?: return base
        val own = runCatching { p.getString(prefKey(k), null) }.getOrNull()?.trim().orEmpty()
        return own.ifEmpty { base }
    }

    @JvmStatic
    fun has(sp: SharedPreferences?, key: String?): Boolean {
        val p = sp ?: return false
        val k = key ?: return false
        return runCatching { !p.getString(prefKey(k), null).isNullOrBlank() }.getOrDefault(false)
    }

    /** Small "tile name" card: type a name, save; empty = back to the app's own name. */
    @JvmStatic
    fun ask(act: MainActivity, key: String, ownName: String, done: Runnable) {
        val sp = act.sp ?: return
        val dlg = act.newOverlay()
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(28f), act.dp(16f), act.dp(28f), act.dp(16f))
            isClickable = true
        }
        col.addView(TextView(act).apply {
            text = "tile name"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, 0, 0, act.dp(10f))
        })
        val input = EditText(act).apply {
            setText(of(sp, key, ownName))
            setSelectAllOnFocus(true)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF8A8A8A.toInt())
            hint = ownName
            textSize = 22f
            isSingleLine = true
            setBackgroundColor(MainActivity.CHROME)
            setPadding(act.dp(12f), act.dp(10f), act.dp(12f), act.dp(10f))
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        col.addView(input)
        col.addView(TextView(act).apply {
            text = "leave it empty for \"$ownName\""
            setTextColor(0xFF9A9A9A.toInt())
            textSize = 13f
            setPadding(0, act.dp(6f), 0, 0)
        })
        fun close() {
            runCatching {
                val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(input.windowToken, 0)
            }
            runCatching { dlg.dismiss() }
        }
        val save = {
            val n = input.text?.toString()?.trim().orEmpty()
            runCatching {
                val e = sp.edit()
                if (n.isEmpty() || n == ownName) e.remove(prefKey(key)) else e.putString(prefKey(key), n)
                e.apply()
            }
            close()
            CrashGuard.safe("tile name") { done.run() }
        }
        input.setOnEditorActionListener { _, _, _ -> save(); true }
        fun button(label: String, bg: Int, act2: () -> Unit) = TextView(act).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            setBackgroundColor(bg)
            setPadding(0, act.dp(10f), 0, act.dp(10f))
            setOnClickListener { act2() }
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val half = { LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        row.addView(button("save", act.accent) { save() }, half())
        row.addView(button("cancel", MainActivity.CHROME) { close() },
            half().also { it.leftMargin = act.dp(10f) })
        col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = act.dp(14f) })
        act.showOverlay(dlg, col) // rises in with CardMotion like every card
        input.requestFocus()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}
