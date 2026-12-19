package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Html
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * The YouTube tile (YouTube, or a patched one like Morphe) shows the newest videos from your
 * subscriptions, Windows Phone live tile style: the thumbnail fills the tile with the title over
 * it, and the next one slides up every few seconds. Tap opens that video in the same app.
 *
 * Subscriptions come from each channel's public feed (youtube.com/feeds/videos.xml), so no
 * account, no key. You add channels by sharing a channel or a video to Fenêtres, by pasting a
 * link in the tile's menu, or by sharing Google Takeout's subscriptions.csv to Fenêtres.
 */
object YtSubs {

    private const val PREF = "ytSubs"
    private const val MAX_CHANNELS = 80
    private val io = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    class Video(val id: String, val title: String, val channel: String, val at: Long)

    @Volatile private var feed: List<Video> = emptyList()
    private var loadedAt = 0L
    private var loading = false
    private val views = ArrayList<WeakReference<YtView>>()
    private val thumbs = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Android asked for memory back: thumbnails load again when shown. */
    @JvmStatic
    fun trim() = thumbs.evictAll()

    /** YouTube itself or a patched build (Morphe, ReVanced...), but not YouTube Music. */
    @JvmStatic
    fun isYouTube(pkg: String?, label: String?): Boolean {
        val p = pkg?.lowercase(Locale.ROOT) ?: return false
        if (p.contains("music") || p.contains("kids") || p.contains("creator")) return false
        return p.contains("youtube") || label?.trim()?.equals("youtube", true) == true
    }

    fun channels(ctx: Context): MutableList<String> =
        ctx.getSharedPreferences("metro", Context.MODE_PRIVATE).getString(PREF, "").orEmpty()
            .split('\n').map { it.trim() }.filter { it.startsWith("UC") }.distinct().toMutableList()

    private fun save(ctx: Context, list: List<String>) {
        ctx.getSharedPreferences("metro", Context.MODE_PRIVATE).edit()
            .putString(PREF, list.distinct().take(MAX_CHANNELS).joinToString("\n")).apply()
        loadedAt = 0L
        refresh(ctx.applicationContext, true)
    }

    // ------------------------------------------------------------------ the tile

