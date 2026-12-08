package com.ludwig.metrostart

import android.app.Notification
import android.os.Build
import android.service.notification.StatusBarNotification

/**
 * The newest notifications per app, for live tiles that flip to show them (WhatsApp and SMS
 * messages, Gmail subjects, calendar reminders...). Only what the tile shows is kept: who it's
 * from and one line of text. Ongoing, media and hidden (secret) notifications are skipped.
 */
object NotifStore {

    class Item(val key: String, val title: String, val text: String, val time: Long)

    private val byPkg = HashMap<String, List<Item>>()

    /** Called by the notification listener with every active notification. */
    @JvmStatic
    fun update(all: Array<StatusBarNotification>?) {
        val fresh = HashMap<String, MutableList<Item>>()
        all?.forEach { s ->
            val n = s.notification ?: return@forEach
            if (s.isOngoing) return@forEach
            if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return@forEach
            if (n.visibility == Notification.VISIBILITY_SECRET) return@forEach
            val cat = n.category
            if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_PROGRESS ||
                cat == Notification.CATEGORY_SERVICE
            ) return@forEach
            val item = read(s, n) ?: return@forEach
            fresh.getOrPut(s.packageName) { ArrayList() }.add(item)
        }
        synchronized(byPkg) {
            byPkg.clear()
            for ((pkg, list) in fresh) byPkg[pkg] = list.sortedByDescending { it.time }.take(3)
        }
    }

    @JvmStatic
    fun clear() = synchronized(byPkg) { byPkg.clear() }

    /** The newest notification of [pkg], or null. */
    @JvmStatic
    fun latest(pkg: String?): Item? {
        if (pkg == null) return null
        return synchronized(byPkg) { byPkg[pkg]?.firstOrNull() }
    }

    private fun read(s: StatusBarNotification, n: Notification): Item? {
        val ex = n.extras ?: return null
        var title = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ""
        var text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        // chat apps: the last message of a MessagingStyle notification, with its sender
        val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!msgs.isNullOrEmpty()) {
            val last = msgs.last() as? android.os.Bundle
            val body = last?.getCharSequence("text")?.toString()
            @Suppress("DEPRECATION")
            val person = if (Build.VERSION.SDK_INT >= 28) {
                (last?.get("sender_person") as? android.app.Person)?.name?.toString()
            } else null
            val sender = person ?: last?.getCharSequence("sender")?.toString()
            if (!body.isNullOrBlank()) {
                text = body
                if (!sender.isNullOrBlank() && title.isBlank()) title = sender
                else if (!sender.isNullOrBlank() && sender != title) text = "$sender: $body"
            }
        }
        if (text.isBlank()) text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return null
        return Item(s.key, title.trim(), text.trim().replace('\n', ' '), n.`when`.takeIf { it > 0 } ?: s.postTime)
    }
}
