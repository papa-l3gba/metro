package com.ludwig.metrostart

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock

/** Which app is "the clock" for the clock tile's time: the phone's default first, then any clock app. */
object ClockApp {
    private val KNOWN = listOf(
        "com.google.android.deskclock",
        "com.sec.android.app.clockpackage",
        "com.android.deskclock",
    )

    /** Packages to try, best first. The caller opens the first one that is in the app list. */
    fun candidates(ctx: Context): List<String> {
        val pm = ctx.packageManager
        val alarms = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        val out = LinkedHashSet<String>()
        runCatching { pm.resolveActivity(alarms, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }
            .getOrNull()?.let { if (it != "android") out.add(it) }
        runCatching { pm.queryIntentActivities(alarms, 0) }.getOrNull()
            ?.mapNotNull { it.activityInfo?.packageName }?.forEach { out.add(it) }
        out.addAll(KNOWN)
        return out.toList()
    }
}
