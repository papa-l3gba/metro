package com.ludwig.metrostart

import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsetsController
import android.widget.ImageView
import android.widget.TextView

/**
 * The "nothing" tile style (Ludwig's Nothing OS screenshots): plain dark grey (or white) rounded
 * tiles on a black (or light grey) page with a faint dot grid, monochrome icons, big numbers in a
 * dot-matrix font (Doto, SIL OFL), tiny uppercase labels in a monospace font (Space Mono, SIL OFL)
 * and red counts. Only how Start looks changes: tile sizes, spots and the locked margins stay.
 *
 * Prefs: "nothing" (boolean) turns it on, "nothingLight" (boolean) picks the light version.
 * Both are read null-safe with false as fallback, so older data simply keeps its style.
 */
object NothingLook {

    @JvmStatic
    var enabled = false

    @JvmStatic
    var light = false

    /** Nothing colours and fonts with flat rectangular Windows tiles (no round corners). */
    @JvmStatic
    var square = false

    /** A corner radius, or 0 for the rectangular variant. */
    @JvmStatic
    fun r(px: Float): Float = if (square) 0f else px

    /** Nothing's own red: the accent until Ludwig picks another one. */
    const val DEFAULT_RED = 0xFFD71921.toInt()

    /**
     * The nothing style's accent, for counts, the dot before the date, the clock's separators and
     * every page's highlights. Red unless another colour was picked (pref "nothingAccent").
     */
    @JvmField
    var RED = DEFAULT_RED

    /** Picks the nothing accent; null goes back to Nothing's red. */
    @JvmStatic
    fun setAccent(sp: SharedPreferences?, c: Int?) {
        RED = c ?: DEFAULT_RED
        runCatching {
            val e = sp?.edit() ?: return@runCatching
            if (c == null) e.remove("nothingAccent") else e.putInt("nothingAccent", c)
            e.apply()
        }
    }

    /** The highlight colour: the nothing style's red while it is on, else [normal]. */
    @JvmStatic
    fun accentOr(normal: Int): Int = if (enabled) RED else normal

    /** The highlight colour used as WRITING on the black pages, in every style: lightened if too dark to read. */
    @JvmStatic
    fun textAccentOr(normal: Int): Int = AccentText.readable(if (enabled) RED else normal)

    private const val TILE_DARK = 0xFF1C1C1C.toInt()
    private const val TILE_LIGHT = 0xFFFFFFFF.toInt()
    private const val PAGE_DARK = 0xFF000000.toInt()
    private const val PAGE_LIGHT = 0xFFE9E9E9.toInt()
    private const val INK_LIGHT = 0xFF141414.toInt()

    private var dots: Typeface? = null
    private var mono: Typeface? = null
    private var loaded = false

    @JvmStatic
    fun load(sp: SharedPreferences?) {
        val p = sp ?: return
        enabled = runCatching { p.getBoolean("nothing", false) }.getOrDefault(false)
        light = enabled && runCatching { p.getBoolean("nothingLight", false) }.getOrDefault(false)
        square = enabled && runCatching { p.getBoolean("nothingSquare", false) }.getOrDefault(false)
        // old data has no pick (or a wrong type): Nothing's red
        RED = runCatching { if (p.contains("nothingAccent")) p.getInt("nothingAccent", DEFAULT_RED) else DEFAULT_RED }
            .getOrDefault(DEFAULT_RED)
    }

    private fun fonts(v: View) {
        if (loaded) return
        loaded = true
        val res = v.resources ?: return
        dots = runCatching { res.getFont(R.font.doto_black) }.getOrNull()
        mono = runCatching { res.getFont(R.font.space_mono) }.getOrNull()
    }

    @JvmStatic
    fun dotsFont(v: View): Typeface? {
        fonts(v)
        return dots
    }

    @JvmStatic
    fun monoFont(v: View): Typeface? {
        fonts(v)
        return mono
    }

    /** Tile colour: dark grey, or white in the light version. */
    @JvmStatic
    fun tileColor(): Int = if (light) TILE_LIGHT else TILE_DARK

