package com.ludwig.metrostart

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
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

    enum class Kind { LIGHT, FAN, LOCK }

    class Device(val id: String, val name: String, val kind: Kind, var on: Boolean, var busy: Boolean = false)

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

    /** Blocking. Every light (groups only if there are no single lights), fan and lock. Null if HA can't be read. */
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
                    "light" -> (if (at?.has("entity_id") == true) groups else lights).add(Device(id, name, Kind.LIGHT, isOn(Kind.LIGHT, st)))
                    "fan" -> fans.add(Device(id, name, Kind.FAN, isOn(Kind.FAN, st)))
                    "lock" -> locks.add(Device(id, name, Kind.LOCK, isOn(Kind.LOCK, st)))
                }
            }
            val byName = compareBy<Device, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            (lights.ifEmpty { groups }).sortedWith(byName) + fans.sortedWith(byName) + locks.sortedWith(byName)
        } catch (e: Exception) {
            null
        }
    }

    /** Blocking. Asks HA to switch [d] to [want], then reads back what it really is now. */
    private fun set(c: Context, d: Device, want: Boolean): Boolean? {
        val domain = d.id.substringBefore('.')
        val service = when (d.kind) {
            Kind.LOCK -> if (want) "lock" else "unlock"
            else -> if (want) "turn_on" else "turn_off"
        }
        val body = JSONObject().put("entity_id", d.id).toString()
        request(c, "POST", "/api/services/$domain/$service", body) ?: return null
        // locks can take a moment; read the state once, fall back to what we asked for
        val st = request(c, "GET", "/api/states/${d.id}", null)
            ?.let { runCatching { JSONObject(it).optString("state") }.getOrNull() }
        return when {
            st == null -> want
            d.kind == Kind.LOCK && (st == "locking" || st == "unlocking") -> want
            else -> isOn(d.kind, st)
        }
    }

    // ------------------------------------------------------------------ card

    /**
     * The card's content: title, then the devices in rows. [accent] is the app accent (the
     * nothing accent in the nothing styles). [onChange] runs after any device changed, so the
     * tile can refresh its numbers.
     */
    fun card(ctx: Context, accent: Int, onChange: Runnable?): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(24f), dp(16f), dp(24f), dp(16f))
        col.isClickable = true

        val small = TextView(ctx).apply {
            text = "HOME ASSISTANT"
            setTextColor(0xFF9A9A9A.toInt())
            textSize = 14f
        }
        col.addView(small)
        val head = TextView(ctx).apply {
            text = "home"
            setTextColor(Color.WHITE)
            textSize = 34f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, 0, 0, dp(6f))
        }
        if (NothingLook.enabled) runCatching { NothingLook.dotsFont(head)?.let { head.typeface = it } }
        col.addView(head)

        val status = TextView(ctx).apply {
            text = "loading…"
            setTextColor(0xFF9A9A9A.toInt())
            textSize = 15f
            setPadding(0, dp(8f), 0, dp(8f))
        }
        col.addView(status)

        val list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(ctx)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(list)
        val maxH = (ctx.resources.displayMetrics.heightPixels * 0.62f).toInt()
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.viewTreeObserver.addOnGlobalLayoutListener {
            if (scroll.height > maxH) scroll.layoutParams = scroll.layoutParams.also { it.height = maxH }
        }

        val app = ctx.applicationContext
        io.execute {
            val devs = devices(app)
            main.post {
                if (devs == null) {
                    status.text = "can't reach home assistant"
                    return@post
                }
                if (devs.isEmpty()) {
                    status.text = "no lights, fans or locks found"
                    return@post
                }
                status.visibility = View.GONE
                var last: Kind? = null
                for (dev in devs) {
                    if (dev.kind != last) {
                        last = dev.kind
                        list.addView(section(ctx, dev.kind, devs, accent, onChange))
                    }
                    list.addView(row(ctx, dev, accent, onChange))
                }
            }
        }
        return col
    }

    private fun section(ctx: Context, k: Kind, all: List<Device>, accent: Int, onChange: Runnable?): View {
        val d = ctx.resources.displayMetrics.density
        val tv = TextView(ctx).apply {
            text = when (k) { Kind.LIGHT -> "lights"; Kind.FAN -> "fans"; Kind.LOCK -> "locks" }
            setTextColor(accent)
            textSize = 20f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, (14 * d).toInt(), 0, (4 * d).toInt())
        }
        return tv
    }

    private fun row(ctx: Context, dev: Device, accent: Int, onChange: Runnable?): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val r = LinearLayout(ctx)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, dp(6f), 0, dp(6f))
        r.isClickable = true
        r.background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, android.graphics.drawable.ColorDrawable(Color.WHITE),
        )
        val icon = DeviceIcon(ctx, dev.kind, accent)
        icon.set(dev.on, false)
        r.addView(icon, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        val texts = LinearLayout(ctx)
        texts.orientation = LinearLayout.VERTICAL
        val name = TextView(ctx).apply {
            text = dev.name
            setTextColor(Color.WHITE)
            textSize = 19f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val state = TextView(ctx).apply {
            textSize = 13f
            setSingleLine(true)
        }
        texts.addView(name)
        texts.addView(state)
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.leftMargin = dp(14f) })

        fun label(confirm: Boolean = false) {
            state.text = when {
                confirm -> "tap again to unlock"
                dev.busy -> "…"
                dev.kind == Kind.LOCK -> if (dev.on) "locked" else "unlocked"
                else -> if (dev.on) "on" else "off"
            }
            state.setTextColor(if (confirm || dev.on) accent else 0xFF9A9A9A.toInt())
            r.alpha = if (dev.busy) 0.7f else 1f
        }
        label()

        var armedUntil = 0L
        r.setOnClickListener {
            if (dev.busy) return@setOnClickListener
            // unlocking needs a second tap within 3 seconds
            if (dev.kind == Kind.LOCK && dev.on) {
                val now = System.currentTimeMillis()
                if (now > armedUntil) {
                    armedUntil = now + 3000
                    label(confirm = true)
                    main.postDelayed({ if (System.currentTimeMillis() >= armedUntil && !dev.busy) label() }, 3100)
                    return@setOnClickListener
                }
                armedUntil = 0
            }
            val want = !dev.on
            val was = dev.on
            dev.on = want
            dev.busy = true
            icon.set(want, true) // answer the tap right away, put it back if HA says no
            label()
            val app = ctx.applicationContext
            io.execute {
                val got = runCatching { set(app, dev, want) }.getOrNull()
                main.post {
                    dev.busy = false
                    if (got == null) {
                        dev.on = was
                        Toast.makeText(app, "couldn't reach home assistant", Toast.LENGTH_SHORT).show()
                    } else {
                        dev.on = got
                    }
                    icon.set(dev.on, true)
                    label()
                    runCatching { onChange?.run() }
                }
            }
        }
        return r
    }

    // ------------------------------------------------------------------ animated icon

    /** Bulb that glows on, fan that spins, lock whose shackle drops shut. Animates only while shown. */
    class DeviceIcon(ctx: Context, private val kind: Kind, private val accent: Int) : View(ctx) {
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
                        glow = if (kind == Kind.LIGHT && turnedOn) f else 0f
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
            c.drawCircle(cx, cy, rr, fill)
            c.drawCircle(cx, cy, rr, line)
            when (kind) {
                Kind.LIGHT -> drawBulb(c, cx, cy, s, ink)
                Kind.FAN -> drawFan(c, cx, cy, s, ink)
                Kind.LOCK -> drawLock(c, cx, cy, s, ink)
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
