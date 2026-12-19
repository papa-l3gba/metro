package com.ludwig.metrostart

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.random.Random

/**
 * The Me tile, built like tableau launcher's banner: no front and back, no timed flipping. The
 * newest notification is its face, a sideways swipe goes through the others and ends on your
 * quote, which is the face when there are none. Earlier notes below:
 * your own picture (the phone's owner profile, or a person glyph),
 * flipping on its own timing to your newest notifications from every app, one after the other,
 * like the notification banner in tableau launcher. Tap it while it shows a notification to open
 * that notification; tap it on its front to see them all in the Me hub, where a swipe clears one.
 */
object MeTile {

    const val KEY = "me"

    private val loader = Executors.newSingleThreadExecutor()
    private var profile: Bitmap? = null
    private var profileTried = false

    /** Windows Phone's easing: quick start, long soft landing. */
    private val METRO = PathInterpolator(0.1f, 0.9f, 0.2f, 1f)

    /** Puts the Me tile's pages inside the tile frame [t]. */
    @JvmStatic
    @JvmOverloads
    fun build(act: MainActivity, t: FrameLayout, size: Char, tw: Int, th: Int, weather: Boolean = false) {
        // weather = the clock tile as notification tile: with nothing to show it is a weather card
        val v = TileView(act, size, tw, th, weather)
        t.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Tap on the tile: open what it shows, or the Me hub. */
    @JvmStatic
    fun tap(act: MainActivity, tile: View) {
        val wx = findTileView(tile)?.weather == true
        // the clock tile shows only calls (Ludwig): everything else opens the weather
        if (wx && NotifStore.call == null) {
            WeatherTile.tap(act, tile)
            return
        }
        if (!NotifStore.connected()) {
            if (wx) {
                WeatherTile.tap(act, tile)
                return
            }
            act.openListenerSettings()
            return
        }
        val call = NotifStore.call
        if (call != null) {
            backToCall(act, call, tile)
            return
        }
        val v = findTileView(tile)
        val shown = v?.current()
        // a tap opens the notification straight away, like the shade (Ludwig): the reader popup
        // only comes up from "reply" on a text message
        if (shown != null) open(act, shown, tile)
        else if (wx) WeatherTile.tap(act, tile) // the weather card: the forecast page
        else editQuote(act) { findTileView(tile)?.refreshQuote() }
    }

    // ------------------------------------------------------------------ swiping on the tile

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var tracking = false
    private var vertical = false
    private var vel: android.view.VelocityTracker? = null

    /**
     * Called by the Start screen for every touch on the Me tile. Sideways swipes go through your
     * notifications (like the banner in tableau launcher) instead of changing page; a vertical
     * move hands the gesture back to scrolling. Returns true when it used the event.
     */
    @JvmStatic
    fun touch(act: MainActivity, tile: View, ev: MotionEvent): Boolean {
        val v = findTileView(tile) ?: return false
        val slop = android.view.ViewConfiguration.get(act).scaledTouchSlop
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = !v.weather && NotifStore.call == null && NotifStore.feed().isNotEmpty()
                dragging = false
                if (!tracking) return false
                downX = ev.rawX
                downY = ev.rawY
                vertical = false
                vel?.recycle()
                vel = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                act.musicSwipe = true // the pager leaves sideways swipes on this tile alone
                tile.parent?.requestDisallowInterceptTouchEvent(true)
                return false // a tap still opens what is on the tile
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                vel?.addMovement(ev)
                if (!dragging) {
                    if (abs(dy) > slop && abs(dy) > abs(dx)) {
                        if (v.canLift()) {
                            // like tableau launcher: swipe the notification up or down to clear it
                            vertical = true
                        } else {
                            // a scroll: give it back to the page
                            tracking = false
                            act.musicSwipe = false
                            tile.parent?.requestDisallowInterceptTouchEvent(false)
                            return false
                        }
                    }
                    if (vertical || abs(dx) > slop) {
                        dragging = true
                        act.handler.removeCallbacks(act.pendingTilt)
                        tile.cancelLongPress()
                        tile.isPressed = false
                        tile.animate().rotationX(0f).rotationY(0f).scaleX(1f).scaleY(1f).setDuration(120).start()
                    }
                }
                if (dragging) {
                    if (vertical) v.lift(dy) else v.drag(dx)
                }
                return dragging
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragging
                val wasVertical = vertical
                vel?.addMovement(ev)
                vel?.computeCurrentVelocity(1000)
                val vy = vel?.yVelocity ?: 0f
                vel?.recycle()
                vel = null
                vertical = false
                if (tracking) {
                    act.musicSwipe = false
                    tile.parent?.requestDisallowInterceptTouchEvent(false)
                }
                tracking = false
                dragging = false
                if (was) {
                    val up = ev.actionMasked == MotionEvent.ACTION_UP
                    if (wasVertical) v.drop(ev.rawY - downY, vy, up) else v.release(ev.rawX - downX, up)
                    return true
                }
                return false
            }
        }
        return false
    }

    // ------------------------------------------------------------------ the quote

    /** Short lines, one a day, until you write your own. */
    private val QUOTES = listOf(
        "Simple is enough", "Fewer screens more stars", "Slow is smooth", "Look up more",
        "Make it small", "One thing at a time", "Breathe then begin", "Rest is work too",
        "Say less mean more", "Walk it off", "Keep the light on", "Done beats perfect",
        "Root down rise up", "Water your garden", "Stay curious", "Quiet is a gift",
        "Small steps still count", "Leave room for wonder", "Be where your feet are", "Write it down",
        "Call someone you love", "Choose the long way", "Let it be easy", "Notice the sky",
        "Play the record twice", "Keep your word", "Begin again", "Make tea not noise",
        "Unplug and listen", "Good things take time", "Dance in the kitchen", "Today is the draft",
    )

    /** Your own quote if you saved one, else today's. */
    fun quoteText(act: MainActivity): String {
        act.sp.getString("meQuote", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val day = java.time.LocalDate.now().toEpochDay()
        return QUOTES[Math.floorMod(day, QUOTES.size.toLong()).toInt()]
    }

    /** Write your own line, or tap random until you like one. Nothing changes until save. */
    fun editQuote(act: MainActivity, saved: () -> Unit) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(act)
        root.setBackgroundColor(0xE6000000.toInt())
        root.setOnClickListener { dlg.dismiss() }
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundColor(0xFF1F1F1F.toInt())
        card.isClickable = true
        card.setPadding(dp(20), dp(16), dp(20), dp(14))
        val head = TextView(act)
        head.text = "QUOTE"
        head.setTextColor(MainActivity.DIM_TEXT)
        head.textSize = 12f
        card.addView(head)
        val input = android.widget.EditText(act)
        input.setText(quoteText(act))
        input.setSelection(input.text.length)
        input.hint = "write your own"
        input.setHintTextColor(MainActivity.DIM_TEXT)
        input.setTextColor(Color.WHITE)
        input.textSize = 22f
        input.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        input.setBackgroundColor(0xFF2E2E2E.toInt())
        input.setPadding(dp(12), dp(10), dp(12), dp(10))
        val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ilp.topMargin = dp(10)
        card.addView(input, ilp)
        val hint = TextView(act)
        hint.text = "write your own line, or tap random until you like one"
        hint.setTextColor(MainActivity.DIM_TEXT)
        hint.textSize = 13f
        hint.setPadding(0, dp(8), 0, 0)
        card.addView(hint)
        val buttons = LinearLayout(act)
        buttons.gravity = Gravity.END
        buttons.setPadding(0, dp(14), 0, 0)
        val random = button(act, "random", false)
        random.setOnClickListener {
            val cur = input.text?.toString().orEmpty()
            val pick = QUOTES.filter { !it.equals(cur, ignoreCase = true) }.random()
            input.setText(pick)
            input.setSelection(pick.length)
        }
        val save = button(act, "save", true)
        save.setOnClickListener {
            val q = input.text?.toString()?.trim().orEmpty()
            act.sp.edit().putString("meQuote", q).apply()
            dlg.dismiss()
            saved()
        }
        buttons.addView(random)
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slp.leftMargin = dp(8)
        buttons.addView(save, slp)
        card.addView(buttons)
        val clp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL)
        clp.setMargins(dp(16), dp(40), dp(16), dp(40))
        root.addView(card, clp)
        dlg.setContentView(root)
        dlg.show()
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        CardMotion.rise(card)
    }

    private fun findTileView(v: View): TileView? {
        if (v is TileView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findTileView(v.getChildAt(i))?.let { return it }
        return null
    }

    /** Back to the call: its notification's own screen, else the phone's in-call screen. */
    private fun backToCall(act: MainActivity, c: NotifStore.Call, from: View) {
        val pi = c.intent
        if (pi != null && act.startPendingFrom(pi, from)) return
        val tm = act.getSystemService(android.telecom.TelecomManager::class.java)
        if (runCatching { tm?.showInCallScreen(false) }.isSuccess) return
        act.packageManager.getLaunchIntentForPackage(c.pkg)?.let {
            act.startFrom(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), from, null)
        }
    }

    /** 0:42, then 4:32, then 1:05:10, like the phone's own call timer. */
    private fun callTime(start: Long): String {
        val secs = ((System.currentTimeMillis() - start) / 1000).coerceAtLeast(0)
        return if (secs >= 3600) "%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60)
        else "%d:%02d".format(secs / 60, secs % 60)
    }

    /** Opens a notification the way the shade does: its own screen, or else its app. */
    fun open(act: MainActivity, n: NotifStore.Item, from: View?) {
        val pi = n.intent
        val started = if (pi != null) act.startPendingFrom(pi, from) else false
        if (!started) {
            val launch = act.packageManager.getLaunchIntentForPackage(n.pkg)
            if (launch != null) act.startFrom(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), from, null)
        }
        if (n.autoCancel) NotifStore.dismiss(n.key)
    }

    private val tones = HashMap<String, Int>()

    /** The app's brand colour, lifted toward white until it reads clearly on the tile colour. */
    private fun appTone(act: MainActivity, pkg: String): Int {
        val bg = act.accent
        val key = "$pkg@$bg"
        tones[key]?.let { return it }
        // no brand colour: a lighter accent (Ludwig)
        val raw = TileColors.brand(pkg) ?: TileColors.fromIcon(appIcon(act, pkg)) ?: blend(bg or 0xFF000000.toInt(), Color.WHITE, 0.55f)
        var c = raw or 0xFF000000.toInt()
        var mix = 0f
        while (contrast(c, bg) < 2.4 && mix < 0.85f) {
            mix += 0.15f
            c = blend(raw or 0xFF000000.toInt(), Color.WHITE, mix)
        }
        tones[key] = c
        return c
    }

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double {
            val x = v / 255.0
            return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }

    private fun contrast(a: Int, b: Int): Double {
        val la = lum(a)
        val lb = lum(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun appIcon(ctx: Context, pkg: String): Drawable? =
        runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()

    private fun appLabel(ctx: Context, pkg: String): String =
        runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault("")

    /** The phone owner's own picture (Settings > profile), loaded once. Needs contacts access. */
    private fun loadProfile(ctx: Context, done: (Bitmap?) -> Unit) {
        profile?.let { done(it); return }
        if (profileTried) { done(null); return }
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            done(null)
            return
        }
        profileTried = true
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        loader.execute {
            val bmp = runCatching {
                app.contentResolver.query(
                    ContactsContract.Profile.CONTENT_URI,
                    arrayOf(ContactsContract.Profile.PHOTO_URI, ContactsContract.Profile.PHOTO_THUMBNAIL_URI),
                    null, null, null,
                )?.use { c ->
                    if (!c.moveToFirst()) null
                    else {
                        val uri = c.getString(0) ?: c.getString(1)
                        uri?.let { u -> app.contentResolver.openInputStream(Uri.parse(u))?.use { BitmapFactory.decodeStream(it) } }
                    }
                }
            }.getOrNull()
            main.post {
                profile = bmp
                done(bmp)
            }
        }
    }

    // ------------------------------------------------------------------ the tile

    @SuppressLint("ViewConstructor")
    private class TileView(val act: MainActivity, val size: Char, tw: Int, val th: Int, val weather: Boolean = false) : FrameLayout(act) {
        private val d = act.density
        private val small = size == 's'
        private val wide = size == 'w' || size == 'f' || size == 'l'
        private val front = FrameLayout(act)
        private val pages = arrayOf(
            NotifPage(act, small, wide, th) { ms -> hold(ms) },
            NotifPage(act, small, wide, th) { ms -> hold(ms) },
        )
        private val callPage = FrameLayout(act)
        private val callWho = TextView(act)
        /** Base size of the caller's name, set when the tile is built (0 on small tiles). */
        private var callWhoSp = 0f
        private val callTimer = TextView(act)
        /** Base size of the call timer, and the tile's width, for fitting the call line. */
        private var callTimerSp = 0f
        private val tileW = tw
        /** Timer length the call line was last fitted for (refit when 9:59 becomes 10:00). */
        private var fittedLen = -1
        private val callTick = object : Runnable {
            override fun run() {
                val c = NotifStore.call ?: return
                callTimer.text = callTime(c.start)
                if (callTimer.text.length != fittedLen) fitCallLine()
                // tick right on the call's own second boundaries, like the phone's timer
                val ms = (System.currentTimeMillis() - c.start).mod(1000L)
                ticker.postDelayed(this, 1000L - ms + 5L)
            }
        }
        private val quote = TextView(act)
        private val ticker = Handler(Looper.getMainLooper())
        private val rnd = Random(SystemClock.uptimeMillis())

        /** -1 = the front, else the place in the feed that is showing. */
        private var shownIdx = -1
        private var shownView: View = front
        private var flip = 0
        private var newestKey: String? = null
        private val watcher: () -> Unit = { onChanged() }

        private val step = Runnable { advance() }

        /** The clock tile never shows notifications, only a call (Ludwig, Dec 15). */
        private fun feed(): List<NotifStore.Item> = if (weather) emptyList() else NotifStore.feed()

        /** After you swipe, clear or start a reply, the tile holds still for a while. */
        private var holdUntil = 0L

        fun hold(ms: Long = 20_000L) {
            holdUntil = SystemClock.uptimeMillis() + ms
            schedule(ms)
        }

        /** The finger drags the notification sideways. */
        fun drag(dx: Float) {
            hold()
            val w = width.coerceAtLeast(1).toFloat()
            shownView.translationX = dx.coerceIn(-w, w) * 0.6f
        }

        /** Up or down this way: the notification on the tile can be swiped away. */
        fun canLift(): Boolean = current()?.clearable == true

        /** Direction the last cleared notification left in, so the next one comes from the other side. */
        private var dropDir = 0

        fun lift(dy: Float) {
            hold()
            val h = height.coerceAtLeast(1).toFloat()
            shownView.translationY = dy
            shownView.alpha = 1f - (abs(dy) / h).coerceAtMost(1f) * 0.6f
        }

        /** Let go of an up or down swipe: far or fast enough clears it, else it springs back. */
        fun drop(dy: Float, vy: Float, up: Boolean) {
            val h = height.coerceAtLeast(1).toFloat()
            val n = current()
            val d = act.density
            if (!up || n == null || !(abs(dy) > h * 0.35f || abs(vy) > 900f * d / 2.6f)) {
                shownView.animate().translationY(0f).alpha(1f).setDuration(260).setInterpolator(METRO).start()
                return
            }
            val dir = if (dy + vy * 0.05f < 0f) -1 else 1
            dropDir = dir
            val gone = shownView
            gone.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            gone.animate().translationY(dir * h * 1.3f).alpha(0f).setDuration(200).setInterpolator(METRO)
                .withEndAction {
                    NotifStore.dismiss(n.key)
                    // if the app keeps it, it comes back
                    ticker.postDelayed({
                        if (shownView === gone && current()?.key == n.key) {
                            dropDir = 0
                            gone.translationY = -dir * h * 0.8f
                            gone.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(METRO).start()
                        }
                    }, 800L)
                }.start()
        }

        /** Let go: far enough goes to the next or previous notification, else it springs back. */
        fun release(dx: Float, up: Boolean) {
            val w = width.coerceAtLeast(1).toFloat()
            if (up && abs(dx) > w * 0.2f && swipe(if (dx < 0) 1 else -1)) return
            shownView.animate().translationX(0f).setDuration(220).setInterpolator(METRO).start()
        }

        /** Next (1) or previous (-1) notification; from the first one, back goes to the front. */
        private fun swipe(dir: Int): Boolean {
            val list = feed()
            if (list.isEmpty()) return false
            // notifications first, newest first, then the quote as the last page
            val target = when {
                shownIdx < 0 -> if (dir < 0 && list.isNotEmpty()) list.size - 1 else return false
                shownIdx + dir < 0 -> return false
                shownIdx + dir >= list.size -> -1
                else -> shownIdx + dir
            }
            show(target, true, dir)
            return true
        }

        init {
            // the quote page (tableau launcher's banner): your own line, big and light, its
            // second half a little softer. It is the face when there are no notifications.
            quote.setTextColor(Color.WHITE)
            quote.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            quote.maxLines = if (small) 4 else 3
            quote.ellipsize = TextUtils.TruncateAt.END
            quote.setLineSpacing(0f, 0.95f)
            quote.letterSpacing = -0.01f
            quote.setPadding(dp(if (small) 6 else 18), dp(if (small) 6 else 12), dp(if (small) 6 else 18), dp(if (small) 6 else 12))
            // centred and as big as the tile allows (Ludwig: centre it, bigger, nicer)
            quote.gravity = Gravity.CENTER
            quote.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
            quote.setAutoSizeTextTypeUniformWithConfiguration(
                if (small) 10 else 16, if (small) 16 else if (wide) 46 else 30, 1, TypedValue.COMPLEX_UNIT_SP
            )
            if (weather) {
                // the clock tile: the weather card is its face when there is nothing else (Ludwig)
                // same look as the old clock tile (Ludwig liked it): big thin time, date, weather,
                // sunrise and sunset. k = 1: the notification tile's text is never grid-shrunk
                val face = runCatching { if (small) WeatherFace(act, size, tw, th) else ClockFace.view(act, size, tw, th, 1f) }
                    .onFailure { CrashGuard.record("weather face", it) }.getOrNull()
                front.addView(face ?: quote, match())
            } else {
                front.addView(quote, match())
            }
            addView(front, match())
            for (p in pages) {
                p.visibility = View.INVISIBLE
                addView(p, match())
            }
            // on a call: one centred line "TARA 0:08", bold condensed caps (Ludwig's tableau style)
            val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            callTimer.setTextColor(Color.WHITE)
            callTimer.alpha = if (small) 1f else 0.72f
            callTimer.typeface = bold
            callTimer.includeFontPadding = false
            callTimer.setSingleLine(true)
            callTimer.textSize = if (small) 18f else if (wide) 40f else 28f
            callTimerSp = if (small) 0f else if (wide) 40f else 28f
            if (small) {
                callTimer.gravity = Gravity.CENTER
                callPage.addView(callTimer, match())
            } else {
                callWho.setTextColor(Color.WHITE)
                callWho.typeface = bold
                callWho.isAllCaps = true
                callWho.includeFontPadding = false
                callWho.setSingleLine(true)
                callWho.ellipsize = TextUtils.TruncateAt.END
                callWho.textSize = if (wide) 40f else 24f
                val line = LinearLayout(act)
                line.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                line.gravity = Gravity.CENTER
                line.setPadding(dp(14), dp(8), dp(14), dp(8))
                line.addView(callWho, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { if (wide) marginEnd = dp(14) })
                line.addView(callTimer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { if (!wide) topMargin = dp(4) })
                callWho.maxWidth = (tw * (if (wide) 0.6f else 0.85f)).toInt()
                callWhoSp = callWho.textSize / act.resources.displayMetrics.scaledDensity
                callPage.addView(line, match())
            }
            callPage.visibility = View.INVISIBLE
            addView(callPage, match())
            updateCount()
        }

        /**
         * Fits the call line inside the tile (Ludwig: "it cut"): the timer always shows whole,
         * shrinking if it must (long calls, wide dot fonts), and the caller's name gets the room
         * left: it shrinks to fit, and a name too long even then goes on two lines. Measured with
         * the views' current font, so the nothing dot font counts too. Never throws.
         */
        private fun fitCallLine() {
            runCatching {
                val tBase = callTimerSp
                val nBase = callWhoSp
                if (tBase <= 0f || nBase <= 0f || tileW <= 0) return
                val sd = act.resources.displayMetrics.scaledDensity
                val avail = tileW - dp(28) - (if (wide) dp(14) else 0)
                if (avail <= 0) return
                // the timer: widest digits, so it doesn't jump while it ticks
                val t = callTimer.text?.toString().orEmpty().map { if (it.isDigit()) '8' else it }.joinToString("")
                fittedLen = callTimer.text?.length ?: -1
                val tp = android.text.TextPaint(callTimer.paint)
                val tMax = if (wide) avail * 0.45f else avail.toFloat()
                var tsp = tBase
                while (tsp > tBase * 0.5f) {
                    tp.textSize = tsp * sd
                    if (tp.measureText(t) <= tMax) break
                    tsp -= 1f
                }
                callTimer.textSize = tsp
                tp.textSize = tsp * sd
                val timerW = tp.measureText(t).toInt() + dp(2)
                // the name gets what is left on its line
                val maxW = if (wide) avail - timerW else avail
                if (maxW <= 0) return
                callWho.maxWidth = maxW
                val raw = callWho.text?.toString() ?: return
                val name = if (callWho.isAllCaps) raw.uppercase() else raw
                val np = android.text.TextPaint(callWho.paint)
                var sp = nBase
                while (sp > nBase * 0.4f) {
                    np.textSize = sp * sd
                    if (np.measureText(name) <= maxW) break
                    sp -= 1f
                }
                callWho.textSize = sp
                np.textSize = sp * sd
                val fits = np.measureText(name) <= maxW
                callWho.setSingleLine(fits)
                callWho.maxLines = if (fits) 1 else 2
                callWho.ellipsize = TextUtils.TruncateAt.END
            }.onFailure { CrashGuard.record("call line", it) }
        }

        private fun dp(v: Int) = (v * d).toInt()
        private fun match() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        private fun label(s: String) = TextView(act).apply {
            text = s
            setTextColor(Color.WHITE)
            textSize = 12f
            setSingleLine(true)
            setPadding(dp(8), 0, dp(8), dp(6))
        }

        fun refreshQuote() = updateCount()

        /** The notification on the tile right now, or null on the quote. */
        fun current(): NotifStore.Item? {
            val list = feed()
            if (shownIdx < 0) return null // the front, or a call
            val p = shownView as? NotifPage ?: return null
            return list.firstOrNull { it.key == p.key }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            NotifStore.watch(watcher)
            newestKey = feed().firstOrNull()?.key
            updateCount()
            if (NotifStore.call != null) showCall(false)
            else if (feed().isNotEmpty()) show(0, false)
            else show(-1, false)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            NotifStore.unwatch(watcher)
            ticker.removeCallbacks(step)
            Wake.cancel(step)
            ticker.removeCallbacks(callTick)
        }

        private fun gap(): Long = act.slideGap().toLong().coerceAtLeast(3000L)
        private fun firstDelay(): Long = gap() / 2 + rnd.nextLong(gap())
        private fun schedule(ms: Long) {
            ticker.removeCallbacks(step)
            if (act.resumed) ticker.postDelayed(step, ms) else Wake.park(ticker, step, ms)
        }

        private fun mayMove(): Boolean =
            SystemClock.uptimeMillis() >= holdUntil && act.motion && !act.sp.getBoolean("still_$KEY", false) && act.resumed && act.page == 0 &&
                !act.editMode && isShown

        /** Shows the quote of the moment (yours if you wrote one, else today's line). */
        private fun updateCount() {
            val q = quoteText(act)
            val words = q.split(' ').filter { it.isNotBlank() }
            val half = (words.size + 1) / 2
            val first = words.take(half).joinToString(" ")
            val second = words.drop(half).joinToString(" ")
            val span = android.text.SpannableStringBuilder(first)
            if (second.isNotEmpty()) {
                span.append(" ")
                val at = span.length
                span.append(second)
                span.setSpan(android.text.style.ForegroundColorSpan(0xA6FFFFFF.toInt()), at, span.length, 0)
            }
            quote.text = span
        }

        private fun showCall(animate: Boolean) {
            val c = NotifStore.call ?: return
            callWho.text = c.who ?: "on call"
            callTimer.text = callTime(c.start)
            fitCallLine()
            // again once the tile's font (nothing dot font) is on and it is laid out
            post { fitCallLine() }
            // the numbers in the user's accent colour (Ludwig): the timer always, the caller too
            // when it is a phone number rather than a name. Never throws.
            runCatching {
                // the accent, white if the tile itself is that colour (same rule as the playing bars)
                val acc = EqColor.pick(callTimer)
                callTimer.setTextColor(acc)
                callTimer.alpha = 1f
                val who = c.who.orEmpty()
                val isNumber = who.isNotBlank() && who.all { it.isDigit() || it in "+-() ." } && who.any { it.isDigit() }
                callWho.setTextColor(if (isNumber) acc else Color.WHITE)
            }
            ticker.removeCallbacks(callTick)
            ticker.post(callTick)
            show(-2, animate)
        }

        private fun onChanged() {
            updateCount()
            if (NotifStore.call != null) {
                showCall(false)
                return
            }
            if (shownIdx == -2) ticker.removeCallbacks(callTick)
            val list = feed()
            val newest = list.firstOrNull()?.key
            val dd = dropDir
            if (dd != 0 && shownIdx >= 0 && current() == null) {
                // you swiped it away: the next one (or the quote) slides in from the other side
                dropDir = 0
                newestKey = newest
                show(if (list.isEmpty()) -1 else minOf(shownIdx, list.size - 1), true, 0, -dd)
                return
            }
            when {
                // nothing left: the quote
                list.isEmpty() -> if (shownIdx != -1) show(-1, false)
                // a new notification: it becomes the face, like tableau launcher's banner
                newest != newestKey || shownIdx == -2 -> show(0, false)
                // the one on the tile went away: the next one takes its place
                shownIdx >= 0 && current() == null -> show(minOf(shownIdx, list.size - 1), false)
            }
            newestKey = newest
        }

        /** No timed flipping: the newest notification is the face, a swipe goes through the rest. */
        private fun advance() {}

        private fun show(idx: Int, animate: Boolean, dir: Int = 0, from: Int = 0) {
            val list = feed()
            val nxt: View = if (idx == -2) callPage else if (idx < 0) front else {
                val item = list.getOrNull(idx) ?: return
                flip = 1 - flip
                val p = pages[flip]
                p.fill(item, idx, list.size)
                p
            }
            val cur = shownView
            shownIdx = idx
            shownView = nxt
            if (nxt === cur) return
            val h = height.coerceAtLeast(1).toFloat()
            for (c in arrayOf<View>(front, pages[0], pages[1], callPage)) {
                c.animate().cancel()
                if (c !== cur && c !== nxt) { c.visibility = View.INVISIBLE; c.translationY = 0f; c.translationX = 0f; c.alpha = 1f }
            }
            nxt.visibility = View.VISIBLE
            nxt.alpha = 1f
            if (!animate) {
                cur.visibility = View.INVISIBLE
                cur.alpha = 1f
                nxt.translationY = 0f
                nxt.translationX = 0f
                return
            }
            if (from != 0) {
                // after a swipe away: the old one is already off the tile
                cur.visibility = View.INVISIBLE
                cur.translationY = 0f
                cur.alpha = 1f
                nxt.translationX = 0f
                nxt.translationY = from * h * 0.8f
                nxt.animate().translationY(0f).setDuration(320).setInterpolator(METRO).start()
                return
            }
            if (dir != 0) {
                // your swipe: the next one slides in from the side the finger came from
                val w = width.coerceAtLeast(1).toFloat()
                nxt.translationY = 0f
                nxt.translationX = dir * w
                nxt.animate().translationX(0f).setDuration(260).setInterpolator(METRO).start()
                cur.animate().translationX(-dir * w).setDuration(260).setInterpolator(METRO)
                    .withEndAction {
                        if (shownView !== cur) { cur.visibility = View.INVISIBLE; cur.translationX = 0f }
                    }.start()
                return
            }
            nxt.translationX = 0f
            // Windows Phone live tile: the next face slides up from the bottom and pushes the old one out
            nxt.translationY = h
            nxt.animate().translationY(0f).setDuration(900).setInterpolator(DecelerateInterpolator(2.2f)).start()
            cur.animate().translationY(-h).setDuration(900).setInterpolator(DecelerateInterpolator(2.2f))
                .withEndAction {
                    if (shownView !== cur) { cur.visibility = View.INVISIBLE; cur.translationY = 0f }
                }.start()
        }
    }

    /** One notification on the tile: app icon and name, who it's from, then the message. */
    @SuppressLint("ViewConstructor")
    private class NotifPage(
        val act: MainActivity,
        val small: Boolean,
        wide: Boolean,
        th: Int,
        val onHold: (Long) -> Unit,
    ) : FrameLayout(act) {
        var key: String? = null
        private var item: NotifStore.Item? = null
        private val counter = TextView(act)
        private val clear = Icon(act, Icon.CLOSE, 0.3f)
        private val replyBtn = TextView(act)
        private val readBtn = TextView(act)
        private val replyBar = LinearLayout(act)
        private val input = android.widget.EditText(act)
        private val d = act.density
        private val icon = ImageView(act)
        private val app = TextView(act)
        private val title = TextView(act)
        private val text = TextView(act)
        // the notification's picture full-bleed behind the text, with a black fade at the bottom
        private val pic = ImageView(act)
        private val fade = View(act)
        private var col: LinearLayout? = null
        private var lines = 1
        private var picKey: String? = null

        init {
            pic.scaleType = ImageView.ScaleType.CENTER_CROP
            pic.visibility = View.GONE
            addView(pic, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fade.background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                // a real black fade under the words, like the YouTube tile (Ludwig): clear at the top,
                // near black at the bottom so the text reads on any picture
                intArrayOf(0x00000000, 0x26000000, 0xB3000000.toInt(), 0xF0000000.toInt()),
            )
            fade.visibility = View.GONE
            addView(fade, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (small) {
                val s = (th * 0.5f).toInt()
                addView(icon, FrameLayout.LayoutParams(s, s, Gravity.CENTER))
            } else {
                val col = LinearLayout(act)
                this.col = col
                col.orientation = LinearLayout.VERTICAL
                col.setPadding(dp(10), dp(9), dp(14), dp(if (wide) 30 else 26)) // room for the plain "reply" row
                val head = LinearLayout(act)
                head.gravity = Gravity.CENTER_VERTICAL
                // no app icon on the card (Ludwig): just the app's name
                // two tones (Ludwig): app name in its brand colour, bold condensed caps; the rest white
                app.setTextColor(Color.WHITE)
                app.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                app.letterSpacing = 0.04f
                app.textSize = if (wide) 14f else 11f
                app.setSingleLine(true)
                app.ellipsize = TextUtils.TruncateAt.END
                app.setPadding(0, 0, 0, 0)
                head.addView(app, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                col.addView(head)
                title.setTextColor(Color.WHITE)
                title.textSize = if (wide) 13f else 11f // the sender small, the message big (Ludwig)
                title.setSingleLine(true)
                title.ellipsize = TextUtils.TruncateAt.END
                title.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                title.setPadding(0, dp(1), 0, 0)
                col.addView(title)
                text.setTextColor(Color.WHITE)
                text.alpha = 1f
                text.textSize = if (wide) 23f else 16f
                text.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                text.ellipsize = TextUtils.TruncateAt.END
                text.setPadding(0, dp(2), 0, 0)
                // as before (Ludwig liked it): lines that fit the tile, worked out from its height,
                // so the message always shows and never gets cut through the letters
                text.maxLines = (if (wide) (th / d - 74f) / 29f else (th / d - 64f) / 21f).toInt().coerceIn(1, 10)
                lines = text.maxLines
                col.addView(text)
                // safety net for big system font sizes: if the message would not get one whole line,
                // the sender name shrinks a step until it does (never cut through the letters)
                col.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    if (text.visibility != View.VISIBLE || text.text.isNullOrEmpty()) return@addOnLayoutChangeListener
                    val room = col.height - col.paddingBottom - text.top - text.paddingTop
                    val lh = text.lineHeight.coerceAtLeast(1)
                    val fit = room / lh
                    if (fit < 1 && text.textSize > 13f * d) {
                        text.post { text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, text.textSize * 0.88f) }
                    } else if (fit >= 1 && text.maxLines > fit) {
                        text.post { text.maxLines = fit }
                    }
                }
                addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

                // controls right on the tile, like tableau launcher: which one of how many,
                // clear it, and reply without leaving Start
                clear.setColor(Color.WHITE)
                clear.contentDescription = "clear"
                clear.setOnClickListener {
                    item?.let { NotifStore.dismiss(it.key) }
                    onHold(4_000L)
                }
                counter.setTextColor(Color.WHITE)
                counter.alpha = 0.8f
                counter.textSize = if (wide) 15f else 12f
                // tap "2/5" to see every notification at once in a list (tableau's little arrow)
                counter.setPadding(dp(8), dp(6), dp(2), dp(2))
                counter.setOnClickListener { showHub(act, this) }
                val clp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
                clp.setMargins(0, 0, dp(8), dp(2))
                addView(counter, clp)

                replyBtn.text = "reply"
                replyBtn.setTextColor(Color.WHITE)
                // plain lowercase word bottom-left, NEVER a box around it (Ludwig)
                replyBtn.textSize = if (wide) 15f else 12f
                replyBtn.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                replyBtn.setPadding(dp(10), dp(4), dp(14), dp(4))
                replyBtn.setOnClickListener { openReply() }
                // "mark as read" next to it, same plain word (Ludwig)
                readBtn.text = "mark as read"
                readBtn.setTextColor(Color.WHITE)
                readBtn.textSize = if (wide) 15f else 12f
                readBtn.typeface = replyBtn.typeface
                readBtn.setPadding(dp(10), dp(4), dp(14), dp(4))
                readBtn.setOnClickListener { markRead() }
                val acts = LinearLayout(act)
                acts.orientation = LinearLayout.HORIZONTAL
                acts.addView(replyBtn)
                acts.addView(readBtn)
                val rlp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
                rlp.setMargins(0, 0, 0, dp(2))
                addView(acts, rlp)

                replyBar.gravity = Gravity.CENTER_VERTICAL
                replyBar.setBackgroundColor(0xE6000000.toInt())
                replyBar.setPadding(dp(6), dp(4), dp(4), dp(4))
                replyBar.isClickable = true
                input.hint = "reply"
                input.setHintTextColor(MainActivity.DIM_TEXT)
                input.setTextColor(Color.WHITE)
                input.textSize = 15f
                input.background = null
                input.setSingleLine(true)
                input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                input.setOnEditorActionListener { _, _, _ -> send(); true }
                replyBar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val sendBtn = TextView(act)
                sendBtn.text = "send"
                sendBtn.setTextColor(Color.WHITE)
                sendBtn.textSize = 15f
                sendBtn.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                sendBtn.setPadding(dp(12), dp(7), dp(12), dp(7))
                sendBtn.setOnClickListener { send() }
                replyBar.addView(sendBtn)
                val close = Icon(act, Icon.CLOSE, 0.3f)
                close.setColor(Color.WHITE)
                close.setOnClickListener { closeReply() }
                replyBar.addView(close, LinearLayout.LayoutParams(dp(34), dp(34)))
                replyBar.visibility = View.GONE
                addView(replyBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            }
        }

        private fun dp(v: Int) = (v * d).toInt()

        private fun openReply() {
            val n = item ?: return
            onHold(90_000L) // the tile stays on this message while you type
            // Ludwig (Dec 9): "reply" on a text message is the one way into the reader popup,
            // keyboard up and ready; a plain tap on the tile opens the app instead
            reader(act, n, this, typing = true)
        }

        private fun closeReply() {
            val imm = act.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(input.windowToken, 0)
            input.setText("")
            input.clearFocus()
            replyBar.visibility = View.GONE
            onHold(6_000L)
        }

        /** The app's own "mark as read" (WhatsApp, Messages...), else just clear it like a swipe. */
        private fun markRead() {
            val n = item ?: return
            val a = n.markRead
            val ok = a != null && runCatching { a.actionIntent.send() }.isSuccess
            if (!ok || n.clearable) NotifStore.dismiss(n.key)
        }

        /** What you wrote goes straight to the app, like replying from the shade. */
        private fun send() {
            val n = item ?: return
            val reply = n.reply ?: return
            val answer = input.text?.toString()?.trim().orEmpty()
            if (answer.isEmpty()) return
            val ok = runCatching {
                val inputs: Array<android.app.RemoteInput> = reply.remoteInputs ?: emptyArray()
                val data = android.os.Bundle()
                inputs.forEach { data.putCharSequence(it.resultKey, answer) }
                val fill = android.content.Intent()
                android.app.RemoteInput.addResultsToIntent(inputs, fill, data)
                reply.actionIntent.send(act, 0, fill)
            }.isSuccess
            android.widget.Toast.makeText(act, if (ok) "sent" else "couldn't send the reply", android.widget.Toast.LENGTH_SHORT).show()
            if (ok) NotifStore.noteSent(n.key, answer)
            if (ok) closeReply()
        }

        fun fill(n: NotifStore.Item, idx: Int = 0, total: Int = 1) {
            if (key != n.key && replyBar.visibility == View.VISIBLE) closeReply()
            item = n
            key = n.key
            icon.setImageDrawable(appIcon(act, n.pkg))
            showPicture(n)
            if (small) return
            app.text = appLabel(act, n.pkg).uppercase()
            app.setTextColor(appTone(act, n.pkg))
            counter.text = if (total > 1) "${idx + 1}/$total" else ""
            replyBtn.visibility = if (n.reply != null) View.VISIBLE else View.GONE
            // "mark as read" is for text messages only (Ludwig), not screenshots and the like
            readBtn.visibility = if (n.message && (n.markRead != null || n.clearable)) View.VISIBLE else View.GONE
            if (n.mine && n.title.isNotBlank()) {
                // your own last message, like Samsung's shade: the chat name, a small "You", then what you wrote
                val sp = android.text.SpannableStringBuilder(n.title).append("  ·  You")
                sp.setSpan(android.text.style.ForegroundColorSpan(0xB3FFFFFF.toInt()), n.title.length, sp.length, 0)
                title.text = sp
            } else {
                title.text = n.title.ifBlank { n.text }
            }
            text.text = if (n.title.isBlank()) "" else n.text
        }

        /** The notification's picture fills the card, text sits at the bottom over a soft fade. */
        private fun showPicture(n: NotifStore.Item) {
            val icn = n.picture
            if (icn == null) {
                picKey = null
                pic.setImageDrawable(null)
                setPictureMode(false)
                return
            }
            if (picKey == n.key && pic.drawable != null) {
                setPictureMode(true)
                return
            }
            picKey = n.key
            val cached = synchronized(pics) { pics[n.key] }
            if (cached != null) {
                pic.setImageDrawable(cached)
                setPictureMode(true)
                return
            }
            pic.setImageDrawable(null)
            setPictureMode(false)
            val k = n.key
            Thread {
                val dr = runCatching { icn.loadDrawable(act) }.getOrNull()
                if (dr != null) synchronized(pics) {
                    if (pics.size > 8) pics.keys.firstOrNull()?.let { pics.remove(it) }
                    pics[k] = dr
                }
                post {
                    if (picKey == k && dr != null) {
                        pic.setImageDrawable(dr)
                        setPictureMode(true)
                    }
                }
            }.start()
        }

        private fun setPictureMode(on: Boolean) {
            pic.visibility = if (on) View.VISIBLE else View.GONE
            fade.visibility = if (on) View.VISIBLE else View.GONE
            icon.visibility = if (on) View.GONE else View.VISIBLE
            val c = col ?: return
            c.gravity = if (on) Gravity.BOTTOM else Gravity.TOP
            text.maxLines = if (on) minOf(lines, 2) else lines
            val sh = if (on) 6f * d else 0f
            // solid black shadow on pictures so the words always read (like the YouTube title)
            listOf(app, title, text).forEach { it.setShadowLayer(sh, 0f, sh / 3f, 0xFF000000.toInt()) }
        }
    }

    private val pics = LinkedHashMap<String, Drawable>()

    /** A plain white person outline, for when there is no profile picture. */
    private class PersonGlyph(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            val ox = (width - s) / 2f
            val oy = (height - s) / 2f
            p.strokeWidth = s * 0.06f
            c.drawCircle(ox + s / 2f, oy + s * 0.33f, s * 0.19f, p)
            r.set(ox + s * 0.14f, oy + s * 0.6f, ox + s * 0.86f, oy + s * 1.24f)
            c.drawArc(r, 180f, 180f, false, p)
        }
    }

    // ------------------------------------------------------------------ reading one notification

    /**
     * The whole notification, tableau launcher style but Windows Phone flat: who and what, a
     * Reply box when the app offers one (what you write goes straight to the app), then clear,
     * clear all and open.
     */
    fun reader(act: MainActivity, n: NotifStore.Item, from: View?, typing: Boolean = false) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(act)
        root.setBackgroundColor(0xE6000000.toInt())
        root.setOnClickListener { dlg.dismiss() }
        val card = LinearLayout(act)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundColor(0xFF1F1F1F.toInt())
        card.isClickable = true // taps on the card never close it
        card.setPadding(dp(20), dp(16), dp(20), dp(14))

        val head = LinearLayout(act)
        head.gravity = Gravity.CENTER_VERTICAL
        val ic = ImageView(act)
        ic.setImageDrawable(appIcon(act, n.pkg))
        head.addView(ic, LinearLayout.LayoutParams(dp(22), dp(22)))
        val app = TextView(act)
        val time = DateFormat.getTimeFormat(act).format(Date(n.time))
        app.text = (appLabel(act, n.pkg) + "  " + time).uppercase()
        app.setTextColor(appTone(act, n.pkg))
        app.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        app.textSize = 12f
        app.setPadding(dp(8), 0, 0, 0)
        head.addView(app)
        card.addView(head)

        val title = TextView(act)
        title.text = n.title.ifBlank { appLabel(act, n.pkg) }
        title.setTextColor(Color.WHITE)
        title.textSize = 24f
        title.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        title.setPadding(0, dp(10), 0, 0)
        card.addView(title)
        val body = TextView(act)
        body.text = n.text
        body.setTextColor(0xFFDDDDDD.toInt())
        body.textSize = 18f
        body.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        body.setPadding(0, dp(6), 0, dp(8))
        val bodyScroll = ScrollView(act)
        bodyScroll.addView(body)
        card.addView(bodyScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val reply = n.reply
        if (reply != null) {
            val row = LinearLayout(act)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(8), 0, 0)
            val input = android.widget.EditText(act)
            input.hint = "reply"
            input.setHintTextColor(MainActivity.DIM_TEXT)
            input.setTextColor(Color.WHITE)
            input.textSize = 17f
            input.setBackgroundColor(0xFF2E2E2E.toInt())
            input.setPadding(dp(12), dp(10), dp(12), dp(10))
            input.maxLines = 4
            row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val send = button(act, "send", true)
            send.setOnClickListener {
                val answer = input.text?.toString()?.trim().orEmpty()
                if (answer.isEmpty()) return@setOnClickListener
                val ok = runCatching {
                    val inputs: Array<android.app.RemoteInput> = reply.remoteInputs ?: emptyArray()
                    val data = android.os.Bundle()
                    inputs.forEach { data.putCharSequence(it.resultKey, answer) }
                    val fill = android.content.Intent()
                    android.app.RemoteInput.addResultsToIntent(inputs, fill, data)
                    reply.actionIntent.send(act, 0, fill)
                }.isSuccess
                android.widget.Toast.makeText(act, if (ok) "sent" else "couldn't send the reply", android.widget.Toast.LENGTH_SHORT).show()
                if (ok) NotifStore.noteSent(n.key, answer)
                if (ok) dlg.dismiss()
            }
            val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            slp.leftMargin = dp(8)
            row.addView(send, slp)
            card.addView(row)
            if (typing) {
                // opened from the tile's "reply": straight to typing, the message stays readable above
                input.requestFocus()
                dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }

        val buttons = LinearLayout(act)
        buttons.gravity = Gravity.END
        buttons.setPadding(0, dp(14), 0, 0)
        fun add(b: TextView) {
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.leftMargin = dp(8)
            buttons.addView(b, lp)
        }
        if (NotifStore.feed().size > 1) add(button(act, "clear all", false).apply {
            setOnClickListener { NotifStore.dismissAll(); dlg.dismiss() }
        })
        if (n.clearable) add(button(act, "clear", false).apply {
            setOnClickListener { NotifStore.dismiss(n.key); dlg.dismiss() }
        })
        add(button(act, "open", true).apply {
            setOnClickListener { dlg.dismiss(); open(act, n, from) }
        })
        card.addView(buttons)

        val clp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL)
        clp.setMargins(dp(16), dp(40), dp(16), dp(40))
        root.addView(card, clp)
        dlg.setContentView(root)
        dlg.show()
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // opens exactly like every other card (CardMotion)
        CardMotion.rise(card)
    }

    private fun button(act: MainActivity, s: String, filled: Boolean) = TextView(act).apply {
        val d = act.density
        text = s
        setTextColor(Color.WHITE)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding((16 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
        if (filled) setBackgroundColor(act.accent)
        else background = android.graphics.drawable.GradientDrawable().apply {
            setStroke((2 * d).toInt(), Color.WHITE)
        }
    }

    // ------------------------------------------------------------------ the Me hub

    /** Every notification in one Windows Phone list: tap to open, swipe sideways to clear. */
    fun showHub(act: MainActivity, from: View?) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(act)
        root.setBackgroundColor(0xF2000000.toInt())
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(44), dp(22), dp(16))

        val head = TextView(act)
        head.text = "ME"
        head.setTextColor(MainActivity.DIM_TEXT)
        head.textSize = 14f
        col.addView(head)
        val big = TextView(act)
        big.text = "notifications"
        big.setTextColor(Color.WHITE)
        big.textSize = 44f
        big.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        big.setSingleLine(true)
        big.setPadding(0, 0, 0, dp(10))
        col.addView(big)

        val list = LinearLayout(act)
        list.orientation = LinearLayout.VERTICAL
        val sv = ScrollView(act)
        sv.isVerticalScrollBarEnabled = false
        sv.addView(list)
        col.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val clear = TextView(act)
        clear.text = "clear all"
        clear.setTextColor(Color.WHITE)
        clear.textSize = 18f
        clear.gravity = Gravity.CENTER
        clear.setBackgroundColor(act.accent)
        clear.setPadding(0, dp(12), 0, dp(12))
        clear.setOnClickListener {
            NotifStore.dismissAll()
            dlg.dismiss()
        }
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.topMargin = dp(12)
        col.addView(clear, clp)
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        fun fillList() {
            list.removeAllViews()
            val items = NotifStore.feed()
            clear.visibility = if (items.any { it.clearable }) View.VISIBLE else View.GONE
            if (items.isEmpty()) {
                val none = TextView(act)
                none.text = "no new notifications"
                none.setTextColor(MainActivity.DIM_TEXT)
                none.textSize = 18f
                none.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                none.setPadding(0, dp(12), 0, 0)
                list.addView(none)
                return
            }
            items.forEachIndexed { i, n ->
                val row = hubRow(act, n, dlg, from)
                list.addView(row)
                // Windows Phone list entrance: each row swings in a beat after the one above
                row.alpha = 0f
                row.translationX = dp(48).toFloat()
                row.animate().alpha(1f).translationX(0f).setStartDelay(30L + i * 20L).setDuration(220)
                    .setInterpolator(METRO).start()
            }
        }
        val watcher: () -> Unit = { if (dlg.isShowing) fillList() }
        NotifStore.watch(watcher)
        dlg.setOnDismissListener { NotifStore.unwatch(watcher) }
        fillList()
        dlg.setContentView(root)
        dlg.show()
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        CardMotion.rise(col)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun hubRow(act: MainActivity, n: NotifStore.Item, dlg: Dialog, from: View?): View {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(10), 0, dp(10))
        val ic = ImageView(act)
        ic.setImageDrawable(appIcon(act, n.pkg))
        val ilp = LinearLayout.LayoutParams(dp(36), dp(36))
        ilp.topMargin = dp(2)
        row.addView(ic, ilp)
        val txt = LinearLayout(act)
        txt.orientation = LinearLayout.VERTICAL
        txt.setPadding(dp(14), 0, 0, 0)
        val top = TextView(act)
        val time = DateFormat.getTimeFormat(act).format(Date(n.time))
        top.text = appLabel(act, n.pkg).lowercase() + "  " + time
        top.setTextColor(AccentText.readable(act.accent))
        top.textSize = 13f
        top.setSingleLine(true)
        txt.addView(top)
        val t = TextView(act)
        t.text = n.title.ifBlank { n.text }
        t.setTextColor(Color.WHITE)
        t.textSize = 19f
        t.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        t.setSingleLine(true)
        t.ellipsize = TextUtils.TruncateAt.END
        txt.addView(t)
        if (n.title.isNotBlank() && n.text.isNotBlank()) {
            val b = TextView(act)
            b.text = n.text
            b.setTextColor(0xFFBDBDBD.toInt())
            b.textSize = 14f
            b.maxLines = 3
            b.ellipsize = TextUtils.TruncateAt.END
            txt.addView(b)
        }
        row.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        row.setOnClickListener { reader(act, n, from) }
        // swipe sideways to clear it, like the notification shade
        var downX = 0f
        var downY = 0f
        var swiping = false
        val slop = android.view.ViewConfiguration.get(act).scaledTouchSlop
        row.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; swiping = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    if (!swiping && n.clearable && abs(dx) > slop * 2 && abs(dx) > abs(ev.rawY - downY) * 1.5f) {
                        swiping = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.isPressed = false
                        val cancel = MotionEvent.obtain(ev)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        v.onTouchEvent(cancel)
                        cancel.recycle()
                    }
                    if (swiping) {
                        v.translationX = dx
                        v.alpha = 1f - (abs(dx) / v.width.coerceAtLeast(1)).coerceIn(0f, 0.8f)
                    }
                    swiping
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!swiping) return@setOnTouchListener false
                    swiping = false
                    val dx = v.translationX
                    if (abs(dx) > v.width * 0.33f && ev.actionMasked == MotionEvent.ACTION_UP) {
                        v.animate().translationX(if (dx > 0) v.width.toFloat() else -v.width.toFloat()).alpha(0f)
                            .setDuration(160).withEndAction { NotifStore.dismiss(n.key) }.start()
                    } else {
                        v.animate().translationX(0f).alpha(1f).setDuration(200).setInterpolator(METRO).start()
                    }
                    true
                }
                else -> false
            }
        }
        return row
    }
}
