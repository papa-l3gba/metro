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
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Faces for the match card. ESPN has headshots for few players, so this tries, in order:
 * ESPN's headshot by player id, TheSportsDB (free public key 123) by the exact full name (then
 * the same name without accents), and last Wikipedia's page picture. A face is only used when
 * the source's name really is that player (no surname-only guesses: a wrong face is worse than
 * the shirt number).
 *
 * TheSportsDB allows 30 lookups a minute on the free key, and a line-up is 22 players, so its
 * lookups go one at a time, at least 2.2 s apart (build 303 fired them all at once and most were
 * refused). Faces therefore fill in over the first minute of the first visit; every face found
 * is remembered for good, so the next visit shows them all at once. "No face" is only remembered
 * when every source really answered, and only for a day.
 * Every picture comes back as a square crop around the head.
 */
object PlayerPhotos {

    /** v3: drops build 303's answers (Wikipedia stand-ins saved while TheSportsDB was refusing). */
    private const val PREFS = "player_photos_v3"
    private const val NONE = "-"
    private const val RETRY_NONE_MS = 24 * 3_600_000L
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    private const val WIKI_UA = "FenetresLauncher/1.1 (Android home screen app)"

    private val mem = LruCache<String, Bitmap>(90)
    private val io = Executors.newFixedThreadPool(4)

    /** One TheSportsDB lookup at a time, spaced out to stay under its free limit. */
    private val dbGate = Any()
    private var dbLast = 0L
    private const val DB_GAP_MS = 2_200L
    private val main = Handler(Looper.getMainLooper())
    private val pending = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    /** Set by a lookup that could not get a real answer; then a miss is not saved. */
    private class Trouble {
        @Volatile var any = false
    }

    /** Calls [done] on the main thread with the face, or null when nobody has one. */
    fun load(ctx: Context, espnId: String, name: String, team: String, done: (Bitmap?) -> Unit) {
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
            if (saved != null && saved != NONE) bmp = fetch(saved, Trouble())
            val noneIsFresh = saved == NONE && System.currentTimeMillis() - savedAt < RETRY_NONE_MS
            if (bmp == null && !noneIsFresh) {
                val trouble = Trouble()
                for (url in candidates(espnId, name, trouble)) {
                    val got = fetch(url, trouble) ?: continue
                    bmp = got
                    sp.edit().putString("u_$key", url).putLong("t_$key", System.currentTimeMillis()).apply()
                    break
                }
                if (bmp == null && !trouble.any) {
                    sp.edit().putString("u_$key", NONE).putLong("t_$key", System.currentTimeMillis()).apply()
                }
            }
            val face = bmp?.let { square(it) }
            main.post {
                if (face != null) mem.put(key, face)
                pending.remove(key)?.forEach { it(face) }
            }
        }
    }

    /** Picture links to try, best first; each lookup only runs when the ones before found nothing. */
    private fun candidates(espnId: String, name: String, t: Trouble): Sequence<String> = sequence {
        if (espnId.isNotBlank()) yield("https://a.espncdn.com/i/headshots/soccer/players/full/$espnId.png")
        if (name.isBlank()) return@sequence
        yieldAll(sportsDb(name, t))
        val plain = ascii(name)
        if (plain != name) yieldAll(sportsDb(plain, t))
        wikipedia(name, t)?.let { yield(it) }
    }

    /** Cutout, then photo, of the footballer whose name is exactly [name] (accents and case aside). */
    private fun sportsDb(name: String, t: Trouble): List<String> {
        val body = synchronized(dbGate) {
            val wait = dbLast + DB_GAP_MS - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            val r = get("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=" + Uri.encode(name.replace(' ', '_')), BROWSER_UA, t)
            dbLast = System.currentTimeMillis()
            r
        } ?: return emptyList()
        val arr = runCatching { JSONObject(body).optJSONArray("player") }.getOrNull() ?: return emptyList()
        val want = key(name)
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (!p.optString("strSport").equals("Soccer", true)) continue
            if (key(p.optString("strPlayer")) != want) continue
            p.optString("strCutout").takeIf { it.startsWith("http") }?.let { out.add(it) }
            p.optString("strThumb").takeIf { it.startsWith("http") }?.let { out.add(it) }
            if (out.isNotEmpty()) break
        }
        return out
    }

    /** A name for comparing: no accents, no case, no punctuation. */
    private fun key(s: String): String = ascii(s).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    /** The picture of the footballer's own Wikipedia page: the page title must carry the player's surname. */
    private fun wikipedia(name: String, t: Trouble): String? {
        val body = get(
            "https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=1" +
                "&prop=pageimages&piprop=thumbnail&pithumbsize=300&gsrsearch=" + Uri.encode("$name footballer"),
            WIKI_UA, t,
        ) ?: return null
        val surname = key(name).split(" ").lastOrNull().orEmpty()
        val pages = runCatching { JSONObject(body).optJSONObject("query")?.optJSONObject("pages") }.getOrNull() ?: return null
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.optJSONObject(keys.next()) ?: continue
            if (surname.isBlank() || !key(page.optString("title")).split(" ").contains(surname)) continue
            val src = page.optJSONObject("thumbnail")?.optString("source")
            if (!src.isNullOrBlank()) return src
        }
        return null
    }

    /** "Martin Ødegaard" -> "Martin Odegaard", for sites that store names without accents. */
    private fun ascii(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace("Ø", "O").replace("ø", "o").replace("ß", "ss").replace("ł", "l").replace("Ł", "L")

    /** The page text, or null; a refusal, "too many requests" (after two waits) or network error marks [t]. */
    private fun get(url: String, ua: String, t: Trouble): String? {
        repeat(3) { attempt ->
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8_000
                c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", ua)
                c.setRequestProperty("Accept", "application/json")
                try {
                    val code = c.responseCode
                    if (code == 200) return c.inputStream.bufferedReader().use { it.readText() }
                    if (code == 404) return null
                    if (code != 429 || attempt == 2) {
                        t.any = true
                        return null
                    }
                } finally {
                    c.disconnect()
                }
                Thread.sleep(6_000L * (attempt + 1))
            } catch (e: Exception) {
                t.any = true
                return null
            }
        }
        t.any = true
        return null
    }

    private fun fetch(url: String, t: Trouble): Bitmap? {
        val ua = if (url.contains("wikimedia.org")) WIKI_UA else BROWSER_UA
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 12_000
            c.setRequestProperty("User-Agent", ua)
            try {
                val code = c.responseCode
                if (code != 200) {
                    if (code != 404) t.any = true
                    return null
                }
                val bytes = c.inputStream.use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 200) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            t.any = true
            null
        }
    }

    /** A square around the head: full width for tall pictures, from near the top; centred for wide ones. */
    private fun square(b: Bitmap): Bitmap {
        val side = minOf(b.width, b.height)
        if (side <= 0) return b
        val x = (b.width - side) / 2
        val y = if (b.height > b.width) ((b.height - side) * 0.12f).toInt() else 0
        return Bitmap.createBitmap(b, x, y, side, side)
    }
}
