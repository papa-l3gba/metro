package com.ludwig.metrostart

import android.content.Context
import android.content.Intent

/** The phone's own weather app (Samsung Weather first), opened from the clock tile's weather. */
object WeatherApp {
    private val CANDIDATES = listOf(
        "com.sec.android.daemonapp", // Samsung Weather
        "com.samsung.android.weather",
        "com.google.android.apps.weather",
        "com.miui.weather2",
        "com.oneplus.weather",
    )

    /** A launch intent for the weather app, or null to use Fenêtres' own forecast. */
    @JvmStatic
    fun launchIntent(ctx: Context): Intent? {
        val pm = ctx.packageManager
        for (pkg in CANDIDATES) {
            val i = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return null
    }
}
