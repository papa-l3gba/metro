package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

/**
 * The Windows Phone music player page, opened by tapping the music tile (Ludwig, Dec 10):
 * the player's name as a big light header, NOW PLAYING, song and "by artist", the square cover
 * with shuffle / repeat / queue beside it, a thin progress line with elapsed and remaining time,
 * "Up next", and three round outline buttons. Swipe the cover sideways to skip.
 * Works with any player through its media session; "open <app>" jumps into the app itself.
 */
object MusicPage {

    private val main = Handler(Looper.getMainLooper())
    private var ui: Ui? = null

    private class Ui(
        val act: MainActivity,
        val dlg: Dialog,
        val header: TextView,
        val title: TextView,
        val artist: TextView,
        val art: ImageView,
        val note: Icon,
        val seek: SeekLine,
        val elapsed: TextView,
        val remain: TextView,
        val upNextBox: LinearLayout,
        val upNext: TextView,
        val play: Icon,
        val shuffle: Glyph,
        val repeat: Glyph,
        val queueList: LinearLayout,
        val open: TextView,
    ) {
        var shownArt: Bitmap? = null
        var lastPlaying: Boolean? = null
    }

    private val tick = object : Runnable {
        override fun run() {
            val u = ui ?: return
            progress(u)
            main.postDelayed(this, 500)
        }
    }

