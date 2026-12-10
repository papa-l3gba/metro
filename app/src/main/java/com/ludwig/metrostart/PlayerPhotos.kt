package com.ludwig.metrostart

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * Faces for the match card, in two steps so the card fills at once:
 *
 * 0. The face index: a list (player id -> picture link) built every 6 hours by the repo's
 *    "Player faces index" GitHub Action (tools/faces_index.py), which does the slow
 *    TheSportsDB lookups there instead of on the phone. The app downloads it twice a day and
 *    then loads every face straight from the picture hosts, all at once.
 *
 * 1. Right away, from sources with no rate limit: the face saved on the phone, else ESPN's
 *    headshot by player id, else the picture of the player's own Wikipedia page (only when the
 *    page title is the player's full name: a wrong face is worse than the shirt number).
 * 2. Then, in the background, TheSportsDB's studio cutout by exact name, which replaces a
 *    Wikipedia picture or fills a gap. Its free key allows 30 lookups a minute, so these go one
 *    at a time 2.2 s apart, and the players of the card on screen go before squads fetched ahead.
 *
 * Every face is saved on the phone (files/faces2; build 306-308 faces in files/faces are dropped), with where it came from, so the next visit
 * shows it at once and only Wikipedia stand-ins are upgraded later.
 */
object PlayerPhotos {

    /** v4: drops every "no face" saved by builds 301 to 308, whose lookups were refused or starved. */
    private const val PREFS = "player_photos_v4"
    private const val NONE = "-"
    private const val RETRY_NONE_MS = 3 * 24 * 3_600_000L
    private const val SRC_ESPN = "espn"
    private const val SRC_DB = "db"
    private const val SRC_WIKI = "wiki"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    private const val WIKI_UA = "FenetresLauncher/1.2 (Android home screen app)"
    private const val DB_GAP_MS = 2_200L

    private val mem = LruCache<String, Bitmap>(120)
    private val fast = Executors.newFixedThreadPool(6)
    private val main = Handler(Looper.getMainLooper())
    private val waiting = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    @Volatile private var cleaned = false

    private fun keyOf(espnId: String, name: String) = espnId.ifBlank { name }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Calls [done] on the main thread with the face (or null), and once more if a better face
     * arrives later. Callers check the view is still showing that player.
     */
    fun load(ctx: Context, espnId: String, name: String, team: String, done: (Bitmap?) -> Unit) {
        val app = ctx.applicationContext
        if (!cleaned) {
            cleaned = true
            fast.execute { runCatching { File(app.filesDir, "faces").deleteRecursively() } }
        }
        val key = keyOf(espnId, name)
        val list = waiting[key]
        if (list != null) {
            list.add(done)
            mem.get(key)?.let { done(it) }
            return
        }
        mem.get(key)?.let { face ->
            done(face)
            if (!needsUpgrade(app, key)) return
        }
        waiting[key] = mutableListOf(done)
        fast.execute {
            val face = quick(app, espnId, name)
            val upgrade = needsUpgrade(app, key)
            main.post {
                if (face != null) mem.put(key, face)
                val ws = if (upgrade) waiting[key]?.toList() else waiting.remove(key)
                ws?.forEach { it(face) }
                if (upgrade) queue(app, key, name, team, high = true)
            }
        }
    }

    // ------------------------------------------------------------------ step 0: the face index

    private const val INDEX_URL = "https://raw.githubusercontent.com/papa-l3gba/metro/faces-data/faces.json"
    private const val INDEX_EVERY_MS = 12 * 3_600_000L
    private const val R2 = "https://r2.thesportsdb.com/images/media/player/"
    private val indexLock = Any()
    @Volatile private var indexFaces: JSONObject? = null
    @Volatile private var indexNone: JSONObject? = null
    @Volatile private var indexCheckedAt = 0L

