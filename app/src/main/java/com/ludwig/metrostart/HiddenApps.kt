package com.ludwig.metrostart

import android.widget.Toast
import java.util.Locale

/**
 * Apps you don't want to see (Ludwig, Dec 23): hidden from the app list and its search, never
 * touched on the phone. A tile already on Start stays. Settings > theme > hidden apps shows them again.
 */
object HiddenApps {

    private const val PREF = "hiddenApps"

    private fun keys(act: MainActivity): Set<String> =
        runCatching { act.sp.getStringSet(PREF, null) }.getOrNull().orEmpty()

    /** The apps the list shows, a to z. */
    @JvmStatic
    fun shown(act: MainActivity): List<MainActivity.AppEntry> {
        val hidden = keys(act)
        return if (hidden.isEmpty()) act.apps else act.apps.filter { it.key !in hidden }
    }

    fun isHidden(act: MainActivity, key: String): Boolean = key in keys(act)

    @JvmStatic
    fun hide(act: MainActivity, e: MainActivity.AppEntry) {
        val key = e.key ?: return
        act.sp.edit().putStringSet(PREF, HashSet(keys(act)) + key).apply()
        act.rebuildAll()
        Toast.makeText(act, "${e.label} is hidden. Settings > theme > hidden apps shows it again", Toast.LENGTH_LONG).show()
    }

    private fun hiddenNow(act: MainActivity): List<MainActivity.AppEntry> {
        val hidden = keys(act)
        return act.apps.filter { it.key in hidden }
    }

    @JvmStatic
    fun label(act: MainActivity): String = when (val n = hiddenNow(act).size) {
        0 -> "none, hold an app in the app list to hide it"
        else -> "$n hidden, tap to show them again"
    }

    /** Settings: the hidden apps; tapping one puts it back in the app list. */
    @JvmStatic
    fun manage(act: MainActivity, refresh: Runnable) {
        val apps = hiddenNow(act)
        if (apps.isEmpty()) {
            Toast.makeText(act, "no hidden apps", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = ArrayList<String>()
        val acts = ArrayList<Runnable>()
        fun show(gone: Set<String>) {
            act.sp.edit().putStringSet(PREF, HashSet(keys(act)) - gone).apply()
            act.rebuildAll()
            refresh.run()
        }
        for (e in apps) {
            labels.add(e.label.lowercase(Locale.getDefault()))
            acts.add(Runnable { show(setOf(e.key)) })
        }
        if (apps.size > 1) {
            labels.add("show all")
            acts.add(Runnable { show(apps.map { it.key }.toSet()) })
        }
        act.showMenu("tap an app to show it again", labels, acts)
    }
}