    @JvmStatic
    fun show(act: MainActivity) {
        ui?.dlg?.dismiss()
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        val scroll = ScrollView(act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(18), dp(18), dp(12), dp(28))
        scroll.addView(col)

        // big light header that runs off the right edge, like a WP panorama title
        val header = text(act, "music", 66f, "sans-serif-light")
        header.setSingleLine(true)
        header.setHorizontallyScrolling(true)
        header.ellipsize = null
        header.includeFontPadding = false
        col.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val label = text(act, "NOW PLAYING", 15f, "sans-serif-medium")
        label.letterSpacing = 0.04f
        label.setPadding(dp(6), dp(8), 0, dp(14))
        col.addView(label)

        val title = text(act, "", 16f, "sans-serif-medium")
        title.includeFontPadding = false
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(dp(6), 0, 0, dp(2))
        col.addView(title)
        val artist = text(act, "", 16f, "sans-serif-light")
        artist.includeFontPadding = false
        artist.setSingleLine(true)
        artist.ellipsize = TextUtils.TruncateAt.END
        artist.alpha = 0.85f
        artist.setPadding(dp(6), 0, 0, dp(10))
        col.addView(artist)

        // cover, with shuffle / repeat on top of a side column and the queue at its foot
        val screenW = act.resources.displayMetrics.widthPixels
        val side = dp(44)
        // big cover again (Ludwig), sharp thanks to the full size picture loaded below
        val indent = dp(4)
        val artSize = (screenW - dp(30) - indent - side - dp(8)).coerceAtMost(dp(460))
        val row = LinearLayout(act)
        row.setPadding(indent, 0, 0, 0)
        val coverBox = FrameLayout(act)
        coverBox.setBackgroundColor(0xFF1E1E1E.toInt())
        val art = ImageView(act)
        art.scaleType = ImageView.ScaleType.CENTER_CROP
        coverBox.addView(art, FrameLayout.LayoutParams(artSize, artSize))
        val note = Icon(act, Icon.NOTE, 0f)
        note.alpha = 0.5f
        coverBox.addView(note, FrameLayout.LayoutParams(artSize / 3, artSize / 3, Gravity.CENTER))
        row.addView(coverBox, LinearLayout.LayoutParams(artSize, artSize))

        val sideCol = LinearLayout(act)
        sideCol.orientation = LinearLayout.VERTICAL
        sideCol.gravity = Gravity.CENTER_HORIZONTAL
        val shuffle = Glyph(act, Glyph.SHUFFLE)
        val repeat = Glyph(act, Glyph.REPEAT)
        val queue = Glyph(act, Glyph.QUEUE)
        sideCol.addView(shuffle, LinearLayout.LayoutParams(dp(34), dp(34)))
        val gapLp = LinearLayout.LayoutParams(dp(34), dp(34))
        gapLp.topMargin = dp(18)
        sideCol.addView(repeat, gapLp)
        sideCol.addView(View(act), LinearLayout.LayoutParams(1, 0, 1f))
        sideCol.addView(queue, LinearLayout.LayoutParams(dp(34), dp(34)))
        val sideLp = LinearLayout.LayoutParams(side, artSize)
        sideLp.leftMargin = dp(8)
        row.addView(sideCol, sideLp)
        col.addView(row)

        // thin progress line, elapsed under its start, time left under its end
        val seek = SeekLine(act)
        val seekLp = LinearLayout.LayoutParams(indent + artSize, dp(24))
        seekLp.topMargin = dp(6)
        col.addView(seek, seekLp)
        val times = LinearLayout(act)
        times.setPadding(indent, 0, 0, 0)
        val elapsed = text(act, "0:00", 13f, "sans-serif")
        elapsed.alpha = 0.85f
        val remain = text(act, "", 13f, "sans-serif")
        remain.alpha = 0.85f
        remain.gravity = Gravity.END
        times.addView(elapsed, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        times.addView(remain, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(times, LinearLayout.LayoutParams(indent + artSize, ViewGroup.LayoutParams.WRAP_CONTENT))

        val upNextBox = LinearLayout(act)
        upNextBox.orientation = LinearLayout.VERTICAL
        upNextBox.setPadding(indent, dp(8), 0, 0)
        upNextBox.addView(text(act, "Up next:", 15f, "sans-serif-light"))
        val upNext = text(act, "", 16f, "sans-serif-medium")
        upNext.setSingleLine(true)
        upNext.ellipsize = TextUtils.TruncateAt.END
        upNextBox.addView(upNext)
        col.addView(upNextBox)

        // the three round Windows Phone buttons
        val btns = LinearLayout(act)
        btns.gravity = Gravity.CENTER_VERTICAL
        btns.setPadding(indent, dp(18), 0, dp(6))
        val bs = dp(62)
        val prev = Icon(act, Icon.PREV, RoundIcon.PAD)
        val play = Icon(act, Icon.PLAY, RoundIcon.PAD)
        val next = Icon(act, Icon.NEXT, RoundIcon.PAD)
        val bGap = ((artSize + dp(8) - 3 * bs) / 2).coerceIn(dp(12), dp(60))
        for ((i, b) in listOf(prev, play, next).withIndex()) {
            RoundIcon.ring(b)
            val lp = LinearLayout.LayoutParams(bs, bs)
            if (i > 0) lp.leftMargin = bGap
            btns.addView(b, lp)
        }
        col.addView(btns)
        MusicExtras.addTo(act, col, indent, indent + artSize + dp(8) + side) // volume slider + sleep timer

        val queueList = LinearLayout(act)
        queueList.orientation = LinearLayout.VERTICAL
        queueList.visibility = View.GONE
        col.addView(queueList)

        val open = text(act, "open player", 18f, "sans-serif")
        open.setTextColor(NothingLook.textAccentOr(act.accent)) // nothing style: red
        open.setPadding(indent, dp(22), 0, dp(10))
        col.addView(open)

        val u = Ui(
            act, dlg, header, title, artist, art, note, seek, elapsed, remain,
            upNextBox, upNext, play, shuffle, repeat, queueList, open,
        )

        fun after() = main.postDelayed({ refresh() }, 250)
        prev.setOnClickListener { act.np.prev(); after() }
        play.setOnClickListener { act.np.playPause(); after() }
        next.setOnClickListener { act.np.next(); after() }
        shuffle.setOnClickListener { toggleShuffle(u); after() }
        repeat.setOnClickListener { cycleRepeat(u); after() }
        queue.setOnClickListener { toggleQueue(u) }
        open.setOnClickListener {
            dlg.dismiss()
            act.openPlayer()
        }
        seek.onSeek = { frac ->
            val dur = act.np.duration()
            if (dur > 0 && act.np.canSeek()) {
                act.np.seekTo((dur * frac).toLong())
                after()
            }
        }
        swipeToSkip(u, coverBox)

        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.setOnDismissListener {
            if (ui === u) ui = null
            main.removeCallbacks(tick)
        }
        ui = u
        act.ensureLastLoaded()
        refresh()
        dlg.show()
        CardMotion.rise(scroll)
        main.removeCallbacks(tick)
        main.post(tick)
    }

    /** Called whenever the song or play state changes (from MainActivity.updateMusic). */
    @JvmStatic
    fun refresh() {
        val u = ui ?: return
        val act = u.act
        val np = act.np
        val idle = !np.hasSession() || np.title() == null
        val pkg = np.pkg() ?: act.sp.getString("lastPlayer", null)
        val app = act.appName(pkg).lowercase(Locale.getDefault())
        u.header.text = app.ifEmpty { "music" }
        u.open.text = if (app.isEmpty()) "open player" else "open $app"

        if (idle) {
            u.title.text = act.sp.getString("lastTitle", null) ?: "nothing playing"
            val a = act.sp.getString("lastArtist", null).orEmpty()
            u.artist.text = if (a.isEmpty()) "" else "by $a"
        } else {
            u.title.text = np.title()
            val a = np.artist().orEmpty()
            u.artist.text = if (a.isEmpty()) "" else "by $a"
        }

        // cover: the real one, else the last song's (never a black square)
        var art: Bitmap? = if (idle) null else np.art()
        if (art != null && (act.isPlaceholderArt(art) || MainActivity.isBlankArt(art))) art = null
        if (art == null) art = if (idle) act.lastArt else act.coverBmp ?: act.lastArt // the card's picture (never another player's old cover)
        // the session's cover is often small: use the player's full size picture when it shares one
        if (!idle) {
            val big = sharpCover(u, np.controller())
            if (big != null && (art == null || big.width > art.width)) art = big
        }
        if (art !== u.shownArt) {
            u.shownArt = art
            CoverFade.swap(u.art, art) // song change or sharper cover: cross-fade
        }
        u.note.visibility = if (art == null) View.VISIBLE else View.GONE

        val playing = np.isPlaying()
        u.play.setType(if (playing) Icon.PAUSE else Icon.PLAY)
        if (u.lastPlaying != null && u.lastPlaying != playing) {
            u.play.scaleX = 0.8f
            u.play.scaleY = 0.8f
            u.play.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        u.lastPlaying = playing

        val c = np.controller()
        val nextItem = upNext(c)
        u.upNextBox.visibility = if (nextItem == null) View.GONE else View.VISIBLE
        u.upNext.text = nextItem.orEmpty()
        val canQueue = !c?.queue.isNullOrEmpty()
        u.queueListVisible(canQueue)
        val modesOk = c != null
        u.shuffle.alpha = if (!modesOk) 0.25f else 1f
        u.repeat.alpha = if (!modesOk) 0.25f else 1f
        u.shuffle.on = act.sp.getBoolean("shuf_$pkg", false)
        u.repeat.mode = act.sp.getInt("rep_$pkg", 0)
        if (u.queueList.visibility == View.VISIBLE) fillQueue(u)
        progress(u)
    }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var bigUri: String? = null
    private var bigArt: Bitmap? = null
    private var bigLoading: String? = null

    /**
     * The sharpest cover we can find for the playing song (null until ready), loaded once per song:
     * the player's own full size picture (ART_URI, asked at 1000px for Deezer style links), else the
     * same album's 1000px artwork from the iTunes catalogue when the artist matches.
     * Android shrinks the session's cover bitmap, which is why it looked soft when shown big.
     */
    private fun sharpCover(u: Ui, c: MediaController?): Bitmap? {
        val m = c?.metadata ?: return null
        val title = m.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val artist = m.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
            ?: m.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val album = m.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val key = "$title\t$artist\t$album"
        if (key == bigUri) return bigArt
        if (key == bigLoading) return null
        bigLoading = key
        val uri = listOf(
            android.media.MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            android.media.MediaMetadata.METADATA_KEY_ART_URI,
            android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
        ).firstNotNullOfOrNull { k -> m.getString(k)?.takeIf { it.isNotBlank() } }
        val res = u.act.contentResolver
        val small = u.act.np.art()?.width ?: 0
        io.execute {
            var best: Bitmap? = null
            if (uri != null) best = load(res, upsize(uri))
            if (best == null && uri != null) best = load(res, uri)
            if ((best?.width ?: small) < 900 && artist.isNotEmpty()) {
                val web = itunesCover(artist, album.ifEmpty { title })?.let { load(res, it) }
                if (web != null && web.width > (best?.width ?: small)) best = web
            }
            val ok = best?.takeIf { !NowPlaying.isPlaceholder(it) && !MainActivity.isBlankArt(it) }
            main.post {
                if (bigLoading == key) bigLoading = null
                bigUri = key
                bigArt = ok
                if (ok != null) refresh()
            }
        }
        return null
    }

    /** Deezer and similar CDNs put the size in the link: ask for 1000px. */
    private fun upsize(uri: String): String =
        if (uri.contains("dzcdn.net")) uri.replace(Regex("/\\d{2,4}x\\d{2,4}-"), "/1000x1000-") else uri

    private fun load(res: android.content.ContentResolver, uri: String): Bitmap? = runCatching {
        val parsed = android.net.Uri.parse(uri)
        val stream = when (parsed.scheme) {
            "http", "https" -> java.net.URL(uri).openConnection().apply {
                connectTimeout = 6000
                readTimeout = 8000
            }.getInputStream()
            else -> res.openInputStream(parsed)
        }
        stream?.use { android.graphics.BitmapFactory.decodeStream(it) }
    }.getOrNull()

    /** 1000px album artwork from the iTunes search API (no key), only when the artist matches. */
    private fun itunesCover(artist: String, album: String): String? = runCatching {
        val term = java.net.URLEncoder.encode("$artist $album", "UTF-8")
        val url = "https://itunes.apple.com/search?media=music&entity=album&limit=5&term=$term"
        val body = java.net.URL(url).openConnection().apply {
            connectTimeout = 6000
            readTimeout = 8000
        }.getInputStream().use { it.bufferedReader().readText() }
        val arr = org.json.JSONObject(body).optJSONArray("results") ?: return@runCatching null
        val want = norm(artist)
        (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { r ->
            val a = norm(r.optString("artistName"))
            a.isNotEmpty() && (a.contains(want) || want.contains(a))
        }?.optString("artworkUrl100")?.takeIf { it.isNotEmpty() }?.replace("100x100", "1000x1000")
    }.getOrNull()

    private fun norm(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun Ui.queueListVisible(can: Boolean) {
        if (!can) queueList.visibility = View.GONE
    }

    private fun progress(u: Ui) {
        val np = u.act.np
        val dur = np.duration()
        val pos = np.position()
        if (dur <= 0 || pos < 0) {
            u.seek.frac = 0f
            u.elapsed.text = if (pos >= 0) time(pos) else ""
            u.remain.text = ""
            u.seek.enabledSeek = false
            return
        }
        u.seek.enabledSeek = np.canSeek()
        if (!u.seek.dragging) u.seek.frac = (pos.toFloat() / dur).coerceIn(0f, 1f)
        u.elapsed.text = time(pos)
        u.remain.text = "-" + time((dur - pos).coerceAtLeast(0))
    }

    private fun time(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s / 60) % 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.ROOT, "%d:%02d", m, sec)
    }

    /** The song after the current one in the player's queue, as "title by artist". */
    private fun upNext(c: MediaController?): String? {
        val q = c?.queue ?: return null
        if (q.isEmpty()) return null
        val active = c.playbackState?.activeQueueItemId ?: return null
        val i = q.indexOfFirst { it.queueId == active }
        if (i < 0 || i + 1 >= q.size) return null
        val d = q[i + 1].description
        val t = d.title?.toString() ?: return null
        val a = d.subtitle?.toString()
        return if (a.isNullOrEmpty()) t else "$t by $a"
    }

    private fun toggleQueue(u: Ui) {
        if (u.queueList.visibility == View.VISIBLE) {
            u.queueList.visibility = View.GONE
            return
        }
        val q = u.act.np.controller()?.queue
        if (q.isNullOrEmpty()) {
            android.widget.Toast.makeText(u.act, "this player doesn't share its queue", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        fillQueue(u)
        u.queueList.visibility = View.VISIBLE
        CardMotion.rise(u.queueList)
    }

    private fun fillQueue(u: Ui) {
        val act = u.act
        val d = act.density
        val c = act.np.controller() ?: return
        val q = c.queue ?: return
        val active = c.playbackState?.activeQueueItemId ?: -1L
        u.queueList.removeAllViews()
        val head = text(act, "QUEUE", 15f, "sans-serif-medium")
        head.letterSpacing = 0.04f
        head.setPadding((4 * d).toInt(), (22 * d).toInt(), 0, (6 * d).toInt())
        u.queueList.addView(head)
        val start = q.indexOfFirst { it.queueId == active }.coerceAtLeast(0)
        for (item in q.drop(start).take(30)) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding((4 * d).toInt(), (8 * d).toInt(), 0, (8 * d).toInt())
            val t = text(act, item.description.title?.toString().orEmpty(), 17f, "sans-serif-light")
            t.setSingleLine(true)
            t.ellipsize = TextUtils.TruncateAt.END
            if (item.queueId == active) t.setTextColor(NothingLook.textAccentOr(act.accent))
            row.addView(t)
            val sub = item.description.subtitle?.toString()
            if (!sub.isNullOrEmpty()) {
                val s = text(act, sub, 13f, "sans-serif")
                s.alpha = 0.6f
                s.setSingleLine(true)
                s.ellipsize = TextUtils.TruncateAt.END
                row.addView(s)
            }
            val id = item.queueId
            row.setOnClickListener {
                act.np.controller()?.transportControls?.skipToQueueItem(id)
                main.postDelayed({ refresh() }, 300)
            }
            u.queueList.addView(row)
        }
    }

    // ---- shuffle / repeat: the player's own buttons when it offers them, else the standard ones

    private const val COMPAT = "android.support.v4.media.session.action."

    private fun custom(c: MediaController, word: String): PlaybackState.CustomAction? =
        c.playbackState?.customActions?.firstOrNull {
            it.action.contains(word, true) || it.name.toString().contains(word, true)
        }

    private fun toggleShuffle(u: Ui) {
        val c = u.act.np.controller() ?: return
        val key = "shuf_" + c.packageName
        val on = !u.act.sp.getBoolean(key, false)
        u.act.sp.edit().putBoolean(key, on).apply()
        val ca = custom(c, "shuffle")
        if (ca != null) {
            c.transportControls.sendCustomAction(ca, null)
        } else {
            val b = Bundle()
            b.putInt(COMPAT + "ARGUMENT_SHUFFLE_MODE", if (on) 1 else 0)
            c.transportControls.sendCustomAction(COMPAT + "SET_SHUFFLE_MODE", b)
        }
        u.shuffle.on = on
    }

    /** off → all → one → off, like the WP repeat button. */
    private fun cycleRepeat(u: Ui) {
        val c = u.act.np.controller() ?: return
        val key = "rep_" + c.packageName
        val mode = (u.act.sp.getInt(key, 0) + 1) % 3 // 0 off, 1 all, 2 one
        u.act.sp.edit().putInt(key, mode).apply()
        val ca = custom(c, "repeat")
        if (ca != null) {
            c.transportControls.sendCustomAction(ca, null)
        } else {
            // compat values: NONE 0, ONE 1, ALL 2
            val compat = when (mode) { 1 -> 2; 2 -> 1; else -> 0 }
            val b = Bundle()
            b.putInt(COMPAT + "ARGUMENT_REPEAT_MODE", compat)
            c.transportControls.sendCustomAction(COMPAT + "SET_REPEAT_MODE", b)
        }
        u.repeat.mode = mode
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun swipeToSkip(u: Ui, cover: View) {
        var downX = 0f
        var downY = 0f
        val slop = 60 * u.act.density
        cover.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    if (abs(dx) > abs(e.rawY - downY)) {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.translationX = dx * 0.4f
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = e.rawX - downX
                    if (e.actionMasked == MotionEvent.ACTION_UP && abs(dx) > slop && abs(dx) > abs(e.rawY - downY)) {
                        if (dx < 0) u.act.np.next() else u.act.np.prev()
                        main.postDelayed({ refresh() }, 300)
                    }
                    v.animate().translationX(0f).setDuration(160).start()
                    true
                }
                else -> false
            }
        }
    }

    private fun text(ctx: Context, s: String, sp: Float, face: String): TextView {
        val t = TextView(ctx)
        t.text = s
        t.textSize = sp
        t.setTextColor(Color.WHITE)
        t.typeface = Typeface.create(face, Typeface.NORMAL)
        return t
    }

    /** Thin WP progress line with a round thumb; drag to seek when the player allows it. */
    private class SeekLine(ctx: Context) : View(ctx) {
        var frac = 0f
            set(v) {
                field = v
                invalidate()
            }
        var enabledSeek = false
        var dragging = false
        var onSeek: ((Float) -> Unit)? = null
        private val d = ctx.resources.displayMetrics.density
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF; strokeWidth = 2 * d }
        private val done = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 2 * d }
        private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val r get() = 6 * d

        override fun onDraw(c: Canvas) {
            val y = height / 2f
            val l = r
            val w = width - 2 * r
            val x = l + w * frac
            c.drawLine(l, y, l + w, y, track)
            done.color = NothingLook.accentOr(Color.WHITE) // nothing style: the played part is red
            c.drawLine(l, y, x, y, done)
            c.drawCircle(x, y, r, thumb)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!enabledSeek) return false
            val w = (width - 2 * r).coerceAtLeast(1f)
            val f = ((e.x - r) / w).coerceIn(0f, 1f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    dragging = true
                    frac = f
                }
                MotionEvent.ACTION_MOVE -> frac = f
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    frac = f
                    onSeek?.invoke(f)
                }
                MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return true
        }
    }

    /** Shuffle, repeat and queue glyphs, drawn thin like the WP music app's. */
    private class Glyph(ctx: Context, private val kind: Int) : View(ctx) {
        companion object {
            const val SHUFFLE = 0
            const val REPEAT = 1
            const val QUEUE = 2
        }

        var on = false
            set(v) {
                field = v
                invalidate()
            }
        var mode = 0 // repeat: 0 off, 1 all, 2 one
            set(v) {
                field = v
                invalidate()
            }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val path = Path()

        init {
            isClickable = true
        }

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            c.save()
            c.translate((width - s) / 2f, (height - s) / 2f)
            c.scale(s / 24f, s / 24f)
            val lit = when (kind) {
                SHUFFLE -> on
                REPEAT -> mode != 0
                else -> true
            }
            // nothing style: shuffle / repeat switched on show in red
            p.color = if (!lit) 0x73FFFFFF else if (kind == SHUFFLE || kind == REPEAT) NothingLook.accentOr(Color.WHITE) else Color.WHITE
            p.strokeWidth = 1.6f
            path.reset()
            when (kind) {
                SHUFFLE -> {
                    path.moveTo(4f, 7f); path.lineTo(8f, 7f); path.lineTo(16f, 17f); path.lineTo(20f, 17f)
                    path.moveTo(4f, 17f); path.lineTo(8f, 17f); path.lineTo(10.5f, 14f)
                    path.moveTo(13.5f, 10f); path.lineTo(16f, 7f); path.lineTo(20f, 7f)
                    path.moveTo(18f, 5f); path.lineTo(20f, 7f); path.lineTo(18f, 9f)
                    path.moveTo(18f, 15f); path.lineTo(20f, 17f); path.lineTo(18f, 19f)
                    c.drawPath(path, p)
                }
                REPEAT -> {
                    c.drawArc(5f, 5f, 19f, 19f, -60f, 300f, false, p)
                    path.moveTo(15.5f, 4.5f); path.lineTo(15.5f, 7.9f); path.lineTo(18.9f, 7.9f)
                    c.drawPath(path, p)
                    if (mode == 2) {
                        f.color = p.color
                        f.textSize = 7f
                        c.drawText("1", 12f, 14.5f, f)
                    }
                }
                QUEUE -> {
                    for (y in floatArrayOf(7f, 12f, 17f)) {
                        c.drawLine(8f, y, 20f, y, p)
                        c.drawPoint(4.5f, y, p)
                    }
                }
            }
            c.restore()
        }
    }
}
