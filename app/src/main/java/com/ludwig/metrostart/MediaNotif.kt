package com.ludwig.metrostart

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.service.notification.StatusBarNotification

/**
 * What each player's media notification shows (title, text, picture). Some apps, YouTube
 * above all, give their media session no title or cover, while their notification has both:
 * the music card falls back to this so whatever plays always shows on it.
 * Filled from MediaListener; read on the main thread. Any failure just leaves no fallback.
 */
object MediaNotif {

    class Info(val title: String?, val text: String?, val art: Bitmap?)

    private val byPkg = HashMap<String, Info>()

    @Volatile
    private var ctx: Context? = null

    @JvmStatic
    fun attach(c: Context?) {
        ctx = c?.applicationContext
        if (c == null) synchronized(byPkg) { byPkg.clear() }
    }

    /** Re-reads every media notification; true when something the card shows changed. */
    @JvmStatic
    fun update(all: Array<StatusBarNotification>?): Boolean {
        val fresh = HashMap<String, Info>()
        all?.forEach { s ->
            runCatching {
                val n = s.notification ?: return@runCatching
                val ex = n.extras ?: return@runCatching
                if (!ex.containsKey(Notification.EXTRA_MEDIA_SESSION)) return@runCatching
                val title = clean(ex.getCharSequence(Notification.EXTRA_TITLE))
                    ?: clean(ex.getCharSequence(Notification.EXTRA_TITLE_BIG))
                val text = clean(ex.getCharSequence(Notification.EXTRA_TEXT))
                    ?: clean(ex.getCharSequence(Notification.EXTRA_SUB_TEXT))
                val old = synchronized(byPkg) { byPkg[s.packageName] }
                val art = if (old != null && old.title == title && old.art != null) old.art else picture(n)
                fresh[s.packageName] = Info(title, text, art)
            }
        }
        synchronized(byPkg) {
            val changed = fresh.keys != byPkg.keys ||
                fresh.any { (k, v) -> byPkg[k]?.let { it.title != v.title || it.text != v.text || it.art !== v.art } ?: true }
            byPkg.clear()
            byPkg.putAll(fresh)
            return changed
        }
    }

    @JvmStatic
    fun title(pkg: String?): String? = pkg?.let { synchronized(byPkg) { byPkg[it]?.title } }

    @JvmStatic
    fun text(pkg: String?): String? = pkg?.let { synchronized(byPkg) { byPkg[it]?.text } }

    @JvmStatic
    fun art(pkg: String?): Bitmap? = pkg?.let { synchronized(byPkg) { byPkg[it]?.art } }

    private fun clean(t: CharSequence?): String? = t?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    /** The notification's big picture (the video's thumbnail), as a bitmap no bigger than 600px. */
    private fun picture(n: Notification): Bitmap? {
        val c = ctx
        val fromExtra = runCatching { n.extras?.get(Notification.EXTRA_LARGE_ICON_BIG) as? Bitmap }.getOrNull()
            ?: runCatching { n.extras?.get(Notification.EXTRA_LARGE_ICON) as? Bitmap }.getOrNull()
        if (fromExtra != null) return fromExtra
        if (c == null) return null
        val d = runCatching { n.getLargeIcon()?.loadDrawable(c) }.getOrNull() ?: return null
        if (d is BitmapDrawable) return d.bitmap
        val w = d.intrinsicWidth.coerceIn(1, 600)
        val h = d.intrinsicHeight.coerceIn(1, 600)
        return runCatching {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, w, h)
            d.draw(Canvas(b))
            b
        }.getOrNull()
    }
}
