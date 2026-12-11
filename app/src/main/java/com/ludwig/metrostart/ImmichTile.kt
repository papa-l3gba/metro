package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.text.InputType
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * The Immich tile is a live photo tile, like the gallery (photos) tile: a picture fills the tile,
 * drifts slowly across it, and the next one slides up on the tile's own random timing.
 *
 * Pictures come from your Immich server when it is connected in Settings (address + API key,
 * kept in the "secret" prefs, never in backups or in the APK). Without a server, the tile shows
 * the phone's own photos, the same camera roll Immich shows and backs up. With neither (no
 * server, no photo access) it stays a normal icon tile. Any failure falls back to the icon.
 */
object ImmichTile {

    private const val SECRET = "secret"
    private const val K_URL = "immich_url"
    private const val K_KEY = "immich_key"
    private const val REFRESH_MS = 30 * 60_000L

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Server asset ids, or "local:<id>" MediaStore ids, to pick pictures from. */
    @Volatile private var ids: List<String> = emptyList()
    private var loadedAt = 0L
    private var loading = false
    private val views = ArrayList<WeakReference<PhotoView>>()

    @JvmStatic
    fun trim() = cache.evictAll()

    /** The Immich app (or a build of it), by package or by name. */
    @JvmStatic
    fun isImmich(pkg: String?, label: String?): Boolean {
        val p = pkg?.lowercase(Locale.ROOT).orEmpty()
        return p.startsWith("app.alextran.immich") || p.contains("immich") ||
            label?.trim()?.equals("immich", true) == true
    }

    private fun prefs(c: Context) = c.getSharedPreferences(SECRET, Context.MODE_PRIVATE)

    @JvmStatic
    fun url(c: Context): String = runCatching { prefs(c).getString(K_URL, null) }.getOrNull().orEmpty()

    private fun key(c: Context): String = runCatching { prefs(c).getString(K_KEY, null) }.getOrNull().orEmpty()

    @JvmStatic
    fun configured(c: Context): Boolean = url(c).isNotBlank() && key(c).isNotBlank()

    private fun base(c: Context): String {
        var u = url(c).trim().trimEnd('/')
        if (u.isNotEmpty() && !u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        if (u.endsWith("/api")) u = u.removeSuffix("/api")
        return u
    }

    // ------------------------------------------------------------------ the tile

    /** Puts the icon page and two photo pages on the tile. */
    @JvmStatic
    fun build(act: MainActivity, tile: FrameLayout, pinKey: String, front: View, size: Char) {
        runCatching {
            val v = PhotoView(act, pinKey, front, size)
            tile.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }.onFailure {
            // never lose the tile: the icon goes back on it as a plain tile
            if (front.parent == null) runCatching { tile.addView(front) }
        }
    }

    private fun refresh(act: MainActivity, force: Boolean) {
        if (loading) return
        val fresh = loadedAt != 0L && SystemClock.elapsedRealtime() - loadedAt < REFRESH_MS
        if (!force && fresh && ids.isNotEmpty()) return
        val app = act.applicationContext
        val local = act.hasPhotoAccess()
        loading = true
        io.execute {
            var list: List<String> = emptyList()
            if (configured(app)) list = runCatching { serverIds(app) }.getOrDefault(emptyList())
            if (list.isEmpty() && local) list = runCatching { localIds(app) }.getOrDefault(emptyList())
            main.post {
                loading = false
                loadedAt = SystemClock.elapsedRealtime()
                ids = list
                views.removeAll { it.get() == null }
                for (w in views.toList()) w.get()?.let { v -> runCatching { v.onIds() } }
            }
        }
    }

    private fun serverIds(c: Context): List<String> {
        val b = base(c)
        if (b.isEmpty()) return emptyList()
        // newer servers: POST /api/search/random; older ones: GET /api/assets/random
        val body = JSONObject().put("size", 80).put("type", "IMAGE").put("withDeleted", false).toString()
        val text = runCatching { http(c, "$b/api/search/random", body) }.getOrNull()
            ?: runCatching { http(c, "$b/api/assets/random?count=80", null) }.getOrNull()
            ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type", "IMAGE") != "IMAGE") continue
            if (o.optBoolean("isTrashed", false) || o.optBoolean("isArchived", false)) continue
            val id = o.optString("id")
            if (id.isNotBlank()) out.add(id)
        }
        return out
    }

