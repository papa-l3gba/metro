package com.ludwig.metrostart

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * One door to ESPN's public API for the sports page and the sports tile.
 *
 * ESPN's edge answers 403 to a phone that asks too much at once (dozens of leagues, cups and days)
 * or that it takes for a bot. So: at most a few requests at a time, a refused User-Agent is swapped
 * for the other one once, after a refusal ESPN is left alone for a few minutes, and the last good
 * answer of every address is kept on disk, so a refusal shows the saved games instead of nothing.
 */
object Espn {
    private const val UA_BROWSER =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    private const val UA_PLAIN = "Fenetres/1.0 (Android; sports)"
    private const val PAUSE_MS = 5 * 60_000L

    class HttpError(val code: Int) : IllegalStateException("http $code")

    private val gate = Semaphore(3)
    @Volatile private var plain = false
    @Volatile private var pausedUntil = 0L
    @Volatile private var dir: File? = null

    /** Answers that came from the saved copy because ESPN refused or was unreachable. */
    val staleHits = AtomicInteger(0)
    /** The last refusal code (403, 429…), 0 when the last answer was fine. */
    @Volatile var lastRefusal = 0
        private set

    fun paused(): Boolean = SystemClock.elapsedRealtime() < pausedUntil

    /** Where saved answers live; cheap to call again. */
    fun init(ctx: Context) {
        if (dir == null) dir = runCatching { File(ctx.applicationContext.cacheDir, "espn").apply { mkdirs() } }.getOrNull()
    }

    /**
     * [fresh]: a saved answer younger than this is used without asking ESPN at all
     * (past days never change, days ahead rarely), which keeps the number of requests small.
     */
    fun get(ctx: Context?, url: String, fresh: Long = 0L): String {
        if (ctx != null) init(ctx)
        if (fresh > 0L && url.contains("espn.com")) {
            val f = file(url)
            if (f != null && f.isFile && System.currentTimeMillis() - f.lastModified() < fresh) {
                runCatching { f.readText() }.getOrNull()?.let { return it }
            }
        }
        // other hosts (fights index on GitHub, TheSportsDB) just pass through
        if (!url.contains("espn.com")) return net(url, UA_BROWSER)
        if (paused()) return stale(url) ?: throw HttpError(lastRefusal.takeIf { it > 0 } ?: 403)
        return try {
            val body = try {
                net(url, if (plain) UA_PLAIN else UA_BROWSER)
            } catch (e: HttpError) {
                if (e.code != 403) throw e
                // refused: try the other User-Agent once; keep it if ESPN takes it
                val body = net(url, if (plain) UA_BROWSER else UA_PLAIN)
                plain = !plain
                body
            }
            lastRefusal = 0
            save(url, body)
            body
        } catch (e: HttpError) {
            if (e.code == 403 || e.code == 429) {
                lastRefusal = e.code
                pausedUntil = SystemClock.elapsedRealtime() + PAUSE_MS
            }
            if (e.code == 403 || e.code == 429 || e.code >= 500) stale(url) ?: throw e else throw e
        } catch (e: IOException) {
            stale(url) ?: throw e
        }
    }

    /** When ESPN really gave the answer [get] just returned for [url]: older than now if it was the saved copy. */
    fun answeredAt(url: String): Long =
        runCatching { file(url)?.lastModified() }.getOrNull()?.takeIf { it > 0L } ?: System.currentTimeMillis()

    /** True when an error means ESPN is refusing us, so asking again (day by day) only makes it worse. */
    fun refused(t: Throwable?): Boolean = t is HttpError && (t.code == 403 || t.code == 429)

    private fun net(url: String, ua: String): String {
        gate.acquire()
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", ua)
            c.setRequestProperty("Accept", "application/json")
            try {
                val code = c.responseCode
                if (code != 200) throw HttpError(code)
                return c.inputStream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        } finally {
            gate.release()
        }
    }

    private fun file(url: String): File? = dir?.let { File(it, Integer.toHexString(url.hashCode()) + "_" + url.length) }

    private fun save(url: String, body: String) {
        runCatching { file(url)?.writeText(body) }
    }

    private fun stale(url: String): String? {
        val f = file(url) ?: return null
        val body = runCatching { if (f.isFile) f.readText() else null }.getOrNull() ?: return null
        staleHits.incrementAndGet()
        return body
    }
}
