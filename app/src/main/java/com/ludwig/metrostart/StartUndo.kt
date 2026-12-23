package com.ludwig.metrostart

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Undo for the Start screen (Ludwig, Dec 23): every time tiles are moved, resized, unpinned or put
 * in a folder, the way Start looked before is kept, up to [MAX] steps back. Kept in its own small
 * file, so it survives an update and never ends up in a backup. Colours are not part of it.
 *  - [laidOut] remembers how Start looks after every layout
 *  - [changing] is called when an edit is saved; a moment later the earlier look becomes a step
 */
object StartUndo {

    private const val FILE = "startundo"
    private const val PREF_STEPS = "steps"
    private const val PREF_TRASH = "widgetTrash"
    private const val TAG = "startUndoButton"
    const val MAX = 10

    /** How Start looks now, as saved text; null until the first layout. */
    private var last: String? = null
    private var pending = false

    // ---------------------------------------------------------------- the saved look

    /** The tiles, their spots and the folders, as one piece of text. */
    fun capture(sp: SharedPreferences): String? {
        val pins = sp.getString("pins", null) ?: return null
        val folders = JSONArray()
        for (p in PinRepository.parsePins(pins)) {
            if (!FolderController.isFolder(p.key)) continue
            folders.put(
                JSONArray().put(p.key)
                    .put(sp.getString("fapps_" + p.key, "").orEmpty())
                    .put(sp.getString("fname_" + p.key, "folder").orEmpty())
            )
        }
        return JSONArray().put(pins).put(sp.getString("tilePos", "").orEmpty()).put(folders).toString()
    }

    /** Puts a look from [capture] back. False (and nothing changed) when it can't be read. */
    fun restore(sp: SharedPreferences, look: String): Boolean {
        val a = runCatching { JSONArray(look) }.getOrNull() ?: return false
        val pins = a.optString(0, "")
        if (PinRepository.parsePins(pins).isEmpty()) return false
        val ed = sp.edit().putString("pins", pins)
        val pos = a.optString(1, "")
        val now = sp.getString("tilePos", "").orEmpty()
        // spots only fit the number of columns they were made for
        if (pos.isNotEmpty() && (now.isEmpty() || pos.substringBefore('#') == now.substringBefore('#'))) {
            ed.putString("tilePos", pos)
        }
        val folders = a.optJSONArray(2) ?: JSONArray()
        for (i in 0 until folders.length()) {
            val f = folders.optJSONArray(i) ?: continue
            val key = f.optString(0, "")
            if (key.isEmpty()) continue
            ed.putString("fapps_$key", f.optString(1, "")).putString("fname_$key", f.optString(2, "folder"))
        }
        ed.apply()
        return true
    }

    // ---------------------------------------------------------------- steps

    private fun file(ctx: Context): SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun steps(store: SharedPreferences): List<String> = runCatching {
        val a = JSONArray(store.getString(PREF_STEPS, null) ?: return emptyList())
        (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    fun push(store: SharedPreferences, look: String) = write(store, (steps(store) + look).takeLast(MAX))

    fun pop(store: SharedPreferences): String? {
        val s = steps(store)
        val top = s.lastOrNull() ?: return null
        write(store, s.dropLast(1))
        return top
    }

    private fun write(store: SharedPreferences, s: List<String>) {
        store.edit().putString(PREF_STEPS, JSONArray(s).toString()).apply()
    }

    /** Start was just laid out: unless an edit is under way, this is how it looks now. */
    @JvmStatic
    fun laidOut(act: MainActivity) {
        if (pending || act.dragging) return
        runCatching { last = capture(act.sp) }
    }

    /** An edit is being saved. Called before the new look is complete, so it is compared a bit later. */
    @JvmStatic
    fun changing(act: MainActivity) {
        if (pending) return
        pending = true
        act.handler.post {
            pending = false
            CrashGuard.safe("undo step") {
                val before = last
                val now = capture(act.sp)
                last = now
                if (before != null && now != null && before != now) push(file(act), before)
                emptyTrash(act)
                refreshButton(act)
            }
        }
    }

    @JvmStatic
    fun label(act: MainActivity): String = when (val n = steps(file(act)).size) {
        0 -> "nothing to undo"
        1 -> "1 change can be undone"
        else -> "$n changes can be undone"
    }

    /** Puts Start back to how it was before the last change. */
    @JvmStatic
    fun undo(act: MainActivity) {
        CrashGuard.safe("undo") {
            val look = pop(file(act))
            if (look == null) {
                Toast.makeText(act, "nothing to undo", Toast.LENGTH_SHORT).show()
            } else if (restore(act.sp, look)) {
                unTrash(act)
                act.rebuildStart() // takes over the saved tiles
            }
            refreshButton(act)
        }
    }

    // ---------------------------------------------------------------- widgets

    /** An unpinned widget is only given back to Android once no undo step needs it anymore. */
    @JvmStatic
    fun trash(ctx: Context, key: String) {
        val s = file(ctx)
        s.edit().putStringSet(PREF_TRASH, s.getStringSet(PREF_TRASH, null).orEmpty() + key).apply()
    }

    private fun unTrash(act: MainActivity) {
        val s = file(act)
        val pinned = PinRepository.savedPinKeys(act.sp)
        s.edit().putStringSet(PREF_TRASH, s.getStringSet(PREF_TRASH, null).orEmpty().filter { it !in pinned }.toSet()).apply()
    }

    private fun emptyTrash(act: MainActivity) {
        val s = file(act)
        val trash = s.getStringSet(PREF_TRASH, null).orEmpty()
        if (trash.isEmpty()) return
        val needed = HashSet(PinRepository.savedPinKeys(act.sp))
        for (look in steps(s)) {
            runCatching { PinRepository.parsePins(JSONArray(look).optString(0, "")).forEach { needed.add(it.key) } }
        }
        val (keep, gone) = trash.partition { it in needed }
        if (gone.isEmpty()) return
        s.edit().putStringSet(PREF_TRASH, keep.toSet()).apply()
        for (k in gone) WidgetTiles.free(act, k)
    }

    // ---------------------------------------------------------------- the button

    /** A small "undo" at the bottom of Start, only while tiles are being edited. */
    @JvmStatic
    fun refreshButton(act: MainActivity) {
        val page = act.startPage ?: return
        val old = page.findViewWithTag<View>(TAG)
        if (!act.editMode || steps(file(act)).isEmpty()) {
            if (old != null) page.removeView(old)
            return
        }
        if (old != null) return
        val light = NothingLook.enabled && NothingLook.light
        val b = TextView(act).apply {
            tag = TAG
            text = "undo"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(if (light) Color.WHITE else Color.BLACK)
            typeface = (if (NothingLook.enabled) NothingLook.monoFont(this) else null)
                ?: Typeface.create("sans-serif", Typeface.NORMAL)
            background = TileCorners.solid(if (light) 0xFF141414.toInt() else Color.WHITE, Corners.inner(act.density), 0, 0)
            elevation = 16f * act.density
            contentDescription = "undo the last tile change"
            setPadding(act.dp(28f), 0, act.dp(28f), 0)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                undo(act)
            }
        }
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, act.dp(46f), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = maxOf(0, act.overBottom) + act.dp(16f)
        page.addView(b, lp)
        CardMotion.rise(b)
    }
}
