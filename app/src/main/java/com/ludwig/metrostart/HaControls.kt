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

    enum class Kind { LIGHT, FAN, LOCK, HOME, POWER }

    class Device(val id: String, val name: String, val kind: Kind, var on: Boolean, var busy: Boolean = false, val group: Boolean = false) {
        var level: Int? = null      // brightness (lights) or speed (fans), 0..100
        var dimmable = false        // light: has brightness; fan: has speeds
        var colour = false          // light: any colour mode
        var temp = false            // light: white temperature
        var rgb: Int? = null        // light: current colour
        var step = 1                // fan: speed step in %
    }

    /** Reads brightness, colour and speed abilities from a state's attributes. */
    private fun abilities(dev: Device, at: JSONObject?) {
        if (at == null) return
        runCatching {
            if (dev.kind == Kind.LIGHT) {
                val modes = at.optJSONArray("supported_color_modes")
                val list = (0 until (modes?.length() ?: 0)).mapNotNull { modes?.optString(it) }
                dev.dimmable = list.any { it != "onoff" } || at.has("brightness")
                dev.colour = list.any { it in setOf("hs", "rgb", "rgbw", "rgbww", "xy") }
                dev.temp = list.contains("color_temp")
                val b = at.optDouble("brightness", Double.NaN)
                dev.level = if (b.isNaN()) (if (dev.on) null else 0) else Math.round(b * 100 / 255).toInt().coerceIn(1, 100)
                val c = at.optJSONArray("rgb_color")
                if (c != null && c.length() >= 3) dev.rgb = Color.rgb(c.optInt(0), c.optInt(1), c.optInt(2))
            } else if (dev.kind == Kind.FAN) {
                dev.dimmable = (at.optInt("supported_features", 0) and 1) != 0 || at.has("percentage")
                val pc = at.optDouble("percentage", Double.NaN)
                dev.level = if (pc.isNaN()) (if (dev.on) null else 0) else pc.toInt().coerceIn(0, 100)
                val st = at.optDouble("percentage_step", 1.0)
                dev.step = if (st.isNaN() || st < 1) 1 else st.toInt().coerceIn(1, 100)
            }
        }
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------ network

    private fun request(c: Context, method: String, path: String, body: String?): String? = try {
        val headers = mapOf(
            "Authorization" to "Bearer " + HomeAssistant.token(c),
            "Content-Type" to "application/json",
        )
        val (code, bytes) = ServerUrl.executeAuth(
            HomeAssistant.url(c) + path,
            method,
            6000,
            10000,
            headers,
            body?.toByteArray(Charsets.UTF_8),
        )
        if (code in 200..299 && bytes != null) bytes.toString(Charsets.UTF_8) else null
    } catch (e: Exception) {
        null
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
                        (if (g) groups else lights).add(Device(id, name, Kind.LIGHT, isOn(Kind.LIGHT, st), group = g).also { abilities(it, at) })
                    }
                    "fan" -> fans.add(Device(id, name, Kind.FAN, isOn(Kind.FAN, st)).also { abilities(it, at) })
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

    /** A light's own colour; white-only lights glow warm white. */
    fun lightColor(dev: Device): Int = dev.rgb ?: 0xFFFFC98A.toInt()

    /** Bright colours (yellow, white) need dark text and icons on top. */
    /** [c] lifted a third of the way to white: the peak of a light glowing in. */
    fun bloom(c: Int): Int {
        fun up(v: Int) = v + ((255 - v) * 0.35f).toInt()
        return Color.argb(Color.alpha(c), up(Color.red(c)), up(Color.green(c)), up(Color.blue(c)))
    }

    fun bright(c: Int): Boolean = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255 > 0.62

    fun radius(d: Float): Float = Corners.inner(d) // the same corner as every box in a card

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
            setTextColor(if (NothingLook.enabled) accent else AccentText.readable(accent))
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
                var detail: Device? = null
                lateinit var render: () -> Unit
                val changedAll = Runnable { runCatching { onChange?.run() } }
                render = {
                    list.removeAllViews()
                    val favs = favourites(app)
                    val open = detail
                    if (open != null) {
                        edit.text = "back"
                        summary.text = ""
                        detailView(ctx, list, open, accent, changedAll)
                    } else if (editing) {
                        edit.text = "done"
                        summary.text = "tap the devices you want on the card"
                        chooser(ctx, list, devs, accent, favs)
                    } else {
                        edit.text = "choose"
                        val shown = if (favs.isNotEmpty()) devs.filter { it.id in favs }
                        else devs.filter { !it.group && (it.kind != Kind.LIGHT || it.on) }
                        val refresh = Runnable {
                            summary.text = summaryOf(devs.filter { !it.group }) +
                                (if (favs.isEmpty()) "\nshowing lights that are on. tap choose to pick your devices" else "") +
                                "\nhold a light or fan for brightness, colour and speed"
                        }
                        refresh.run()
                        if (shown.isEmpty()) summary.text = "none of your picked devices were found. tap choose"
                        grid(ctx, list, shown, accent, Runnable { refresh.run(); runCatching { onChange?.run() } }) { dev ->
                            detail = dev
                            render()
                        }
                    }
                    // the card's one entrance: devices, a device's detail or the chooser rise in
                    CardMotion.rise(list)
                }
                edit.setOnClickListener {
                    if (detail != null) detail = null else editing = !editing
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
            text = when (k) { Kind.LIGHT -> "lights"; Kind.FAN -> "fans"; Kind.LOCK -> "locks"; else -> "" }
            setTextColor(if (NothingLook.enabled) accent else AccentText.readable(accent))
            textSize = 20f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, (12 * d).toInt(), 0, (6 * d).toInt())
        }
    }

    /** The devices as small tiles, three to a row, grouped by kind. */
    private fun grid(ctx: Context, list: LinearLayout, shown: List<Device>, accent: Int, changed: Runnable, hold: (Device) -> Unit) {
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
                row?.addView(cell(ctx, dev, accent, changed, hold),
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

    private fun cell(ctx: Context, dev: Device, accent: Int, changed: Runnable, hold: (Device) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val offBg = 0xFF1F1F1F.toInt()
        // a light that's on shows its own colour (Ludwig), other devices the accent
        fun onColor() = if (dev.kind == Kind.LIGHT) lightColor(dev) else accent
        val bg = GradientDrawable().apply { cornerRadius = radius(d); setColor(if (dev.on) onColor() else offBg) }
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
                dev.on && dev.dimmable && (dev.level ?: 0) > 0 -> "on · ${dev.level}%"
                else -> if (dev.on) "on" else "off"
            }
            // dark text and icon on a bright light colour (yellow, white)
            val dark = dev.on && bright(onColor())
            val ink = if (dark) 0xFF111111.toInt() else Color.WHITE
            name.setTextColor(ink)
            icon.tint(ink)
            state.setTextColor(if (dev.on) (ink and 0x00FFFFFF) or 0xDD000000.toInt() else 0xFF9A9A9A.toInt())
            if (confirm) state.setTextColor(Color.WHITE)
            if (shownOn != dev.on) {
                val from = if (shownOn) onColor() else offBg
                val to = if (dev.on) onColor() else offBg
                shownOn = dev.on
                colorAnim?.cancel()
                // a light glows in (Dec 17): it swells a touch brighter than its colour, then
                // settles, like a bulb warming up; off and other devices stay quick
                val glowIn = dev.on && dev.kind == Kind.LIGHT
                colorAnim = (if (glowIn) ValueAnimator.ofArgb(from, bloom(to), to) else ValueAnimator.ofArgb(from, to)).apply {
                    duration = if (glowIn) 560L else 220L
                    interpolator = DecelerateInterpolator(if (glowIn) 1.2f else 1f)
                    addUpdateListener { bg.setColor(it.animatedValue as Int) }
                    start()
                }
                icon.set(dev.on, true)
            }
        }
        paint()

        var armedUntil = 0L
        var gen = 0
        // hold a light or fan: brightness, colour, speed
        if (dev.kind != Kind.LOCK) {
            cell.setOnLongClickListener {
                runCatching { cell.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
                hold(dev)
                true
            }
        }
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

    // ------------------------------------------------------------------ brightness, colour, speed

    /** Blocking. Any service call with a JSON body; true if HA took it. */
    private fun call(c: Context, domain: String, service: String, body: JSONObject): Boolean =
        request(c, "POST", "/api/services/$domain/$service", body.toString()) != null

    private fun callAsync(c: Context, domain: String, service: String, body: JSONObject, done: Runnable) {
        val app = c.applicationContext
        io.execute {
            val ok = runCatching { call(app, domain, service, body) }.getOrDefault(false)
            main.post {
                if (!ok) Toast.makeText(app, "couldn't reach home assistant", Toast.LENGTH_SHORT).show()
                runCatching { done.run() }
            }
        }
    }

    /** One device opened up: big icon, name, and its sliders. Calls go out when a finger lifts. */
    private fun detailView(ctx: Context, list: LinearLayout, dev: Device, accent: Int, changed: Runnable) {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val top = LinearLayout(ctx)
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(0, dp(8f), 0, dp(12f))
        val icon = DeviceIcon(ctx, dev.kind, if (dev.kind == Kind.LIGHT) lightColor(dev) else accent)
        icon.set(dev.on, false)
        top.addView(icon, LinearLayout.LayoutParams(dp(64f), dp(64f)))
        val texts = LinearLayout(ctx)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(TextView(ctx).apply {
            text = dev.name
            setTextColor(Color.WHITE)
            textSize = 24f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        })
        val state = TextView(ctx).apply { textSize = 14f; setTextColor(0xFF9A9A9A.toInt()) }
        texts.addView(state)
        top.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.leftMargin = dp(16f) })
        list.addView(top)
        val dom = dev.id.substringBefore('.')
        fun showState() {
            state.text = when {
                !dev.on -> "off"
                dev.kind == Kind.FAN && dev.dimmable -> "speed ${dev.level ?: 100}%"
                dev.dimmable -> "on · ${dev.level ?: 100}%"
                else -> "on"
            }
        }
        showState()
        fun label(t: String) = TextView(ctx).apply {
            text = t
            setTextColor(if (NothingLook.enabled) accent else AccentText.readable(accent))
            textSize = 18f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, dp(14f), 0, dp(8f))
        }
        fun live(v: Int) {
            dev.level = v
            val now = v > 0
            if (now != dev.on) {
                dev.on = now
                icon.set(now, true)
            }
            showState()
        }

        var slider: Slider? = null
        if (dev.dimmable) {
            list.addView(label(if (dev.kind == Kind.FAN) "speed" else "brightness"))
            val step = if (dev.kind == Kind.FAN) dev.step else 1
            val sl = Slider(ctx, if (dev.kind == Kind.LIGHT) lightColor(dev) else accent, step)
            slider = sl
            sl.value = if (dev.on) (dev.level ?: 100) else 0
            sl.onMove = { live(it) }
            sl.onRelease = { v ->
                live(v)
                val body = JSONObject().put("entity_id", dev.id)
                when {
                    v == 0 -> callAsync(ctx, dom, "turn_off", body, changed)
                    dev.kind == Kind.FAN -> callAsync(ctx, dom, "set_percentage", body.put("percentage", v), changed)
                    else -> callAsync(ctx, dom, "turn_on", body.put("brightness_pct", v), changed)
                }
            }
            list.addView(sl, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52f)))
        }

        if (dev.kind == Kind.LIGHT && dev.colour) {
            list.addView(label("colour"))
            val hue = HueStrip(ctx)
            dev.rgb?.let { c ->
                val hsv = FloatArray(3)
                Color.colorToHSV(c, hsv)
                hue.hue = hsv[0]
            }
            hue.onRelease = { h ->
                val c = Color.HSVToColor(floatArrayOf(h, 1f, 1f))
                dev.rgb = c
                icon.tint(c)
                slider?.tint(c)
                if (!dev.on) live(dev.level?.takeIf { it > 0 } ?: 100)
                val body = JSONObject().put("entity_id", dev.id)
                    .put("rgb_color", JSONArray().put(Color.red(c)).put(Color.green(c)).put(Color.blue(c)))
                callAsync(ctx, dom, "turn_on", body, changed)
            }
            list.addView(hue, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f)))
        }

        if (dev.kind == Kind.LIGHT && (dev.temp || dev.colour)) {
            if (!dev.colour) list.addView(label("white"))
            val whites = LinearLayout(ctx)
            whites.setPadding(0, dp(10f), 0, 0)
            val opts = listOf("warm" to 2700, "neutral" to 4000, "cool" to 6000)
            opts.forEachIndexed { i, (name, k) ->
                val chip = TextView(ctx).apply {
                    text = name
                    gravity = Gravity.CENTER
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        cornerRadius = radius(d)
                        setColor(when (k) { 2700 -> 0xFF6B4A22.toInt(); 4000 -> 0xFF4A4A40.toInt(); else -> 0xFF2E4058.toInt() })
                    }
                    isClickable = true
                    setOnClickListener {
                        animate().cancel()
                        scaleX = 0.92f
                        scaleY = 0.92f
                        animate().scaleX(1f).scaleY(1f).setDuration(160L).start()
                        if (!dev.on) live(dev.level?.takeIf { it > 0 } ?: 100)
                        val body = JSONObject().put("entity_id", dev.id)
                        dev.rgb = when (k) { 2700 -> 0xFFFFB46B.toInt(); 4000 -> 0xFFFFD9B0.toInt(); else -> 0xFFFFF4EC.toInt() }
                        dev.rgb?.let { icon.tint(it); slider?.tint(it) }
                        if (dev.temp) body.put("color_temp_kelvin", k)
                        else body.put("rgb_color", when (k) {
                            2700 -> JSONArray().put(255).put(170).put(90)
                            4000 -> JSONArray().put(255).put(220).put(180)
                            else -> JSONArray().put(255).put(255).put(255)
                        })
                        callAsync(ctx, dom, "turn_on", body, changed)
                    }
                }
                whites.addView(chip, LinearLayout.LayoutParams(0, dp(44f), 1f).also { it.rightMargin = if (i < opts.size - 1) dp(6f) else 0 })
            }
            list.addView(whites)
        }

        if (!dev.dimmable && !(dev.kind == Kind.LIGHT && (dev.colour || dev.temp))) {
            list.addView(TextView(ctx).apply {
                text = "this one only turns on and off"
                setTextColor(0xFF9A9A9A.toInt())
                textSize = 15f
                setPadding(0, dp(8f), 0, 0)
            })
        }
    }

    /** A wide rounded bar filled with the accent up to its value, the % written inside. */
    class Slider(ctx: Context, accent: Int, private val step: Int) : View(ctx) {
        fun tint(c: Int) {
            fg.color = c
            text.color = if (bright(c)) 0xFF111111.toInt() else Color.WHITE
            invalidate()
        }

        var value = 0
            set(v) { field = v.coerceIn(0, 100); invalidate() }
        var onMove: ((Int) -> Unit)? = null
        var onRelease: ((Int) -> Unit)? = null
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1F1F1F.toInt() }
        private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (bright(accent)) 0xFF111111.toInt() else Color.WHITE
            textSize = 16 * ctx.resources.displayMetrics.density
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val rad = HaControls.radius(resources.displayMetrics.density).coerceAtLeast(2f)
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            c.drawRoundRect(r, rad, rad, bg)
            if (value > 0) {
                c.save()
                c.clipRect(0f, 0f, width * value / 100f, height.toFloat())
                c.drawRoundRect(r, rad, rad, fg)
                c.restore()
            }
            val pad = 14 * resources.displayMetrics.density
            val tc = text.color
            if (value < 20) text.color = Color.WHITE // the % sits on the dark part of the bar
            c.drawText(if (value == 0) "off" else "$value%", pad, height / 2f - (text.descent() + text.ascent()) / 2f, text)
            text.color = tc
        }

        private fun at(x: Float): Int {
            val raw = (x / width.coerceAtLeast(1) * 100f).coerceIn(0f, 100f)
            val s = step.coerceAtLeast(1)
            return (Math.round(raw / s) * s).coerceIn(0, 100)
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    value = at(e.x); onMove?.invoke(value)
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val v = at(e.x)
                    if (v != value) { value = v; onMove?.invoke(value) }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    value = at(e.x); onRelease?.invoke(value)
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                android.view.MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
    }

    /** A rainbow bar; slide along it to pick the light's colour. */
    class HueStrip(ctx: Context) : View(ctx) {
        var hue = 30f
            set(v) { field = v.coerceIn(0f, 360f); invalidate() }
        var onRelease: ((Float) -> Unit)? = null
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val cols = IntArray(13) { Color.HSVToColor(floatArrayOf(it * 30f, 1f, 1f)) }
            bar.shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), 0f, cols, null, android.graphics.Shader.TileMode.CLAMP)
        }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val rad = HaControls.radius(d).coerceAtLeast(2f)
            val inset = height / 2f
            r.set(0f, height * 0.2f, width.toFloat(), height * 0.8f)
            c.drawRoundRect(r, rad, rad, bar)
            val x = inset + (width - 2 * inset) * hue / 360f
            dot.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
            ring.strokeWidth = 3 * d
            c.drawCircle(x, height / 2f, height / 2f - 3 * d, dot)
            c.drawCircle(x, height / 2f, height / 2f - 3 * d, ring)
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            val inset = height / 2f
            val h = ((e.x - inset) / (width - 2 * inset).coerceAtLeast(1f) * 360f).coerceIn(0f, 360f)
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); hue = h }
                android.view.MotionEvent.ACTION_MOVE -> hue = h
                android.view.MotionEvent.ACTION_UP -> {
                    hue = h; onRelease?.invoke(hue)
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                android.view.MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
    }

    // ------------------------------------------------------------------ animated icon

    /** Bulb that glows on, fan that spins, lock whose shackle drops shut. Animates only while shown. */
    /** A fan at full speed turns once every 1.1 s; turned on, it takes this long to get there. */
    private const val FULL_DEG_PER_MS = 360f / 1100f
    private const val SPIN_UP_MS = 900f

    class DeviceIcon @JvmOverloads constructor(ctx: Context, private val kind: Kind, private var accent: Int, private val ring: Boolean = true) : View(ctx) {
        /** New colour for the "on" state (a light's own colour). */
        fun tint(c: Int) {
            accent = c
            invalidate()
        }

        /**
         * Thin look of the launcher's round music buttons (RoundIcon): thin white ring and a smaller
         * glyph. Used by the small power button on the Home Assistant tile (Ludwig, Dec 19).
         */
        var thin = false
            set(v) {
                field = v
                invalidate()
            }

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
                        glow = if (kind != Kind.FAN && kind != Kind.LOCK && turnedOn) f else 0f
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
                    // spins up from still to full speed (Dec 17), then turns steadily while shown
                    val rampUp = levelAnim?.isRunning == true
                    spin = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 1100L
                        repeatCount = ValueAnimator.INFINITE
                        interpolator = LinearInterpolator()
                        val a0 = angle
                        addUpdateListener {
                            val t = currentPlayTime.toFloat()
                            // degrees turned after t ms: speed grows over SPIN_UP_MS, then steady
                            val deg = if (!rampUp) t * FULL_DEG_PER_MS
                            else if (t < SPIN_UP_MS) 0.5f * FULL_DEG_PER_MS * t * t / SPIN_UP_MS
                            else FULL_DEG_PER_MS * (t - SPIN_UP_MS / 2f)
                            angle = (a0 + deg) % 360f
                            invalidate()
                        }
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
            val off = if (thin) 0xFFFFFFFF.toInt() else 0xB0FFFFFF.toInt()
            val ink = mix(off, accent, level)
            line.strokeWidth = if (thin) maxOf(1.5f, s * 0.045f) else s * 0.055f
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
                Kind.POWER -> drawPower(c, cx, cy, s)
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

        /** Power symbol: an open ring with a bar through its gap, in the accent while a light is on. */
        private fun drawPower(c: Canvas, cx: Float, cy: Float, s: Float) {
            line.color = mix(if (thin) 0xFFFFFFFF.toInt() else 0xD0FFFFFF.toInt(), accent, level)
            val r = s * (if (thin) 0.17f else 0.2f)
            if (glow > 0f && glow < 1f) {
                fill.color = (accent and 0x00FFFFFF) or (((1f - glow) * 0x70).toInt() shl 24)
                c.drawCircle(cx, cy, r * (1f + 0.6f * glow), fill)
            }
            oval.set(cx - r, cy - r + s * 0.02f, cx + r, cy + r + s * 0.02f)
            c.drawArc(oval, -60f, 300f, false, line)
            c.drawLine(cx, cy - r - s * 0.04f, cx, cy - s * 0.01f, line)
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
