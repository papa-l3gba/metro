package com.ludwig.metrostart

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Home Assistant buttons (Ludwig, Dec 16): turn lights and fans on or off and lock or unlock,
 * from the round button on the Home Assistant tile. One request per tap and one read of all
 * states when the card opens; nothing runs in the background. A light glows on, a fan spins,
 * a lock's shackle drops shut. Unlocking asks for a second tap. Any failure shows a small
 * message and puts the button back; it never touches prefs or the tile layout.
 */
object HaControls {

    enum class Kind { LIGHT, FAN, LOCK, HOME }

    class Device(val id: String, val name: String, val kind: Kind, var on: Boolean, var busy: Boolean = false, val group: Boolean = false)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------ network

    private fun request(c: Context, method: String, path: String, body: String?): String? {
        var con: HttpURLConnection? = null
        return try {
            val conn = URL(HomeAssistant.url(c) + path).openConnection() as HttpURLConnection
            con = conn
            conn.connectTimeout = 6000
            conn.readTimeout = 10000
            conn.requestMethod = method
            conn.setRequestProperty("Authorization", "Bearer " + HomeAssistant.token(c))
            conn.setRequestProperty("Content-Type", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Exception) {
            null
        } finally {
            con?.disconnect()
        }
    }

    private fun isOn(kind: Kind, state: String) = when (kind) {
        Kind.LOCK -> state == "locked" || state == "locking"
        else -> state == "on"
    }

    /** Blocking. Every light (light groups after the single ones), fan and lock. Null if HA can't be read. */
    fun devices(c: Context): List<Device>? {
        val body = request(c, "GET", "/api/states", null) ?: return null
        return try {
            val arr = JSONArray(body)
            val lights = ArrayList<Device>()
            val groups = ArrayList<Device>()
            val fans = ArrayList<Device>()
            val locks = ArrayList<Device>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("entity_id")
                val st = o.optString("state")
                if (id.isEmpty() || st == "unavailable" || st == "unknown") continue
                val at = o.optJSONObject("attributes")
                val name = at?.optString("friendly_name", "")?.trim().orEmpty().ifEmpty { id.substringAfter('.') }
                when (id.substringBefore('.')) {
                    "light" -> {
                        val g = at?.has("entity_id") == true
                        (if (g) groups else lights).add(Device(id, name, Kind.LIGHT, isOn(Kind.LIGHT, st), group = g))
                    }
                    "fan" -> fans.add(Device(id, name, Kind.FAN, isOn(Kind.FAN, st)))
                    "lock" -> locks.add(Device(id, name, Kind.LOCK, isOn(Kind.LOCK, st)))
                }
            }
            val byName = compareBy<Device, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            lights.sortedWith(byName) + groups.sortedWith(byName) + fans.sortedWith(byName) + locks.sortedWith(byName)
        } catch (e: Exception) {
            null
        }
    }

    /** Blocking. Asks HA to switch [d] to [want]. True if HA took the order. */
    private fun send(c: Context, d: Device, want: Boolean): Boolean {
        val domain = d.id.substringBefore('.')
        val service = when (d.kind) {
            Kind.LOCK -> if (want) "lock" else "unlock"
            else -> if (want) "turn_on" else "turn_off"
        }
        val body = JSONObject().put("entity_id", d.id).toString()
        return request(c, "POST", "/api/services/$domain/$service", body) != null
    }

    /** Blocking. What [d] is now, or null if it can't be read (or is still moving). */
    private fun read(c: Context, d: Device): Boolean? {
        val st = request(c, "GET", "/api/states/${d.id}", null)
            ?.let { runCatching { JSONObject(it).optString("state") }.getOrNull() } ?: return null
        if (st == "locking" || st == "unlocking" || st == "unavailable" || st == "unknown") return null
        return isOn(d.kind, st)
    }

    // ------------------------------------------------------------------ card

    private fun radius(d: Float): Float = if (NothingLook.enabled) NothingLook.r(8 * d) else 6 * d

