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
            val i = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: hiddenEntry(ctx, pkg) ?: continue
            return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return null
    }

    /**
     * Samsung Weather often has no app icon (hidden from the app list), so there is no launch
     * intent: open its own main screen directly. Never throws.
     */
    private fun hiddenEntry(ctx: Context, pkg: String): Intent? = runCatching {
        @Suppress("DEPRECATION")
        val acts = ctx.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES).activities
            ?.filter { it.exported && it.enabled } ?: return@runCatching null
        val pick = acts.firstOrNull { it.name.endsWith(".DetailActivity") }
            ?: acts.firstOrNull { it.name.contains("detail", true) }
            ?: acts.firstOrNull { it.name.contains("MainActivity") }
            ?: return@runCatching null
        Intent(Intent.ACTION_MAIN).setClassName(pkg, pick.name)
    }.getOrNull()
}
