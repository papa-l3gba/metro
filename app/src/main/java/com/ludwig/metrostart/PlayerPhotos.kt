package com.ludwig.metrostart

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.concurrent.Executors

/**
 * Faces for the match card's pitch. ESPN has headshots for few players, so this tries, in order:
 * ESPN's headshot by player id, TheSportsDB (free public key 123: cutout, then photo) and
 * Wikipedia's page picture. The picture found for a player is remembered for good (a "none"
 * is retried after a week), so the next match opens with every face at once.
 * Every picture comes back as a square crop around the head.
 */
object PlayerPhotos {

    private const val PREFS = "player_photos"
    private const val NONE = "-"
    private const val RETRY_NONE_MS = 7L * 24 * 3_600_000L
    private val mem = LruCache<String, Bitmap>(80)
    private val io = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    /** When a site last said "too many requests": a miss then is not saved as "no face". */
    @Volatile private var limitedAt = 0L
    private val pending = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    /** Calls [done] on the main thread with the face, or null when nobody has one. */
    fun load(ctx: Context, espnId: String, name: String, done: (Bitmap?) -> Unit) {
        val key = espnId.ifBlank { name }
        mem.get(key)?.let { done(it); return }
        val waiting = pending[key]
        if (waiting != null) {
            waiting.add(done)
            return
        }
        pending[key] = mutableListOf(done)
        val sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        io.execute {
            val saved = sp.getString("u_$key", null)
            val savedAt = sp.getLong("t_$key", 0L)
            var bmp: Bitmap? = null
            if (saved != null && saved != NONE) bmp = fetch(saved)
            val noneIsFresh = saved == NONE && System.currentTimeMillis() - savedAt < RETRY_NONE_MS
            val t0 = System.currentTimeMillis()
            if (bmp == null && !noneIsFresh) {
                for (url in candidates(espnId, name)) {
                    val got = fetch(url) ?: continue
                    bmp = got
                    sp.edit().putString("u_$key", url).putLong("t_$key", System.currentTimeMillis()).apply()
                    break
                }
                if (bmp == null && limitedAt < t0) sp.edit().putString("u_$key", NONE).putLong("t_$key", System.currentTimeMillis()).apply()
            }
            val face = bmp?.let { square(it) }
            main.post {
                if (face != null) mem.put(key, face)
                pending.remove(key)?.forEach { it(face) }
            }
        }
    }

    /** Picture links to try, best first; the slow lookups only run when the ones before failed. */
    private fun candidates(espnId: String, name: String): Sequence<String> = sequence {
        if (espnId.isNotBlank()) yield("https://a.espncdn.com/i/headshots/soccer/players/full/$espnId.png")
        if (name.isNotBlank()) {
            sportsDb(name)?.let { yieldAll(it) }
            val plain = ascii(name)
            if (plain != name) sportsDb(plain)?.let { yieldAll(it) }
            wikipedia(name)?.let { yield(it) }
        }
    }

    private fun sportsDb(name: String): List<String>? = runCatching {
        val body = get("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=" + Uri.encode(name.replace(' ', '_')))
        val arr = JSONObject(body).optJSONArray("player") ?: return null
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (!p.optString("strSport").equals("Soccer", true)) continue
            p.optString("strCutout").takeIf { it.startsWith("http") }?.let { out.add(it) }
            p.optString("strThumb").takeIf { it.startsWith("http") }?.let { out.add(it) }
            if (out.isNotEmpty()) break
        }
        out
    }.getOrNull()

    private fun wikipedia(name: String): String? = runCatching {
        val body = get(
            "https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=1" +
                "&prop=pageimages&piprop=thumbnail&pithumbsize=300&gsrsearch=" + Uri.encode("$name footballer"),
        )
        val pages = JSONObject(body).optJSONObject("query")?.optJSONObject("pages") ?: return null
        val keys = pages.keys()
        while (keys.hasNext()) {
            val src = pages.optJSONObject(keys.next())?.optJSONObject("thumbnail")?.optString("source")
            if (!src.isNullOrBlank()) return src
        }
        null
    }.getOrNull()

    /** "Martin Ødegaard" -> "Martin Odegaard", for sites that store names without accents. */
    private fun ascii(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace("Ø", "O").replace("ø", "o").replace("ß", "ss")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "Fenetres/1.0 (Android launcher)")
        try {
            if (c.responseCode == 429) limitedAt = System.currentTimeMillis()
            if (c.responseCode != 200) throw IllegalStateException("http ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun fetch(url: String): Bitmap? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 12_000
        c.setRequestProperty("User-Agent", "Fenetres/1.0 (Android launcher)")
        try {
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 160) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    /** A square around the head: full width for tall pictures, from near the top; centred for wide ones. */
    private fun square(b: Bitmap): Bitmap {
        val side = minOf(b.width, b.height)
        if (side <= 0) return b
        val x = (b.width - side) / 2
        val y = if (b.height > b.width) ((b.height - side) * 0.12f).toInt() else 0
        return Bitmap.createBitmap(b, x, y, side, side)
    }
}
