package com.ludwig.metrostart

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract

/** The calendar app opened from the clock tile's date: Google Calendar first (Ludwig). */
object CalendarApp {
    private val CANDIDATES = listOf(
        "com.google.android.calendar",
        "com.samsung.android.calendar",
    )

    /** A launch intent for Google Calendar, else another calendar app, else today in any calendar. Never null. */
    @JvmStatic
    fun launchIntent(ctx: Context): Intent {
        val pm = ctx.packageManager
        for (pkg in CANDIDATES) {
            val i = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val day: Uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
            .appendPath(System.currentTimeMillis().toString()).build()
        return Intent(Intent.ACTION_VIEW, day).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