    private fun localIds(c: Context): List<String> {
        val out = ArrayList<String>()
        c.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
            null, null, MediaStore.Images.Media.DATE_ADDED + " DESC"
        )?.use { cur -> while (cur.moveToNext() && out.size < 400) out.add("local:" + cur.getLong(0)) }
        return out
    }

    private fun http(c: Context, url: String, post: String?): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000
        con.readTimeout = 15_000
        con.setRequestProperty("x-api-key", key(c))
        con.setRequestProperty("Accept", "application/json")
        return try {
            if (post != null) {
                con.requestMethod = "POST"
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.outputStream.use { it.write(post.toByteArray(Charsets.UTF_8)) }
            }
            if (con.responseCode !in 200..299) throw IllegalStateException("http ${con.responseCode}")
            con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            con.disconnect()
        }
    }

    /** Loads one picture off the main thread, sized for the tile; null when it can't be read. */
    private fun picture(c: Context, id: String, w: Int, h: Int, done: (Bitmap?) -> Unit) {
        cache.get(id)?.let { done(it); return }
        io.execute {
            val b = runCatching {
                if (id.startsWith("local:")) {
                    val u = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.removePrefix("local:").toLong())
                    if (Build.VERSION.SDK_INT >= 29) c.contentResolver.loadThumbnail(u, Size(w, h), null)
                    else c.contentResolver.openInputStream(u)?.use {
                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 })
                    }
                } else {
                    val con = URL("${base(c)}/api/assets/$id/thumbnail?size=preview").openConnection() as HttpURLConnection
                    con.connectTimeout = 10_000
                    con.readTimeout = 15_000
                    con.setRequestProperty("x-api-key", key(c))
                    val bytes = try {
                        if (con.responseCode !in 200..299) null else con.inputStream.use { it.readBytes() }
                    } finally {
                        con.disconnect()
                    }
                    bytes?.let { decode(it, maxOf(w, h)) }
                }
            }.getOrNull()
            main.post {
                b?.let { cache.put(id, it) }
                done(b)
            }
        }
    }

    private fun decode(bytes: ByteArray, want: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (minOf(o.outWidth, o.outHeight) / (s * 2) >= want) s *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    // ------------------------------------------------------------------ settings

    /** Settings line under "home assistant". */
    @JvmStatic
    fun status(act: MainActivity): String = when {
        configured(act) -> "connected to ${url(act)}. tap to change"
        act.hasPhotoAccess() -> "the Immich tile shows your phone's photos. tap to show your server's"
        else -> "photos on the Immich tile. tap to connect your server"
    }

    /** Server address + API key, the same card as Home Assistant. */
    @JvmStatic
    fun setup(act: MainActivity) {
        val dlg = act.newOverlay()
        fun dp(v: Int) = act.dp(v.toFloat())
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(28), dp(16), dp(28), dp(16))
        col.isClickable = true
        col.addView(TextView(act).apply {
            text = "IMMICH"
            setTextColor(MainActivity.DIM_TEXT)
            textSize = 14f
        })
        col.addView(TextView(act).apply {
            text = "photos on the tile"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, dp(4), 0, dp(10))
        })
        fun field(hint: String, pass: Boolean): EditText = EditText(act).apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                (if (pass) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
            this.hint = hint
            setHintTextColor(MainActivity.DIM_TEXT)
            setTextColor(Color.WHITE)
            textSize = 17f
            setSingleLine(true)
            setBackgroundColor(MainActivity.CHROME)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val address = field("https://photos.example.com", false).apply { setText(url(act)) }
        col.addView(address)
        val apiKey = field(if (key(act).isEmpty()) "API key" else "key saved. paste a new one to replace it", true)
        col.addView(apiKey, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        col.addView(TextView(act).apply {
            text = "save"
            setTextColor(Color.WHITE)
            textSize = 20f
            gravity = Gravity.CENTER
            setBackgroundColor(act.accent)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener {
                dlg.dismiss()
                val u = address.text?.toString()?.trim().orEmpty()
                val k = apiKey.text?.toString()?.trim().orEmpty()
                val e = prefs(act).edit().putString(K_URL, u)
                if (k.isNotEmpty()) e.putString(K_KEY, k)
                e.apply()
                loadedAt = 0L
                cache.evictAll()
                refresh(act, true)
                act.refreshSettings()
                Toast.makeText(act, if (configured(act)) "saved. the Immich tile shows your server's photos"
                    else "add both the address and the key", Toast.LENGTH_LONG).show()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        col.addView(TextView(act).apply {
            text = "make the key in Immich: account settings > API keys. it stays on this device and never goes in backups. " +
                "without a server the tile shows your phone's photos."
            setTextColor(MainActivity.DIM_TEXT)
            textSize = 13f
            setPadding(0, dp(8), 0, 0)
        })
        if (configured(act)) {
            col.addView(TextView(act).apply {
                text = "disconnect"
                setTextColor(Color.WHITE)
                textSize = 16f
                setPadding(0, dp(14), 0, 0)
                setOnClickListener {
                    dlg.dismiss()
                    prefs(act).edit().remove(K_URL).remove(K_KEY).apply()
                    loadedAt = 0L
                    cache.evictAll()
                    refresh(act, true)
                    act.refreshSettings()
                }
            })
        }
        if (!act.hasPhotoAccess()) {
            col.addView(TextView(act).apply {
                text = "use my phone's photos"
                setTextColor(Color.WHITE)
                textSize = 16f
                setPadding(0, dp(14), 0, 0)
                setOnClickListener {
                    dlg.dismiss()
                    // its own request code: the gallery tile's grant would also pin a photos tile
                    val perm = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES
                        else android.Manifest.permission.READ_EXTERNAL_STORAGE
                    runCatching { act.requestPermissions(arrayOf(perm), 41) }
                    loadedAt = 0L
                }
            })
        }
        act.showOverlay(dlg, col)
    }

    // ------------------------------------------------------------------ the live tile view

    @SuppressLint("ViewConstructor")
    private class PhotoView(val act: MainActivity, val pinKey: String, val front: View, size: Char) : FrameLayout(act) {
        private val pages = arrayOf(Page(act, size), Page(act, size))
        private var flip = 0
        private var shown: View = front
        private var lastId: String? = null
        private val ticker = Handler(Looper.getMainLooper())
        private val rnd = Random(SystemClock.uptimeMillis() xor pinKey.hashCode().toLong())
        private val step = Runnable { advance() }

        init {
            addView(front, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            for (p in pages) {
                p.visibility = View.INVISIBLE
                addView(p, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            views.add(WeakReference(this))
            refresh(act, false)
            onIds()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            ticker.removeCallbacks(step)
            Wake.cancel(step)
            views.removeAll { it.get() == null || it.get() === this }
        }

        fun onIds() {
            if (ids.isEmpty()) {
                if (shown !== front) showView(front, false)
                // look again now and then (photo access given, server back online)
                schedule(60_000L)
                return
            }
            // first picture right away, like the gallery tile: the icon only shows until it arrives
            if (shown === front) next(false)
            schedule(gap())
        }

        private fun gap(): Long {
            val g = act.slideGap().toLong().coerceAtLeast(1000L)
            return g + rnd.nextLong((g / 2).coerceAtLeast(500L))
        }

        private fun schedule(ms: Long) {
            ticker.removeCallbacks(step)
            if (act.resumed) ticker.postDelayed(step, ms) else Wake.park(ticker, step, ms)
        }

        private fun advance() {
            val calm = !act.resumed || act.page != 0 || act.editMode || !isShown || !act.motion ||
                act.sp?.getBoolean("still_$pinKey", false) == true
            if (ids.isEmpty()) {
                refresh(act, true)
                schedule(60_000L)
                return
            }
            if (!calm) next(true)
            if (loadedAt != 0L && SystemClock.elapsedRealtime() - loadedAt > REFRESH_MS) refresh(act, false)
            schedule(gap())
        }

        private fun next(animate: Boolean) {
            val list = ids
            if (list.isEmpty()) return
            var id = list[rnd.nextInt(list.size)]
            if (id == lastId && list.size > 1) id = list[(list.indexOf(id) + 1) % list.size]
            val w = width.coerceAtLeast(256)
            val h = height.coerceAtLeast(256)
            picture(act, id, w, h) { b ->
                if (b == null || !isAttachedToWindow) return@picture
                lastId = id
                flip = 1 - flip
                val p = pages[flip]
                p.img.setImageBitmap(b)
                WpMotion.panPhoto(p.img) // the same slow drift as the gallery tile
                showView(p, animate && shown !== front)
            }
        }

        /** The gallery tile's slide: the next picture pushes the current one up, calm WP pace. */
        private fun showView(nxt: View, animate: Boolean) {
            val cur = shown
            shown = nxt
            if (nxt === cur) return
            nxt.visibility = View.VISIBLE
            nxt.bringToFront()
            if (!animate || height == 0) {
                cur.visibility = View.INVISIBLE
                cur.translationY = 0f
                nxt.translationY = 0f
                return
            }
            val h = height.toFloat()
            val ms = if (act.slideSec <= 3) 900L else 1200L
            cur.animate().cancel()
            nxt.animate().cancel()
            nxt.translationY = h
            nxt.animate().translationY(0f).setDuration(ms).setInterpolator(DecelerateInterpolator(2.2f)).start()
            cur.animate().translationY(-h).setDuration(ms).setInterpolator(DecelerateInterpolator(2.2f))
                .withEndAction { if (shown !== cur) { cur.visibility = View.INVISIBLE; cur.translationY = 0f } }.start()
        }
    }

    /** One picture filling the tile, with the app's name in the corner like the photos tile. */
    @SuppressLint("ViewConstructor")
    private class Page(ctx: Context, size: Char) : FrameLayout(ctx) {
        val img = ImageView(ctx)

        init {
            val d = ctx.resources.displayMetrics.density
            setBackgroundColor(0xFF000000.toInt())
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            addView(img, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            if (size != 's') {
                val lbl = TextView(ctx)
                lbl.text = "Immich"
                lbl.setTextColor(Color.WHITE)
                lbl.textSize = 12f
                lbl.setSingleLine(true)
                lbl.setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
                lbl.setPadding((8 * d).toInt(), 0, (6 * d).toInt(), (6 * d).toInt())
                addView(lbl, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
            }
        }
    }
}