    /** Puts the icon page and the video pages on the tile. */
    @JvmStatic
    fun build(act: MainActivity, tile: FrameLayout, pkg: String, front: View, size: Char) {
        val v = YtView(act, pkg, front, size)
        tile.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** True when this tile is a YouTube tile showing a video right now. */
    @JvmStatic
    fun hasVideo(tile: View?): Boolean = runCatching { find(tile)?.shownVideo() != null }.getOrDefault(false)

    /** Opens the video shown on the YouTube tile ("play this video" in the tile menu). */
    @JvmStatic
    fun tap(act: MainActivity, tile: View?): Boolean {
        val v = find(tile) ?: return false
        val id = v.shownVideo() ?: return false
        val uri = Uri.parse("https://www.youtube.com/watch?v=$id")
        val i = Intent(Intent.ACTION_VIEW, uri).setPackage(v.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return act.startFrom(i, tile, null) || runCatching {
            act.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        }.getOrDefault(false)
    }

    private fun find(v: View?): YtView? {
        if (v is YtView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    // ------------------------------------------------------------------ the feed

    fun refresh(ctx: Context, force: Boolean) {
        val app = ctx.applicationContext
        if (loading) return
        if (feed.isEmpty() && loadedAt == 0L) readCache(app)
        if (!force && SystemClock.elapsedRealtime() - loadedAt < 30 * 60_000L && loadedAt != 0L) return
        val subs = channels(app)
        loading = true
        Thread {
            val all = ArrayList<Video>()
            val parts = subs.map { ch -> io.submit<List<Video>> { runCatching { readChannel(ch) }.getOrDefault(emptyList()) } }
            for (p in parts) all.addAll(runCatching { p.get(20, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(emptyList()))
            val mine = all.sortedByDescending { it.at }.distinctBy { it.id }.take(12)
            // the top videos right now (Ludwig: no setup), after your own channels' newest
            val top = runCatching { readTrending() }.getOrDefault(emptyList())
            val newest = (mine + top).distinctBy { it.id }.take(24)
            main.post {
                loading = false
                if (newest.isNotEmpty()) {
                    feed = newest
                    loadedAt = SystemClock.elapsedRealtime()
                    writeCache(app, newest)
                }
                notifyViews()
            }
        }.start()
    }

    /**
     * What's popular on YouTube right now, with no account and no key: a public Piped or
     * Invidious mirror first (they follow YouTube's trending list for your country), then
     * YouTube's own "Popular Right Now" playlist feed.
     */
    private fun readTrending(): List<Video> {
        val region = Locale.getDefault().country.ifBlank { "US" }
        for (base in listOf("https://pipedapi.kavin.rocks", "https://api.piped.private.coffee")) {
            val list = runCatching {
                val a = JSONArray(get("$base/trending?region=$region"))
                (0 until a.length()).mapNotNull { i ->
                    val o = a.getJSONObject(i)
                    if (o.optBoolean("isShort")) return@mapNotNull null
                    val id = Regex("v=([\\w-]{11})").find(o.optString("url"))?.groupValues?.get(1) ?: return@mapNotNull null
                    Video(id, o.optString("title"), o.optString("uploaderName"), o.optLong("uploaded", 0L).coerceAtLeast(0L))
                }
            }.getOrNull()
            if (!list.isNullOrEmpty()) return list.take(15)
        }
        for (base in listOf("https://inv.nadeko.net", "https://yewtu.be", "https://invidious.nerdvpn.de")) {
            val list = runCatching {
                val a = JSONArray(get("$base/api/v1/trending?region=$region"))
                (0 until a.length()).mapNotNull { i ->
                    val o = a.getJSONObject(i)
                    val id = o.optString("videoId").takeIf { it.length == 11 } ?: return@mapNotNull null
                    Video(id, o.optString("title"), o.optString("author"), o.optLong("published", 0L) * 1000L)
                }
            }.getOrNull()
            if (!list.isNullOrEmpty()) return list.take(15)
        }
        return runCatching {
            val xml = get("https://www.youtube.com/feeds/videos.xml?playlist_id=PLrEnWoR732-BHrPp_Pm8_VleD68f9s14-")
            xml.split("<entry>").drop(1).mapNotNull { e ->
                val id = Regex("<yt:videoId>([\\w-]{11})</yt:videoId>").find(e)?.groupValues?.get(1) ?: return@mapNotNull null
                val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(e)?.groupValues?.get(1)?.let { unescape(it) } ?: return@mapNotNull null
                val who = Regex("<name>(.*?)</name>").find(e)?.groupValues?.get(1)?.let { unescape(it) } ?: ""
                Video(id, title, who, 0L)
            }.take(15)
        }.getOrDefault(emptyList())
    }

    private fun notifyViews() {
        views.removeAll { it.get() == null }
        views.forEach { it.get()?.onFeed() }
    }

    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }

    private fun readChannel(ch: String): List<Video> {
        val xml = get("https://www.youtube.com/feeds/videos.xml?channel_id=$ch")
        val author = Regex("<author>\\s*<name>(.*?)</name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.let { unescape(it) } ?: ""
        return xml.split("<entry>").drop(1).mapNotNull { e ->
            val id = Regex("<yt:videoId>([\\w-]{11})</yt:videoId>").find(e)?.groupValues?.get(1) ?: return@mapNotNull null
            // no Shorts on the tile
            if (e.contains("/shorts/")) return@mapNotNull null
            val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(e)?.groupValues?.get(1)?.let { unescape(it) } ?: return@mapNotNull null
            val pub = Regex("<published>(.*?)</published>").find(e)?.groupValues?.get(1)
            val at = pub?.let { runCatching { synchronized(iso) { iso.parse(it)?.time } }.getOrNull() } ?: 0L
            Video(id, title, author, at)
        }.take(6)
    }

    private fun unescape(s: String): String = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "yt_feed.json")

    private fun readCache(ctx: Context) {
        runCatching {
            val a = JSONArray(cacheFile(ctx).readText())
            feed = (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Video(o.getString("id"), o.getString("t"), o.optString("c"), o.optLong("at"))
            }
        }
    }

    private fun writeCache(ctx: Context, list: List<Video>) {
        runCatching {
            val a = JSONArray()
            list.forEach { a.put(JSONObject().put("id", it.id).put("t", it.title).put("c", it.channel).put("at", it.at)) }
            cacheFile(ctx).writeText(a.toString())
        }
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("Accept-Language", "en")
        return try {
            c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }

    private fun thumb(id: String, width: Int, done: (Bitmap?) -> Unit) {
        thumbs.get(id)?.let { done(it); return }
        io.execute {
            var b: Bitmap? = null
            for (q in listOf("hq720", "mqdefault")) {
                b = runCatching {
                    val bytes = URL("https://i.ytimg.com/vi/$id/$q.jpg").openStream().use { it.readBytes() }
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    var s = 1
                    while (o.outWidth / (s * 2) >= width) s *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
                }.getOrNull()
                if (b != null) break
            }
            main.post {
                b?.let { thumbs.put(id, it) }
                done(b)
            }
        }
    }

    // ------------------------------------------------------------------ adding channels

    /** A link, an @handle or a channel id: finds the channel id (UC...), off the main thread. */
    fun resolve(text: String): String? {
        Regex("(UC[\\w-]{22})").find(text)?.let { return it.groupValues[1] }
        val t = text.trim()
        val url = Regex("https?://\\S+").find(t)?.value
            ?: if (t.startsWith("@")) "https://www.youtube.com/$t" else if (t.isNotBlank() && !t.contains(' ')) "https://www.youtube.com/@$t" else return null
        val page = runCatching { get(url) }.getOrNull() ?: return null
        for (p in listOf("\"externalId\":\"(UC[\\w-]{22})\"", "<meta itemprop=\"identifier\" content=\"(UC[\\w-]{22})\"",
            "\"channelId\":\"(UC[\\w-]{22})\"", "/channel/(UC[\\w-]{22})")) {
            Regex(p).find(page)?.let { return it.groupValues[1] }
        }
        return null
    }

    /** Adds channels from shared text (links) or a Takeout subscriptions.csv; reports back. */
    fun addFrom(ctx: Context, text: String, done: (String) -> Unit) {
        val app = ctx.applicationContext
        io.execute {
            val ids = LinkedHashSet<String>()
            val csvIds = Regex("(UC[\\w-]{22})").findAll(text).map { it.groupValues[1] }.toList()
            if (csvIds.size > 1) ids.addAll(csvIds) else resolve(text)?.let { ids.add(it) }
            main.post {
                if (ids.isEmpty()) {
                    done("couldn't find a YouTube channel in that")
                    return@post
                }
                val list = channels(app)
                val before = list.size
                list.addAll(ids)
                save(app, list)
                val added = list.distinct().size - before
                done(if (ids.size == 1) (if (added > 0) "channel added to your YouTube tile" else "already on your YouTube tile")
                else "$added channels added to your YouTube tile")
            }
        }
    }

    /** The tile menu's "your subscriptions": add by link or @name, see and remove channels. */
    @JvmStatic
    fun manage(act: MainActivity) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(8), dp(20), dp(8))
        val how = TextView(act)
        how.text = "Paste a channel link or @name. Or in YouTube, share any channel or video to Fenêtres. " +
            "To bring all your subscriptions at once, share subscriptions.csv from Google Takeout to Fenêtres."
        how.setTextColor(0xCCFFFFFF.toInt())
        how.textSize = 14f
        col.addView(how)
        val input = EditText(act)
        input.hint = "youtube.com/@channel or @name"
        input.setSingleLine(true)
        input.setTextColor(Color.WHITE)
        col.addView(input)
        val list = LinearLayout(act)
        list.orientation = LinearLayout.VERTICAL
        val ids = channels(act)
        val names = feed.groupBy { it.channel }.keys
        val count = TextView(act)
        count.text = "${ids.size} channels" + if (names.isNotEmpty()) ": " + names.joinToString(", ") else ""
        count.setTextColor(0x99FFFFFF.toInt())
        count.textSize = 13f
        count.setPadding(0, dp(12), 0, 0)
        list.addView(count)
        col.addView(list)
        val sc = ScrollView(act)
        sc.addView(col)
        AlertDialog.Builder(act)
            .setTitle("your subscriptions")
            .setView(sc)
            .setPositiveButton("add") { _, _ ->
                val t = input.text?.toString().orEmpty()
                if (t.isNotBlank()) addFrom(act, t) { msg -> Toast.makeText(act, msg, Toast.LENGTH_SHORT).show() }
            }
            .setNeutralButton("remove all") { _, _ ->
                save(act, emptyList())
                Toast.makeText(act, "the YouTube tile shows the app icon again", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("close", null)
            .show()
            .also { CardMotion.rise(it.window?.decorView) }
    }

    // ------------------------------------------------------------------ the live tile view

    @SuppressLint("ViewConstructor")
    private class YtView(val act: MainActivity, val pkg: String, val front: View, val size: Char) : FrameLayout(act) {
        // the small round play button on a video page opens that video; the rest of the tile opens the app
        private val playIt: () -> Unit = { if (!act.editMode) tap(act, this) }
        private val holdIt: () -> Boolean = { (parent as? View)?.performLongClick() ?: false }
        private val pages = arrayOf(VideoPage(act, size, playIt, holdIt, accentOf(act)), VideoPage(act, size, playIt, holdIt, accentOf(act)))
        private var flip = 0
        private var shown: View = front
        private var idx = -1 // -1 = the icon, else the video on the tile
        private var nextVid = 0 // the video the next picture turn shows
        private var started = false // the first picture was put up already (a feed refresh then waits its turn)
        private val ticker = Handler(Looper.getMainLooper())
        private val rnd = Random(SystemClock.uptimeMillis())
        private val step = Runnable { advance() }

        init {
            addView(front, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            for (p in pages) {
                p.visibility = View.INVISIBLE
                addView(p, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        }

        fun shownVideo(): String? = if (idx >= 0 && shown !== front) (shown as? VideoPage)?.videoId else null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            views.add(WeakReference(this))
            refresh(act, false)
            onFeed()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            ticker.removeCallbacks(step)
            Wake.cancel(step)
            views.removeAll { it.get() == null || it.get() === this }
        }

        fun onFeed() {
            if (feed.isEmpty()) {
                if (shown !== front) show(-1, false)
                ticker.removeCallbacks(step)
                return
            }
            if (idx >= feed.size) idx = -1
            if (nextVid >= minOf(feed.size, 8)) nextVid = 0
            if (shown === front && !started) {
                // first video right away, so you see the tile is live
                started = true
                show(0, false)
                nextVid = if (feed.size > 1) 1 else 0
            }
            schedule(4000L + rnd.nextLong(4000L))
        }

        private fun schedule(ms: Long) {
            ticker.removeCallbacks(step)
            if (act.resumed) ticker.postDelayed(step, ms) else Wake.park(ticker, step, ms)
        }

        private fun advance() {
            val list = feed
            if (list.isEmpty()) return
            val calm = !act.resumed || act.page != 0 || act.editMode || !isShown || !act.motion || act.sp.getBoolean("still_$pkg", false)
            if (!calm && !FlipGate.take()) {
                // another tile is turning right now: slide a moment later, never together
                schedule(FlipGate.retryMs())
                return
            }
            if (!calm) {
                // Windows Phone live tile: picture, back to the icon, next picture, icon...
                if (idx >= 0) {
                    show(-1, true)
                } else {
                    val n = minOf(list.size, 8)
                    val pick = if (nextVid in 0 until n) nextVid else 0
                    show(pick, true)
                    nextVid = (pick + 1) % n
                }
            }
            schedule(5500L + rnd.nextLong(4500L))
        }

        private fun show(i: Int, animate: Boolean) {
            val list = feed
            val nxt: View = if (i < 0) front else {
                val v = list.getOrNull(i) ?: return
                flip = 1 - flip
                pages[flip].also { it.fill(v, width.coerceAtLeast(320)) }
            }
            val cur = shown
            idx = i
            shown = nxt
            if (nxt === cur) return
            nxt.visibility = View.VISIBLE
            nxt.bringToFront()
            if (!animate || height == 0) {
                cur.visibility = View.INVISIBLE
                nxt.translationY = 0f
                return
            }
            val h = height.toFloat()
            // short, crisp push so two videos never sit half over each other for long
            cur.animate().cancel()
            nxt.animate().cancel()
            nxt.translationY = h
            nxt.animate().translationY(0f).setDuration(420).setInterpolator(DecelerateInterpolator(2.2f)).start()
            cur.animate().translationY(-h).setDuration(420).setInterpolator(DecelerateInterpolator(2.2f))
                .withEndAction { if (shown !== cur) { cur.visibility = View.INVISIBLE; cur.translationY = 0f } }.start()
        }
    }

    /** The accent: the nothing accent in the nothing styles, else the theme accent; white if unknown. */
    private fun accentOf(act: MainActivity): Int =
        runCatching { NothingLook.accentOr(act.accent).takeIf { it != 0 } ?: Color.WHITE }.getOrDefault(Color.WHITE)

    /** One video: the thumbnail fills the tile, title and channel over a soft dark fade. */
    @SuppressLint("ViewConstructor")
    private class VideoPage(ctx: Context, size: Char, onPlay: () -> Unit, onHold: () -> Boolean, accent: Int) : FrameLayout(ctx) {
        var videoId: String? = null
        private val img = ImageView(ctx)
        private val title = TextView(ctx)
        private val sub = TextView(ctx)

        init {
            val d = ctx.resources.displayMetrics.density
            fun dp(v: Int) = (v * d).toInt()
            setBackgroundColor(0xFF000000.toInt())
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            addView(img, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val fade = View(ctx)
            // a deep fade only behind the words: the top of the picture stays clear, the title
            // always reads, even on thumbnails full of their own big text (Ludwig, Dec 18)
            fade.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0x00000000, 0x66000000, 0xB3000000.toInt(), 0xE0000000.toInt())
            )
            addView(fade, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val col = LinearLayout(ctx)
            col.orientation = LinearLayout.VERTICAL
            col.setPadding(dp(10), dp(6), dp(10), dp(7))
            val big = size == 'w' || size == 'l' || size == 'f'
            title.setTextColor(Color.WHITE)
            title.textSize = if (big) 14f else 12f
            title.ellipsize = TextUtils.TruncateAt.END
            title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            title.setShadowLayer(8f, 0f, 1f, 0xFF000000.toInt())
            title.maxLines = 3
            col.addView(title)
            sub.setTextColor(0xCCFFFFFF.toInt())
            sub.textSize = if (big) 12f else 10f
            sub.setSingleLine(true)
            sub.ellipsize = TextUtils.TruncateAt.END
            sub.setShadowLayer(5f, 0f, 1f, 0xCC000000.toInt())
            col.addView(sub)
            addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            if (size == 's') {
                col.visibility = View.GONE
                fade.visibility = View.GONE
            }
            // play button, top right: a solid accent circle with a white glyph and a soft shadow,
            // so it stands out on any thumbnail and is easy to hit (Ludwig, Dec 18: hard to see)
            val bs = dp(if (big) 44 else 34)
            val play = Icon(ctx, Icon.PLAY, 0.28f)
            runCatching {
                val dark = Color.luminance(accent) > 0.6f
                play.setColor(if (dark) Color.BLACK else Color.WHITE)
                play.background = solidDot(accent)
                play.elevation = dp(4).toFloat()
                play.isClickable = true
            }.onFailure { RoundIcon.ring(play) }
            play.contentDescription = "play this video"
            play.setOnClickListener { onPlay() }
            play.setOnLongClickListener { onHold() }
            addView(play, LayoutParams(bs, bs, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) })
            // a bigger touch area than the circle itself, so a near miss still plays
            play.addOnLayoutChangeListener { b, _, _, _, _, _, _, _, _ ->
                runCatching {
                    val r = android.graphics.Rect()
                    b.getHitRect(r)
                    val extra = dp(10)
                    r.inset(-extra, -extra)
                    touchDelegate = android.view.TouchDelegate(r, b)
                }
            }
        }

        /** A filled circle in [c], a little darker while pressed. */
        private fun solidDot(c: Int): android.graphics.drawable.Drawable {
            fun dot(col: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            val pressed = Color.rgb((Color.red(c) * 0.75f).toInt(), (Color.green(c) * 0.75f).toInt(), (Color.blue(c) * 0.75f).toInt())
            return android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), dot(pressed))
                addState(intArrayOf(), dot(c or 0xFF000000.toInt()))
            }
        }

        fun fill(v: Video, width: Int) {
            videoId = v.id
            title.text = v.title
            TextFit.lines(title, 3) // the whole title, never "..." (Ludwig)
            sub.text = listOf(v.channel, ago(v.at)).filter { it.isNotBlank() }.joinToString(" · ")
            img.setImageBitmap(null)
            val want = v.id
            thumb(v.id, width) { b -> if (videoId == want) img.setImageBitmap(b) }
        }

        private fun ago(at: Long): String {
            if (at <= 0L) return ""
            val m = (System.currentTimeMillis() - at) / 60_000L
            return when {
                m < 60 -> "${m.coerceAtLeast(1)}m"
                m < 60 * 24 -> "${m / 60}h"
                else -> "${m / (60 * 24)}d"
            }
        }
    }
}

/** "Share to Fenêtres": a channel or video link from YouTube, or Takeout's subscriptions.csv. */
class YtShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        var text = i?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        @Suppress("DEPRECATION")
        val stream = i?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (stream != null) {
            text += "\n" + runCatching {
                contentResolver.openInputStream(stream)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull().orEmpty()
        }
        if (text.isBlank()) {
            finish()
            return
        }
        Toast.makeText(this, "adding to your YouTube tile…", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        YtSubs.addFrom(app, text) { msg -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
        finish()
    }
}
