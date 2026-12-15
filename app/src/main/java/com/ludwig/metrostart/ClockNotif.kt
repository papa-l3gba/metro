package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * The clock tile as the big notification tile (Ludwig, Dec 15): it does everything the Me tile
 * does (newest notification is its face, swipe sideways through them, up or down clears, tap
 * opens, "reply" on text messages), and with no notification and no call it is a weather card.
 * Settings can bring the old clock face back ("clockClassic").
 */
object ClockNotif {

    /** True unless the old clock face was picked in Settings. Never throws on old data. */
    @JvmStatic
    fun on(sp: SharedPreferences): Boolean = runCatching { !sp.getBoolean("clockClassic", false) }.getOrDefault(true)

    /** Settings switch between the notification tile and the old clock face. */
    @JvmStatic
    fun setClassic(sp: SharedPreferences, classic: Boolean) {
        sp.edit().putBoolean("clockClassic", classic).apply()
    }
}
