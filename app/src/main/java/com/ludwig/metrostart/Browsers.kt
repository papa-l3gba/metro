package com.ludwig.metrostart

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Web browsers (Firefox, Chrome, Samsung Internet...). A video playing in a browser is not
 * music: its tile must never turn into a music tile or keep flipping to the last video's
 * picture after it stopped (Ludwig: Firefox bug).
 */
object Browsers {
    private var cache: Set<String>? = null

    @JvmStatic
    fun isBrowser(ctx: Context, pkg: String?): Boolean {
        if (pkg == null) return false
        val known = cache ?: load(ctx).also { cache = it }
        return pkg in known
    }

    private fun load(ctx: Context): Set<String> {
        val out = HashSet<String>()
        runCatching {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
            for (ri in ctx.packageManager.queryIntentActivities(i, PackageManager.MATCH_ALL)) {
                ri.activityInfo?.packageName?.let { out.add(it) }
            }
        }
        out.addAll(listOf("org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus",
            "com.android.chrome", "com.sec.android.app.sbrowser", "com.brave.browser", "com.microsoft.emmx",
            "com.opera.browser", "com.duckduckgo.mobile.android", "com.vivaldi.browser"))
        return out
    }
}