    /**
     * The card's content: title, then the devices as small tiles, three to a row, filled with the
     * accent while on. [accent] is the app accent (the nothing accent in the nothing styles).
     * [onChange] runs after a device changed, so the tile can refresh its numbers.
     */
    @JvmOverloads
    fun card(ctx: Context, accent: Int, onChange: Runnable?, startEditing: Boolean = false): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20f), dp(16f), dp(20f), dp(16f))
        col.isClickable = true

        val small = TextView(ctx).apply {
            text = "HOME ASSISTANT"
            setTextColor(0xFF9A9A9A.toInt())
            textSize = 13f
            letterSpacing = 0.08f
        }
        col.addView(small)
        val head = TextView(ctx).apply {
            text = "home"
            setTextColor(Color.WHITE)
            textSize = 38f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        if (NothingLook.enabled) runCatching { NothingLook.dotsFont(head)?.let { head.typeface = it } }
        col.addView(head)
        val summary = TextView(ctx).apply {
            text = "loading…"
            setTextColor(0xFF9A9A9A.toInt())
            textSize = 15f
            setPadding(0, 0, 0, dp(6f))
        }
        col.addView(summary)

        val list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(ctx)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(list)
        val maxH = (ctx.resources.displayMetrics.heightPixels * 0.66f).toInt()
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.viewTreeObserver.addOnGlobalLayoutListener {
            if (scroll.height > maxH) scroll.layoutParams = scroll.layoutParams.also { it.height = maxH }
        }

        // "choose" / "done" at the top right: pick the favourite devices (Ludwig)
        val edit = TextView(ctx).apply {
            text = "choose"
            setTextColor(accent)
            textSize = 16f
            setPadding(dp(12f), dp(8f), 0, dp(8f))
            visibility = View.GONE
        }
        val top = FrameLayout(ctx)
        val head0 = col.getChildAt(1)
        col.removeView(head0)
        top.addView(head0)
        top.addView(edit, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))
        col.addView(top, 1)

        val app = ctx.applicationContext
        io.execute {
            val devs = devices(app)
            main.post {
                if (devs == null) {
                    summary.text = "can't reach home assistant"
                    return@post
                }
                if (devs.isEmpty()) {
                    summary.text = "no lights, fans or locks found"
                    return@post
                }
                edit.visibility = View.VISIBLE
                var editing = false
                lateinit var render: () -> Unit
                render = {
                    list.removeAllViews()
                    val favs = favourites(app)
                    if (editing) {
                        edit.text = "done"
                        summary.text = "tap the devices you want on the card"
                        chooser(ctx, list, devs, accent, favs)
                    } else {
                        edit.text = "choose"
                        val shown = if (favs.isNotEmpty()) devs.filter { it.id in favs }
                        else devs.filter { !it.group && (it.kind != Kind.LIGHT || it.on) }
                        val refresh = Runnable {
                            summary.text = summaryOf(devs.filter { !it.group }) +
                                if (favs.isEmpty()) "\nshowing lights that are on. tap choose to pick your devices" else ""
                        }
                        refresh.run()
                        if (shown.isEmpty()) summary.text = "none of your picked devices were found. tap choose"
                        grid(ctx, list, shown, accent, Runnable { refresh.run(); runCatching { onChange?.run() } })
                    }
                }
                edit.setOnClickListener {
                    editing = !editing
                    render()
                }
                editing = startEditing
                render()
            }
        }
        return col
    }

    // ------------------------------------------------------------------ favourites

    private fun prefs(c: Context) = c.getSharedPreferences("ha_devices", Context.MODE_PRIVATE)

    /** The device ids picked for the card; empty when none were picked yet. */
    fun favourites(c: Context): Set<String> =
        runCatching { prefs(c).getStringSet("favs", null)?.toSet() }.getOrNull() ?: emptySet()

    private fun saveFavourites(c: Context, ids: Set<String>) {
        runCatching { prefs(c).edit().putStringSet("favs", HashSet(ids)).apply() }
    }

    /** Every device with a tick box; tapping one adds or removes it from the favourites at once. */
    private fun chooser(ctx: Context, list: LinearLayout, devs: List<Device>, accent: Int, start: Set<String>) {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val picked = HashSet(start)
        var last: Kind? = null
        for (dev in devs) {
            if (dev.kind != last) {
                last = dev.kind
                list.addView(sectionTitle(ctx, dev.kind, accent))
            }
            val row = LinearLayout(ctx)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(8f), 0, dp(8f))
            row.isClickable = true
            val box = View(ctx)
            val boxBg = GradientDrawable().apply { setStroke(dp(2f), Color.WHITE) }
            box.background = boxBg
            fun paint() {
                val on = dev.id in picked
                boxBg.setColor(if (on) accent else Color.TRANSPARENT)
                boxBg.setStroke(dp(2f), if (on) accent else Color.WHITE)
            }
            paint()
            row.addView(box, LinearLayout.LayoutParams(dp(22f), dp(22f)))
            row.addView(TextView(ctx).apply {
                text = if (dev.group) "${dev.name} (group)" else dev.name
                setTextColor(Color.WHITE)
                textSize = 18f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.leftMargin = dp(14f) })
            row.setOnClickListener {
                if (!picked.add(dev.id)) picked.remove(dev.id)
                saveFavourites(ctx.applicationContext, picked)
                paint()
                box.scaleX = 0.8f
                box.scaleY = 0.8f
                box.animate().scaleX(1f).scaleY(1f).setDuration(160L).start()
            }
            list.addView(row)
        }
    }

    private fun sectionTitle(ctx: Context, k: Kind, accent: Int): View {
        val d = ctx.resources.displayMetrics.density
        return TextView(ctx).apply {
            text = when (k) { Kind.LIGHT -> "lights"; Kind.FAN -> "fans"; Kind.LOCK -> "locks"; Kind.HOME -> "" }
            setTextColor(accent)
            textSize = 20f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, (12 * d).toInt(), 0, (6 * d).toInt())
        }
    }

    /** The devices as small tiles, three to a row, grouped by kind. */
    private fun grid(ctx: Context, list: LinearLayout, shown: List<Device>, accent: Int, changed: Runnable) {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        for (k in Kind.values()) {
            val group = shown.filter { it.kind == k }
            if (group.isEmpty()) continue
            list.addView(sectionTitle(ctx, k, accent))
            var row: LinearLayout? = null
            group.forEachIndexed { i, dev ->
                if (i % 3 == 0) {
                    row = LinearLayout(ctx).also { r ->
                        list.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96f)).also { it.bottomMargin = dp(6f) })
                    }
                }
                row?.addView(cell(ctx, dev, accent, changed),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).also {
                        it.rightMargin = if (i % 3 == 2) 0 else dp(6f)
                    })
            }
            // keep the last row's tiles the same size as the others
            val left = (3 - group.size % 3) % 3
            repeat(left) { j ->
                row?.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).also { it.rightMargin = if (j == left - 1) 0 else dp(6f) })
            }
        }
    }

    private fun summaryOf(devs: List<Device>): String {
        val lights = devs.filter { it.kind == Kind.LIGHT }
        val on = lights.count { it.on }
        val parts = ArrayList<String>()
        if (lights.isNotEmpty()) parts.add(if (on == 0) "all lights off" else if (on == 1) "1 light on" else "$on lights on")
        val fans = devs.count { it.kind == Kind.FAN && it.on }
        if (fans > 0) parts.add(if (fans == 1) "fan on" else "$fans fans on")
        val locks = devs.filter { it.kind == Kind.LOCK }
        if (locks.isNotEmpty()) parts.add(if (locks.all { it.on }) "locked" else "unlocked")
        return parts.joinToString(" · ")
    }

    private fun cell(ctx: Context, dev: Device, accent: Int, changed: Runnable): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val offBg = 0xFF1F1F1F.toInt()
        val bg = GradientDrawable().apply { cornerRadius = radius(d); setColor(if (dev.on) accent else offBg) }
        val cell = FrameLayout(ctx)
        cell.background = bg
        cell.isClickable = true
        cell.foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { cornerRadius = radius(d); setColor(Color.WHITE) })
        val icon = DeviceIcon(ctx, dev.kind, Color.WHITE, ring = false)
        icon.set(dev.on, false)
        cell.addView(icon, FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.TOP or Gravity.START).also { it.setMargins(dp(6f), dp(6f), 0, 0) })
        val texts = LinearLayout(ctx)
        texts.orientation = LinearLayout.VERTICAL
        val name = TextView(ctx).apply {
            text = dev.name
            setTextColor(Color.WHITE)
            textSize = 13f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val state = TextView(ctx).apply {
            textSize = 11f
            setSingleLine(true)
            setPadding(0, dp(2f), 0, 0)
        }
        texts.addView(name)
        texts.addView(state)
        cell.addView(texts, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).also {
            it.setMargins(dp(10f), 0, dp(8f), dp(8f))
        })

        var shownOn = dev.on
        var colorAnim: ValueAnimator? = null
        fun paint(confirm: Boolean = false) {
            state.text = when {
                confirm -> "tap again to unlock"
                dev.kind == Kind.LOCK -> if (dev.on) "locked" else "unlocked"
                else -> if (dev.on) "on" else "off"
            }
            state.setTextColor(if (dev.on) 0xDDFFFFFF.toInt() else 0xFF9A9A9A.toInt())
            if (confirm) state.setTextColor(Color.WHITE)
            if (shownOn != dev.on) {
                val from = if (shownOn) accent else offBg
                val to = if (dev.on) accent else offBg
                shownOn = dev.on
                colorAnim?.cancel()
                colorAnim = ValueAnimator.ofArgb(from, to).apply {
                    duration = 220L
                    addUpdateListener { bg.setColor(it.animatedValue as Int) }
                    start()
                }
                icon.set(dev.on, true)
            }
        }
        paint()

        var armedUntil = 0L
        var gen = 0
        cell.setOnClickListener {
            // unlocking needs a second tap within 3 seconds
            if (dev.kind == Kind.LOCK && dev.on) {
                val now = System.currentTimeMillis()
                if (now > armedUntil) {
                    armedUntil = now + 3000
                    paint(confirm = true)
                    main.postDelayed({ if (System.currentTimeMillis() >= armedUntil) paint() }, 3100)
                    return@setOnClickListener
                }
                armedUntil = 0
            }
            // a small press pop, and the tile flips at once: no waiting on the network
            cell.animate().cancel()
            cell.scaleX = 0.94f
            cell.scaleY = 0.94f
            cell.animate().scaleX(1f).scaleY(1f).setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
            val want = !dev.on
            val was = dev.on
            val my = ++gen
            dev.on = want
            paint()
            changed.run()
            val app = ctx.applicationContext
            io.execute {
                val ok = runCatching { send(app, dev, want) }.getOrDefault(false)
                main.post {
                    if (my != gen) return@post
                    if (!ok) {
                        dev.on = was
                        paint()
                        changed.run()
                        Toast.makeText(app, "couldn't reach home assistant", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    // devices take a moment to report back: check twice, and only believe a
                    // different state if it is still different the second time
                    verify(app, dev, want, my, { gen }, 1200L) { real ->
                        if (real != null && real != want) {
                            verify(app, dev, want, my, { gen }, 3000L) { again ->
                                if (again != null && again != want) {
                                    dev.on = again
                                    paint()
                                }
                                changed.run()
                            }
                        } else {
                            changed.run()
                        }
                    }
                }
            }
        }
        return cell
    }

    private fun verify(c: Context, dev: Device, want: Boolean, my: Int, gen: () -> Int, delay: Long, then: (Boolean?) -> Unit) {
        main.postDelayed({
            if (my != gen()) return@postDelayed
            io.execute {
                val real = runCatching { read(c, dev) }.getOrNull()
                main.post { if (my == gen()) then(real) }
            }
        }, delay)
    }

    // ------------------------------------------------------------------ animated icon

    /** Bulb that glows on, fan that spins, lock whose shackle drops shut. Animates only while shown. */
    class DeviceIcon @JvmOverloads constructor(ctx: Context, private val kind: Kind, private val accent: Int, private val ring: Boolean = true) : View(ctx) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val path = Path()
        private val oval = RectF()
        private var level = 0f      // 0 off .. 1 on (locked for a lock)
        private var glow = 0f       // light: ring that spreads out once when it turns on
        private var angle = 0f      // fan blades
        private var on = false
        private var levelAnim: ValueAnimator? = null
        private var spin: ValueAnimator? = null

        fun set(nowOn: Boolean, animate: Boolean) {
            val turnedOn = nowOn && !on
            on = nowOn
            levelAnim?.cancel()
            if (!animate || !isAttachedToWindow) {
                level = if (on) 1f else 0f
                glow = 0f
            } else {
                val from = level
                levelAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = if (kind == Kind.LOCK) 320L else 420L
                    interpolator = DecelerateInterpolator(1.6f)
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        level = from + ((if (on) 1f else 0f) - from) * f
                        glow = if ((kind == Kind.LIGHT || kind == Kind.HOME) && turnedOn) f else 0f
                        invalidate()
                    }
                    start()
                }
            }
            syncSpin()
            invalidate()
        }

        private fun syncSpin() {
            if (kind != Kind.FAN) return
            if (on && isAttachedToWindow) {
                if (spin == null) {
                    spin = ValueAnimator.ofFloat(0f, 360f).apply {
                        duration = 1100L
                        repeatCount = ValueAnimator.INFINITE
                        interpolator = LinearInterpolator()
                        val a0 = angle
                        addUpdateListener { angle = (a0 + it.animatedValue as Float) % 360f; invalidate() }
                        start()
                    }
                }
            } else {
                spin?.cancel()
                spin = null
                if (isAttachedToWindow && kind == Kind.FAN) {
                    // coast to a stop instead of freezing
                    val from = angle
                    ValueAnimator.ofFloat(0f, 90f).apply {
                        duration = 700L
                        interpolator = DecelerateInterpolator(2f)
                        addUpdateListener { angle = (from + it.animatedValue as Float) % 360f; invalidate() }
                        start()
                    }
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            syncSpin()
        }

        override fun onDetachedFromWindow() {
            levelAnim?.cancel()
            spin?.cancel()
            spin = null
            super.onDetachedFromWindow()
        }

        private fun mix(a: Int, b: Int, f: Float): Int {
            val t = f.coerceIn(0f, 1f)
            fun ch(s: Int) = ((a shr s and 0xFF) + (((b shr s and 0xFF) - (a shr s and 0xFF)) * t)).toInt() shl s
            return ch(24) or ch(16) or ch(8) or ch(0)
        }

        override fun onDraw(c: Canvas) {
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val cx = width / 2f
            val cy = height / 2f
            val off = 0xB0FFFFFF.toInt()
            val ink = mix(off, accent, level)
            line.strokeWidth = s * 0.055f
            line.color = ink
            // ring like the music buttons, filled softly when on
            val rr = s / 2f - line.strokeWidth
            fill.color = (accent and 0x00FFFFFF) or ((0x38 * level).toInt() shl 24)
            if (ring) {
                c.drawCircle(cx, cy, rr, fill)
                c.drawCircle(cx, cy, rr, line)
            }
            when (kind) {
                Kind.LIGHT -> drawBulb(c, cx, cy, s, ink)
                Kind.FAN -> drawFan(c, cx, cy, s, ink)
                Kind.LOCK -> drawLock(c, cx, cy, s, ink)
                Kind.HOME -> drawHome(c, cx, cy, s)
            }
        }

        private fun drawBulb(c: Canvas, cx: Float, cy: Float, s: Float, ink: Int) {
            val r = s * 0.15f
            val by = cy - s * 0.05f
            if (glow > 0f && glow < 1f) {
                fill.color = (accent and 0x00FFFFFF) or (((1f - glow) * 0x90).toInt() shl 24)
                c.drawCircle(cx, by, r + s * 0.22f * glow, fill)
            }
            fill.color = (ink and 0x00FFFFFF) or ((0xFF * level).toInt() shl 24)
            c.drawCircle(cx, by, r, fill)
            c.drawCircle(cx, by, r, line)
            val baseTop = by + r * 0.95f
            c.drawLine(cx - r * 0.55f, baseTop + s * 0.04f, cx + r * 0.55f, baseTop + s * 0.04f, line)
            c.drawLine(cx - r * 0.4f, baseTop + s * 0.1f, cx + r * 0.4f, baseTop + s * 0.1f, line)
            if (level > 0.05f) {
                // little rays when lit
                val a = line.alpha
                line.alpha = (255 * level).toInt()
                for (k in 0 until 5) {
                    val ang = Math.toRadians((-150 + k * 30).toDouble())
                    val r1 = r + s * 0.06f
                    val r2 = r + s * 0.11f
                    c.drawLine(cx + (r1 * cos(ang)).toFloat(), by + (r1 * sin(ang)).toFloat(), cx + (r2 * cos(ang)).toFloat(), by + (r2 * sin(ang)).toFloat(), line)
                }
                line.alpha = a
            }
        }

        private fun drawFan(c: Canvas, cx: Float, cy: Float, s: Float, ink: Int) {
            c.save()
            c.rotate(angle, cx, cy)
            fill.color = ink
            val len = s * 0.24f
            val w = s * 0.09f
            for (k in 0 until 3) {
                c.save()
                c.rotate(k * 120f, cx, cy)
                oval.set(cx - w, cy - len, cx + w, cy - s * 0.03f)
                c.drawOval(oval, fill)
                c.restore()
            }
            c.restore()
            c.drawCircle(cx, cy, s * 0.045f, fill)
        }

        /** House outline; its window lights up in the accent while any light is on. */
        private fun drawHome(c: Canvas, cx: Float, cy: Float, s: Float) {
            line.color = mix(0xD0FFFFFF.toInt(), accent, level)
            val w = s * 0.34f
            val top = cy - s * 0.2f
            val eave = cy - s * 0.02f
            val bottom = cy + s * 0.2f
            path.reset()
            path.moveTo(cx - w / 2f - s * 0.05f, eave + s * 0.02f)
            path.lineTo(cx, top)
            path.lineTo(cx + w / 2f + s * 0.05f, eave + s * 0.02f)
            path.moveTo(cx - w / 2f, eave - s * 0.02f)
            path.lineTo(cx - w / 2f, bottom)
            path.lineTo(cx + w / 2f, bottom)
            path.lineTo(cx + w / 2f, eave - s * 0.02f)
            c.drawPath(path, line)
            val win = s * 0.11f
            val wy = (eave + bottom) / 2f
            oval.set(cx - win / 2f, wy - win / 2f, cx + win / 2f, wy + win / 2f)
            if (glow > 0f && glow < 1f) {
                fill.color = (accent and 0x00FFFFFF) or (((1f - glow) * 0x80).toInt() shl 24)
                c.drawCircle(cx, wy, win * (0.8f + 1.6f * glow), fill)
            }
            fill.color = mix(0x00FFFFFF, accent, level)
            c.drawRect(oval, fill)
            c.drawRect(oval, line)
        }

        private fun drawLock(c: Canvas, cx: Float, cy: Float, s: Float, ink: Int) {
            val bw = s * 0.32f
            val bh = s * 0.24f
            val top = cy - s * 0.02f
            // shackle: lifted and to the side when unlocked, drops into the body when locked
            val lift = (1f - level) * s * 0.08f
            val sw = bw * 0.62f
            path.reset()
            val sx = cx - sw / 2f
            val shTop = top - s * 0.2f - lift
            oval.set(sx, shTop, sx + sw, shTop + sw)
            path.moveTo(sx, top - lift * (if (level < 1f) 1f else 0f))
            path.lineTo(sx, shTop + sw / 2f)
            path.arcTo(oval, 180f, 180f)
            path.lineTo(sx + sw, top - lift)
            c.drawPath(path, line)
            oval.set(cx - bw / 2f, top, cx + bw / 2f, top + bh)
            fill.color = (ink and 0x00FFFFFF) or ((0xFF * level).toInt() shl 24)
            c.drawRoundRect(oval, s * 0.04f, s * 0.04f, fill)
            c.drawRoundRect(oval, s * 0.04f, s * 0.04f, line)
        }
    }
}