    /** The index's faces (id -> entry): read from the phone, refreshed from GitHub when old. Blocking. */
    private fun index(app: Context): JSONObject? {
        synchronized(indexLock) {
            val file = File(app.filesDir, "faces_index.json")
            if (indexFaces == null && file.exists()) parseIndex(runCatching { file.readText() }.getOrNull())
            val now = System.currentTimeMillis()
            val age = if (file.exists()) now - file.lastModified() else Long.MAX_VALUE
            if (age > INDEX_EVERY_MS && now - indexCheckedAt > 10 * 60_000L) {
                indexCheckedAt = now
                val (code, body) = get(INDEX_URL, BROWSER_UA)
                if (code == 200 && body != null && parseIndex(body)) {
                    runCatching { file.writeText(body) }
                }
            }
            return indexFaces
        }
    }

    private fun parseIndex(body: String?): Boolean {
        val root = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return false
        val faces = root.optJSONObject("faces") ?: return false
        indexFaces = faces
        indexNone = root.optJSONObject("none")
        return true
    }

    // ------------------------------------------------------------------ step 1: no rate limit

    /** Blocking: saved face, else ESPN headshot, else Wikipedia. Saves what it finds. */
    private fun quick(app: Context, espnId: String, name: String): Bitmap? {
        val key = keyOf(espnId, name)
        readDisk(app, key)?.let { return it }
        // the index built by the GitHub Action: no lookups at all
        if (espnId.isNotBlank()) {
            val entry = index(app)?.optString(espnId).orEmpty()
            val url = when {
                entry == "e" -> "https://a.espncdn.com/i/headshots/soccer/players/full/$espnId.png"
                entry.startsWith("c:") || entry.startsWith("t:") -> R2 + entry.substring(2)
                entry.startsWith("w:") -> entry.substring(2)
                else -> null
            }
            if (url != null) {
                fetch(url)?.let { b -> return keep(app, key, b, if (entry.startsWith("w:")) SRC_WIKI else SRC_DB) }
            }
        }
        if (espnId.isNotBlank()) {
            fetch("https://a.espncdn.com/i/headshots/soccer/players/full/$espnId.png")?.let { b ->
                return keep(app, key, b, SRC_ESPN)
            }
        }
        wikipedia(name)?.let { url -> fetch(url)?.let { b -> return keep(app, key, b, SRC_WIKI) } }
        return null
    }

    /** A TheSportsDB lookup is still worth it: no face, or only a Wikipedia one, and no recent "not there". */
    private fun needsUpgrade(app: Context, key: String): Boolean {
        val sp = prefs(app)
        val src = sp.getString("s_$key", null)
        if (src == SRC_DB || src == SRC_ESPN) return false
        // the index already tried TheSportsDB for this player (found it, or knows it has nothing)
        if (indexNone?.has(key) == true || indexFaces?.has(key) == true) return false
        if (sp.getString("u_$key", null) == NONE && System.currentTimeMillis() - sp.getLong("t_$key", 0L) < RETRY_NONE_MS) return false
        return true
    }

    private fun keep(app: Context, key: String, raw: Bitmap, src: String): Bitmap {
        val face = square(raw)
        writeDisk(app, key, face)
        prefs(app).edit().putString("s_$key", src).apply()
        return face
    }

    // ------------------------------------------------------------------ step 2: TheSportsDB, paced

    private class Job(val app: Context, val key: String, val name: String, val team: String)

    private val high = LinkedBlockingDeque<Job>()
    private val low = LinkedBlockingDeque<Job>()
    private val queued = HashSet<String>()
    private var lastDb = 0L

    private val worker = Thread {
        while (true) {
            val job = high.pollFirst() ?: low.pollFirst(1, TimeUnit.SECONDS) ?: continue
            runCatching { upgrade(job) }
            synchronized(queued) { queued.remove(job.key) }
        }
    }.apply {
        isDaemon = true
        name = "player-faces"
    }

    /** Queues a TheSportsDB lookup; the card's players ([high]) jump ahead of squads fetched in advance. */
    private fun queue(app: Context, key: String, name: String, team: String, high: Boolean) {
        if (name.isBlank()) return
        if (!worker.isAlive) runCatching { worker.start() }
        val fresh = synchronized(queued) { queued.add(key) }
        val job = Job(app, key, name, team)
        if (fresh) {
            if (high) this.high.addLast(job) else low.addLast(job)
        } else if (high) {
            // already waiting behind the squads: move it to the front
            if (low.removeIf { it.key == key }) this.high.addFirst(job)
        }
    }