    /** Main text and icon colour on the tiles. */
    @JvmStatic
    fun ink(): Int = if (light) INK_LIGHT else Color.WHITE

    @JvmStatic
    fun tile(radius: Float): GradientDrawable = TileCorners.solid(tileColor(), r(radius))

    /** A Nothing tile in the colour picked for it, or the plain grey/white one by default. */
    @JvmStatic
    fun tile(v: View?, radius: Float, custom: Int?): GradientDrawable {
        v?.setTag(R.id.metro_tint, NothingColors.inkFor(custom))
        val color = custom ?: tileColor()
        val strokePx = if (custom == null && !light && v != null) maxOf(1, (v.resources.displayMetrics.density * 0.75f).toInt()) else 0
        return TileCorners.solid(color, r(radius), strokePx, 0xFF2A2A2A.toInt())
    }

    /** The Start page behind the tiles: plain black, or light grey in the light version (no dots, Ludwig). */
    @JvmStatic
    fun pageColor(): Int = if (light) PAGE_LIGHT else PAGE_DARK

    /** Unused since Ludwig wanted no dots; kept for reference. */
    @JvmStatic
    fun page(density: Float): Drawable = DotGrid(
        if (light) PAGE_LIGHT else PAGE_DARK,
        if (light) 0xFFCFCFCF.toInt() else 0xFF262626.toInt(),
        14f * density,
        maxOf(1f, 1.1f * density),
    )

