package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * Settings > tiles > clock background (Ludwig, Dec 21: his own way or the sky). On: the clock's
 * background follows the sky ([SkyColors]). Off: it is a normal tile, in the accent colour or the
 * colour picked for it. Picking a colour for the clock turns the sky off, "default" brings it back.
 */
object ClockSky {

    private const val PREF = "clockSky"

    @JvmStatic
    fun on(sp: SharedPreferences?): Boolean = runCatching { sp?.getBoolean(PREF, true) }.getOrNull() ?: true

    private fun set(sp: SharedPreferences?, on: Boolean) {
        runCatching { sp?.edit()?.putBoolean(PREF, on)?.apply() }
    }

    /** A colour was picked for the tile [key]; null = its default look. */
    @JvmStatic
    fun colorPicked(sp: SharedPreferences?, key: String?, color: Int?) {
        if (key == MainActivity.CLOCK) set(sp, color == null)
    }

    @JvmStatic
    fun label(act: MainActivity): String = when {
        on(act.sp) -> "follows the sky: night, sunrise, day, sunset, clouds"
        act.customColors.containsKey(MainActivity.CLOCK) -> "your own colour"
        else -> "plain, same colour as the other tiles"
    }

    private fun finish(act: MainActivity, c: Int?, done: Runnable) {
        colorPicked(act.sp, MainActivity.CLOCK, c)
        act.rebuildStart()
        done.run()
    }

    @JvmStatic
    fun pick(act: MainActivity, done: Runnable) {
        fun plain(sky: Boolean) {
            set(act.sp, sky)
            if (!sky && act.customColors.remove(MainActivity.CLOCK) != null) act.saveCustomColors()
            act.rebuildStart()
            done.run()
        }
        val selected = if (on(act.sp)) 0 else if (act.customColors.containsKey(MainActivity.CLOCK)) 2 else 1
        act.showMenu(
            "clock background",
            listOf("follow the sky", "plain, same as the other tiles", "choose a colour"),
            listOf(
                Runnable { plain(true) },
                Runnable { plain(false) },
                Runnable {
                    act.pickTileColor(MainActivity.CLOCK, "clock") { c ->
                        if (c == null) act.customColors.remove(MainActivity.CLOCK) else act.customColors[MainActivity.CLOCK] = c
                        act.saveCustomColors()
                        finish(act, c, done)
                    }
                },
            ),
            selected,
        )
    }
}