    private fun upgrade(job: Job) {
        if (!needsUpgrade(job.app, job.key)) {
            main.post { waiting.remove(job.key) }
            return
        }
        var answered = true
        val urls = ArrayList<String>()
        val first = sportsDb(job.name, job.team)
        if (first == null) answered = false else urls.addAll(first)
        val plain = ascii(job.name)
        if (urls.isEmpty() && plain != job.name) {
            val second = sportsDb(plain, job.team)
            if (second == null) answered = false else urls.addAll(second)
        }
        var face: Bitmap? = null
        for (u in urls) {
            val b = fetch(u) ?: continue
            face = keep(job.app, job.key, b, SRC_DB)
            break
        }
        val sp = prefs(job.app)
        if (face == null && answered) sp.edit().putString("u_${job.key}", NONE).putLong("t_${job.key}", System.currentTimeMillis()).apply()
        main.post {
            if (face != null) mem.put(job.key, face)
            val ws = waiting.remove(job.key)
            if (face != null) ws?.forEach { it(face) }
        }
    }

    /**
     * Cutout, then photo, of the footballer named exactly [name]; null when the site gave no answer.
     * A one-word name there ("Gabriel" for Gabriel Magalhães, "Alisson") also counts, but only
     * when it is one of the player's names and the club is the same.
     */
    private fun sportsDb(name: String, team: String): List<String>? {
        val wait = lastDb + DB_GAP_MS - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        var body: String? = null
        for (attempt in 0 until 3) {
            val (code, text) = get("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=" + Uri.encode(name.replace(' ', '_')), BROWSER_UA)
            lastDb = System.currentTimeMillis()
            if (code == 200) {
                body = text
                break
            }
            if (code != 429) return null
            Thread.sleep(8_000L * (attempt + 1)) // over the limit: let the minute pass
        }
        val arr = runCatching { JSONObject(body ?: return null).optJSONArray("player") }.getOrNull() ?: return emptyList()
        val want = key(name)
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (!p.optString("strSport").equals("Soccer", true)) continue
            val theirs = key(p.optString("strPlayer"))
            val nickname = !theirs.contains(' ') && theirs.length >= 3 && theirs in want.split(" ") && sameClub(team, p.optString("strTeam"))
            if (theirs != want && !nickname) continue
            p.optString("strCutout").takeIf { it.startsWith("http") }?.let { out.add(it) }
            p.optString("strThumb").takeIf { it.startsWith("http") }?.let { out.add(it) }
            if (out.isNotEmpty()) break
        }
        return out
    }

    // ------------------------------------------------------------------ ahead of time

    private const val WARM_PREFS = "player_photos_warm_v2"
    private const val WARM_EVERY_MS = 20 * 3_600_000L
    private val warmIo = Executors.newSingleThreadExecutor()
    private val warming = HashSet<String>()

    /**
     * Whole squads (your teams, their opponents today, teams playing live), once a day per team:
     * quick faces now, TheSportsDB upgrades behind any card you open. A match card then opens
     * with the faces already on the phone.
     */
    fun warmTeams(ctx: Context, teams: Collection<Pair<String, String>>) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(WARM_PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        for ((slug, teamId) in teams) {
            if (slug.isBlank() || teamId.isBlank()) continue
            val k = "$slug:$teamId"
            if (now - sp.getLong(k, 0L) < WARM_EVERY_MS) continue
            val fresh = synchronized(warming) { warming.add(k) }
            if (!fresh) continue
            warmIo.execute {
                try {
                    val got = roster(slug, teamId)
                    if (got != null) {
                        val (club, squad) = got
                        for ((id, name) in squad) {
                            val key = keyOf(id, name)
                            val face = quick(app, id, name)
                            if (face != null) main.post { if (mem.get(key) == null) mem.put(key, face) }
                            if (needsUpgrade(app, key)) queue(app, key, name, club, high = false)
                        }
                        sp.edit().putLong(k, System.currentTimeMillis()).apply()
                    }
                } finally {
                    synchronized(warming) { warming.remove(k) }
                }
            }
        }
    }

    /** The club's name and (ESPN id, name) of its squad; null when ESPN could not be reached. */
    private fun roster(slug: String, teamId: String): Pair<String, List<Pair<String, String>>>? {
        val (code, body) = get("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/teams/$teamId/roster", BROWSER_UA)
        if (code != 200 || body == null) return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val club = root.optJSONObject("team")?.let { it.optString("displayName").ifBlank { it.optString("shortDisplayName") } }.orEmpty()
        val arr = root.optJSONArray("athletes") ?: return club to emptyList()
        val out = ArrayList<Pair<String, String>>()
        fun add(o: JSONObject) {
            val name = o.optString("displayName").ifBlank { o.optString("fullName") }
            if (name.isNotBlank()) out.add(o.optString("id") to name)
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val items = o.optJSONArray("items")
            if (items != null) {
                for (k in 0 until items.length()) items.optJSONObject(k)?.let { add(it) }
            } else {
                add(o)
            }
        }
        return club to out
    }

    // ------------------------------------------------------------------ sources and helpers

    /**
     * The picture on the player's own English Wikipedia page. Only taken when the page title is
     * the full name (optionally with "(footballer…)" after it); one-word names are skipped,
     * since "Pepê" would match a different Pepe.
     */
    private fun wikipedia(name: String): String? {
        val want = key(name)
        if (!want.contains(' ')) return null
        val (code, body) = get(
            "https://en.wikipedia.org/w/api.php?action=query&format=json&redirects=1&generator=search&gsrlimit=3" +
                "&prop=pageimages&piprop=thumbnail&pithumbsize=300&gsrsearch=" + Uri.encode("$name footballer"),
            WIKI_UA,
        )
        if (code != 200 || body == null) return null
        val pages = runCatching { JSONObject(body).optJSONObject("query")?.optJSONObject("pages") }.getOrNull() ?: return null
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.optJSONObject(keys.next()) ?: continue
            val title = key(page.optString("title"))
            if (title != want && !title.startsWith("$want footballer")) continue
            val src = page.optJSONObject("thumbnail")?.optString("source")
            if (!src.isNullOrBlank()) return src
        }
        return null
    }

    /** "Real Madrid" and "Real Madrid CF", "Man United" and "Manchester United". */
    private fun sameClub(a: String, b: String): Boolean {
        val x = key(a).replace(Regex("\\b(fc|cf|afc|sc|ac)\\b"), "").replace(" ", "")
        val y = key(b).replace(Regex("\\b(fc|cf|afc|sc|ac)\\b"), "").replace(" ", "")
        if (x.length < 3 || y.length < 3) return false
        return x == y || x.contains(y) || y.contains(x) || x.replace("man", "manchester") == y || y.replace("man", "manchester") == x
    }

    /** A name for comparing: no accents, no case, no punctuation. */
    private fun key(s: String): String = ascii(s).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    /** "Martin Ødegaard" -> "Martin Odegaard". */
    private fun ascii(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace("Ø", "O").replace("ø", "o").replace("ß", "ss").replace("ł", "l").replace("Ł", "L")

    /** (HTTP code, body when 200); code -1 on a network error. */
    private fun get(url: String, ua: String): Pair<Int, String?> = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", ua)
        c.setRequestProperty("Accept", "application/json")
        try {
            val code = c.responseCode
            code to (if (code == 200) c.inputStream.bufferedReader().use { it.readText() } else null)
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        -1 to null
    }

    private fun fetch(url: String): Bitmap? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 12_000
        c.setRequestProperty("User-Agent", if (url.contains("wikimedia.org")) WIKI_UA else BROWSER_UA)
        try {
            if (c.responseCode != 200) {
                null
            } else {
                val bytes = c.inputStream.use { it.readBytes() }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 200) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    private fun diskFile(app: Context, key: String): File =
        File(File(app.filesDir, "faces2"), key.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".png")

    private fun readDisk(app: Context, key: String): Bitmap? {
        val f = diskFile(app, key)
        if (!f.exists()) return null
        return runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }

    /** Kept small (160 px) so hundreds of faces take only a few MB. */
    private fun writeDisk(app: Context, key: String, face: Bitmap) {
        runCatching {
            val f = diskFile(app, key)
            f.parentFile?.mkdirs()
            val small = if (face.width > 160) Bitmap.createScaledBitmap(face, 160, 160, true) else face
            FileOutputStream(f).use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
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