    /** Dark status and navigation bar icons on the light Start page, light ones everywhere else. */
    @JvmStatic
    fun bars(w: Window?, onStart: Boolean) {
        val win = w ?: return
        runCatching {
            val dark = enabled && light && onStart
            if (Build.VERSION.SDK_INT >= 30) {
                val c = win.insetsController ?: return@runCatching
                val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                c.setSystemBarsAppearance(if (dark) m else 0, m)
            } else {
                oldBars(win, dark)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun oldBars(win: Window, dark: Boolean) {
        val d = win.decorView
        val f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        d.systemUiVisibility = if (dark) d.systemUiVisibility or f else d.systemUiVisibility and f.inv()
    }

    /** A tile's name: tiny, uppercase, monospace and a little dimmed, like Nothing's widgets. */
    @JvmStatic
    fun label(tv: TextView?) {
        if (!enabled) return
        val v = tv ?: return
        runCatching {
            monoFont(v)?.let { v.typeface = it }
            v.isAllCaps = true
            v.letterSpacing = 0.04f
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            v.setTextColor(if (light) 0xFF8A8A8A.toInt() else 0xFF9A9A9A.toInt())
            // two-tone like Nothing OS: the first letter in the accent (kept up to date in walk)
            v.setTag(R.id.metro_label, true)
            twoTone(v)
        }
    }

    private const val LABEL_WHITE = 0xFFFFFFFF.toInt()

    private fun labelGrey(): Int = if (light) 0xFF8A8A8A.toInt() else 0xFF9A9A9A.toInt()

    /** Name or count on a coloured tile: plain white, the accent letter dropped (marked so it can go back). */
    private fun plainWhite(v: TextView, c: Int) {
        val t = v.text
        if (t is android.text.Spanned) v.text = t.toString()
        if (v.currentTextColor != c) v.setTextColor(c)
        v.setTag(R.id.metro_whitened, true)
    }

    /** The tile's colour was taken off again: back to the style's own name/count colour. */
    private fun unWhite(v: TextView, c: Int) {
        v.setTag(R.id.metro_whitened, null)
        v.setTextColor(c)
    }

    /** A tile name that isn't two-tone yet gets its first letter in the accent. */
    private fun twoTone(v: TextView) {
        val t = v.text ?: return
        if (t.isEmpty() || t is android.text.Spanned) return
        v.text = NothingAccent.firstLetter(t.toString())
    }

    /** Notification counts: red dot-matrix digits. */
    @JvmStatic
    fun badge(tv: TextView?) {
        if (!enabled) return
        val v = tv ?: return
        runCatching {
            dotsFont(v)?.let { v.typeface = it }
            v.setTag(R.id.metro_count, true)
            v.setTextColor(RED)
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, v.textSize * 1.25f)
        }
    }

    /** Numbers on tiles (battery, volume, steps): the dot-matrix font in the nothing styles. */
    @JvmStatic
    fun number(tv: TextView?) {
        if (!enabled) return
        val v = tv ?: return
        runCatching { dotsFont(v)?.let { v.typeface = it } }
    }

    /** App glyphs are white pictures; the light version paints them in dark ink. */
    @JvmStatic
    fun glyph(iv: ImageView?, tintable: Boolean) {
        val v = iv ?: return
        v.setTag(R.id.metro_glyph, tintable)
        if (enabled && light && tintable) v.colorFilter = PorterDuffColorFilter(INK_LIGHT, PorterDuff.Mode.SRC_IN)
    }

    /** Fixes every text and line icon inside [root] for this style (cheap: done views are skipped). */
    @JvmStatic
    fun apply(root: View?) {
        if (!enabled || root == null) return
        fonts(root)
        walk(root, root.resources.displayMetrics.density, false, NothingColors.INK_STYLE)
    }

    /** A cover, photo or video thumbnail fills (most of) this group: its text stays light. */
    private fun holdsPicture(g: ViewGroup): Boolean {
        for (i in 0 until g.childCount) {
            val c = g.getChildAt(i) ?: continue
            if (c is ImageView && c.getTag(R.id.metro_glyph) == null && c.drawable != null &&
                c.visibility == View.VISIBLE && g.width > 0 && c.width >= g.width / 2) return true
        }
        return false
    }

    private fun lightGrey(c: Int): Boolean {
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        return r >= 0xB0 && g >= 0xB0 && b >= 0xB0 && maxOf(r, g, b) - minOf(r, g, b) < 0x30
    }

    private fun toInk(c: Int): Int = Color.argb(Color.alpha(c), Color.red(INK_LIGHT), Color.green(INK_LIGHT), Color.blue(INK_LIGHT))

    private fun toWhite(c: Int): Int = Color.argb(Color.alpha(c), 255, 255, 255)

    private fun inkish(c: Int): Boolean = Color.red(c) < 0x40 && Color.green(c) < 0x40 && Color.blue(c) < 0x40

    /**
     * [ink] comes from the nearest tile with a picked colour (NothingColors): dark ink on light
     * colours, light text on dark ones; INK_STYLE keeps the style's own rule.
     */
    private fun walk(v: View, density: Float, overPic: Boolean, inkIn: Int) {
        val tagged = v.getTag(R.id.metro_tint) as? Int
        val ink = tagged ?: inkIn
        val dark = ink == NothingColors.INK_DARK || (ink == NothingColors.INK_STYLE && light)
        // a tile with a picked colour: everything on it white (Ludwig, Dec 19)
        val white = ink == NothingColors.INK_LIGHT
        // pictures (covers, photos, videos) keep their own look, so does text drawn over them
        if (v is TextView) {
            val isLabel = v.getTag(R.id.metro_label) == true
            val isCount = v.getTag(R.id.metro_count) == true
            if (isLabel) {
                if (white) plainWhite(v, LABEL_WHITE) else { if (v.getTag(R.id.metro_whitened) == true) unWhite(v, labelGrey()); twoTone(v) }
            } else if (isCount) {
                if (white) plainWhite(v, Color.WHITE) else if (v.getTag(R.id.metro_whitened) == true) unWhite(v, RED)
            }
            font(v, density)
            if (!isLabel && !isCount && !overPic && v.shadowRadius <= 0f) {
                val c = v.currentTextColor
                if (dark && lightGrey(c)) v.setTextColor(toInk(c))
                else if (white && inkish(c)) v.setTextColor(toWhite(c))
            }
        } else if (v is Icon && !overPic) {
            if (dark && lightGrey(v.color)) v.setColor(toInk(v.color))
            else if (white && inkish(v.color)) v.setColor(toWhite(v.color))
        } else if (v is ImageView && !overPic && v.getTag(R.id.metro_glyph) == true && (ink != NothingColors.INK_STYLE || light)) {
            // app glyphs on a tile with a picked colour: dark on light colours, white on dark ones
            if (dark) v.colorFilter = PorterDuffColorFilter(INK_LIGHT, PorterDuff.Mode.SRC_IN) else v.clearColorFilter()
        }
        if (v is ViewGroup) {
            val pic = overPic || (light && holdsPicture(v))
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                walk(c, density, pic, ink)
            }
        }
    }

    private val NUMERIC = Regex("^[0-9:.,\\s\\-–°%+apmAPM]+$")

    /**
     * Every text on Start in Nothing's type (Ludwig: "do it like nice modern"): big text and
     * times/scores in the dot font, everything else (songs, teams, messages, videos) in the mono
     * font, a touch smaller so it keeps its room. Texts styled on purpose (labels, counts) stay.
     * Long titles fitted by TextFit are fitted again for the new font, so nothing gets cut.
     */
    private fun font(v: TextView, density: Float) {
        if (v is android.widget.EditText) return
        val d = dots ?: return
        val m = mono ?: return
        val ours = v.getTag(R.id.metro_ntype) as? Boolean
        val tf = v.typeface
        if (ours == null && (tf === d || tf === m)) return // labels, counts, clock: already styled
        if (v.getTag(R.id.metro_label) == true) return
        val size = v.textSize
        val text = v.text?.toString().orEmpty().trim()
        val numeric = text.isNotEmpty() && text.length <= 12 && text.any { it.isDigit() } && NUMERIC.matches(text)
        val target = if (size >= 34f * density || (numeric && size >= 22f * density)) d else m
        if (tf === target) return
        v.typeface = target
        if (target === d) v.includeFontPadding = false
        if (ours == null) {
            v.setTag(R.id.metro_ntype, true)
            // Space Mono runs wider and taller than the phone font: a little smaller keeps the room
            if (target === m) TextFit.scaled(v, 0.88f) else TextFit.scaled(v, 1f)
        } else {
            TextFit.scaled(v, 1f)
        }
    }

    /** Keeps the style on text live tiles add or change later. */
    @JvmStatic
    fun watch(canvas: ViewGroup?) {
        if (canvas == null || canvas.getTag(R.id.metro_nothing) != null) return
        val l = ViewTreeObserver.OnGlobalLayoutListener {
            // the swapped text is laid out again before it is ever drawn (no flicker)
            CrashGuard.safe("nothing look") { DrawHold.around(canvas) { apply(canvas) } }
        }
        canvas.setTag(R.id.metro_nothing, l)
        canvas.viewTreeObserver.addOnGlobalLayoutListener(l)
        // live tiles often only change a text's colour or words without a new layout
        val tick = object : Runnable {
            override fun run() {
                if (!canvas.isAttachedToWindow) return
                if (enabled) CrashGuard.safe("nothing look") { apply(canvas) }
                canvas.postDelayed(this, 1500L)
            }
        }
        canvas.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                canvas.removeCallbacks(tick)
                canvas.postDelayed(tick, 1500L)
            }

            override fun onViewDetachedFromWindow(v: View) {
                canvas.removeCallbacks(tick)
            }
        })
        if (canvas.isAttachedToWindow) canvas.postDelayed(tick, 1500L)
    }

    /** Solid colour with small round dots every [step] pixels, aligned to the page. */
    private class DotGrid(private val bg: Int, dot: Int, private val step: Float, private val r: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dot }

        override fun draw(c: Canvas) {
            val b = bounds
            c.drawColor(bg)
            var y = b.top + step / 2f
            while (y < b.bottom) {
                var x = b.left + step / 2f
                while (x < b.right) {
                    c.drawCircle(x, y, r, p)
                    x += step
                }
                y += step
            }
        }

        override fun setAlpha(alpha: Int) {
            p.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            p.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
