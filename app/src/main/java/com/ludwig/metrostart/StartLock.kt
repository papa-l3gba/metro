package com.ludwig.metrostart

import java.util.Locale

/**
 * Start screen lock (Ludwig, Dec 23): while it is on, holding a tile never starts moving, resizing
 * or removing it. The hold opens a small menu instead: the app's shortcuts, app info and unlock.
 */
object StartLock {

    private const val PREF = "startLocked"

    @JvmStatic
    fun on(act: MainActivity): Boolean = runCatching { act.sp.getBoolean(PREF, false) }.getOrDefault(false)

    @JvmStatic
    fun set(act: MainActivity, locked: Boolean) {
        act.sp.edit().putBoolean(PREF, locked).apply()
        if (locked) act.exitEdit()
    }

    /** A tile was held. True when Start is locked and the hold was handled here. */
    @JvmStatic
    fun hold(act: MainActivity, pin: MainActivity.Pin): Boolean {
        if (!on(act)) return false
        CrashGuard.safe("locked tile menu") {
            val labels = ArrayList<String>()
            val acts = ArrayList<Runnable>()
            val e = act.byKey[pin.key]
            if (e != null) {
                for (s in AppShortcuts.list(act, e.pkg)) {
                    labels.add(AppShortcuts.label(s))
                    acts.add(Runnable { AppShortcuts.start(act, s, null) })
                }
                labels.add("app info")
                acts.add(Runnable { AppCatalog.openAppDetails(act, e) })
            }
            labels.add("unlock start screen")
            acts.add(Runnable { set(act, false) })
            act.showMenu(act.titleOf(pin.key).lowercase(Locale.getDefault()), labels, acts)
        }
        return true
    }
}
