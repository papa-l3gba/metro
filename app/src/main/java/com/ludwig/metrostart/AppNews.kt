package com.ludwig.metrostart

import android.content.pm.LauncherActivityInfo
import android.os.Build

/**
 * App list order and the "new" marker (Ludwig, Dec 19).
 *  - Settings "app list order": a to z (with letters, as always) or newest installed first.
 *  - An app installed in the last few days shows a small "new" under its name until it is opened.
 * Reads its prefs null-safe with fallbacks and never throws: a bad value just means a to z, no marker.
 */
object AppNews {

    private const val PREF_SORT = "appSort"
    private const val PREF_OPENED = "appNewOpened"
    private const val SORT_NEW = "new"

    /** How long a fresh install counts as new (if it isn't opened before). */
    private const val NEW_MS = 3L * 24 * 60 * 60 * 1000

    /** A phone restore installs everything at once: only the newest few ever get the marker. */
    private const val MAX_NEW = 12

    private val installCache = HashMap<String, Long>()
    private var opened: MutableSet<String>? = null

    /** True when the app list is set to newest installed first. */
    @JvmStatic
    fun newestFirst(act: MainActivity): Boolean =
        runCatching { act.sp.getString(PREF_SORT, null) == SORT_NEW }.getOrDefault(false)

    @JvmStatic
    fun sortLabel(act: MainActivity): String =
        if (newestFirst(act)) "newest installed first, new apps are marked" else "a to z with letters, new apps are marked"

    /** Settings row: pick a to z or newest first. */
    @JvmStatic
    fun pickSort(act: MainActivity, refresh: Runnable?) {
        runCatching {
            val labels = arrayListOf("a to z", "newest installed first")
            val actions = arrayListOf(
                Runnable { setSort(act, false, refresh) },
                Runnable { setSort(act, true, refresh) },
            )
            act.showMenu("app list order", labels, actions, if (newestFirst(act)) 1 else 0)
        }
    }

    private fun setSort(act: MainActivity, newest: Boolean, refresh: Runnable?) {
        runCatching {
            act.sp.edit().putString(PREF_SORT, if (newest) SORT_NEW else "az").apply()
            act.appDrawer?.let { it.rebuild(); it.resetScroll() }
        }
        refresh?.run()
    }

    /** When [e] was first installed, or 0 when unknown. */
    @JvmStatic
    fun installTime(act: MainActivity, e: MainActivity.AppEntry?): Long {
        if (e == null) return 0L
        val key = e.key ?: return 0L
        installCache[key]?.let { return it }
        val t = runCatching { (e.launcherInfo as? LauncherActivityInfo)?.firstInstallTime }.getOrNull()
            ?: runCatching {
                val pkg = e.pkg ?: return@runCatching 0L
                if (Build.VERSION.SDK_INT >= 33) {
                    act.pm.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0)).firstInstallTime
                } else {
                    @Suppress("DEPRECATION")
                    act.pm.getPackageInfo(pkg, 0).firstInstallTime
                }
            }.getOrNull()
            ?: 0L
        installCache[key] = t
        return t
    }

    /** Apps in the order the list should show them (a copy; [MainActivity.apps] stays a to z). */
    fun ordered(act: MainActivity): List<MainActivity.AppEntry> {
        val list = ArrayList(HiddenApps.shown(act))
        if (newestFirst(act)) {
            runCatching { list.sortWith(compareByDescending { installTime(act, it) }) }
        }
        return list
    }

    /** The keys of the apps that show "new" right now. Recomputed on each list rebuild. */
    private var newKeys: Set<String> = emptySet()

    /** Works out which apps are new. Cheap: install times are cached per app. */
    fun refresh(act: MainActivity) {
        newKeys = runCatching {
            installCache.clear() // a reinstall changes the time
            val now = System.currentTimeMillis()
            val seen = openedSet(act)
            act.apps.asSequence()
                .map { it to installTime(act, it) }
                .filter { (e, t) -> t > 0L && now - t in 0..NEW_MS && stamp(e.key, t) !in seen }
                .sortedByDescending { it.second }
                .take(MAX_NEW)
                .mapNotNull { it.first.key }
                .toHashSet()
        }.getOrDefault(emptySet())
    }

    fun isNew(e: MainActivity.AppEntry?): Boolean {
        val key = e?.key ?: return false
        return key in newKeys
    }

    /** Opening an app takes its marker away. Called from [MainActivity.launch]. */
    @JvmStatic
    fun opened(act: MainActivity, e: MainActivity.AppEntry?) {
        runCatching {
            val key = e?.key ?: return
            if (key !in newKeys) return
            val set = openedSet(act)
            set.add(stamp(key, installTime(act, e)))
            // keep the saved list short: only stamps of apps that could still be new
            val now = System.currentTimeMillis()
            set.removeAll { s -> (s.substringAfterLast('@').toLongOrNull() ?: 0L) < now - NEW_MS }
            act.sp.edit().putStringSet(PREF_OPENED, HashSet(set)).apply()
            newKeys = newKeys - key
            act.appDrawer?.repaint()
        }
    }

    private fun stamp(key: String?, time: Long) = "$key@$time"

    private fun openedSet(act: MainActivity): MutableSet<String> {
        opened?.let { return it }
        val s = runCatching { act.sp.getStringSet(PREF_OPENED, null) }.getOrNull()
        return HashSet(s.orEmpty()).also { opened = it }
    }
}
