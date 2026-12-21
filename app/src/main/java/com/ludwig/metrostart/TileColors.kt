package com.ludwig.metrostart

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import androidx.palette.graphics.Palette

/**
 * Windows Phone tile colours:
 *  - every app that came with the phone (Phone, Calculator, Calendar, Settings, preinstalled
 *    Google and Samsung apps...) uses your accent, even if it has a brand colour
 *  - apps you installed use their brand colour: a built-in list of well known brands first,
 *    then the colour of the app's real logo (never the icon pack glyph) with Android's Palette
 * You can still recolour any tile by hand; that always wins.
 */
object TileColors {

    private fun c(v: Long): Int = v.toInt()

    /** Signature brand colours. Picked so white glyphs and text stay readable on them. */
    val BRANDS: Map<String, Int> = mapOf(
        "com.spotify.music" to c(0xFF1DB954),
        "com.google.android.youtube" to c(0xFFFF0000),
        "com.google.android.apps.youtube.music" to c(0xFFE62117),
        "com.google.android.apps.youtube.kids" to c(0xFFFF0000),
        "com.reddit.frontpage" to c(0xFFFF4500),
        "deezer.android.app" to c(0xFFA238FF),
        "com.google.android.gm" to c(0xFFD93025),
        "com.anthropic.claude" to c(0xFFD97757),
        "com.whatsapp" to c(0xFF25D366),
        "com.whatsapp.w4b" to c(0xFF25D366),
        "org.telegram.messenger" to c(0xFF26A5E4),
        "org.telegram.messenger.web" to c(0xFF26A5E4),
        "org.thunderdog.challegram" to c(0xFF26A5E4),
        "io.homeassistant.companion.android" to c(0xFF18BCF2),
        "io.homeassistant.companion.android.minimal" to c(0xFF18BCF2),
        "com.twitter.android" to c(0xFF1DA1F2),
        "com.discord" to c(0xFF5865F2),
        "com.instagram.android" to c(0xFFE1306C),
        "com.facebook.katana" to c(0xFF1877F2),
        "com.facebook.orca" to c(0xFF0084FF),
        "com.netflix.mediaclient" to c(0xFFE50914),
        "com.microsoft.teams" to c(0xFF6264A7),
        "com.microsoft.office.outlook" to c(0xFF0078D4),
        "com.microsoft.office.word" to c(0xFF2B579A),
        "com.microsoft.office.excel" to c(0xFF217346),
        "com.microsoft.office.powerpoint" to c(0xFFD24726),
        "com.microsoft.office.onenote" to c(0xFF7719AA),
        "com.microsoft.skydrive" to c(0xFF0078D4),
        "com.microsoft.todos" to c(0xFF2564CF),
        "com.microsoft.emmx" to c(0xFF0078D7),
        "com.linkedin.android" to c(0xFF0A66C2),
        "com.pinterest" to c(0xFFE60023),
        "tv.twitch.android.app" to c(0xFF9146FF),
        "org.mozilla.firefox" to c(0xFFFF7139),
        "com.duckduckgo.mobile.android" to c(0xFFDE5833),
        "com.shazam.android" to c(0xFF0088FF),
        "com.soundcloud.android" to c(0xFFFF5500),
        "com.apple.android.music" to c(0xFFFA243C),
        "com.amazon.mp3" to c(0xFF25D1DA),
        "com.amazon.mShop.android.shopping" to c(0xFFFF9900),
        "org.thoughtcrime.securesms" to c(0xFF3A76F0),
        "com.viber.voip" to c(0xFF7360F2),
        "com.skype.raider" to c(0xFF00AFF0),
        "com.duolingo" to c(0xFF58CC02),
        "com.waze" to c(0xFF33CCFF),
        "com.openai.chatgpt" to c(0xFF10A37F),
        "com.paypal.android.p2pmobile" to c(0xFF003087),
        "com.ubercab" to c(0xFF276EF1),
        "com.airbnb.android" to c(0xFFFF5A5F),
        "com.tinder" to c(0xFFFE3C72),
        "com.snapchat.android" to c(0xFFE6C800),
        "com.zhiliaoapp.musically" to c(0xFFEE1D52),
        "com.ss.android.ugc.trill" to c(0xFFEE1D52),
        "com.qobuz.music" to c(0xFF1E1E1E),
        "com.aspiro.tidal" to c(0xFF1E1E1E),
        "com.maxmpz.audioplayer" to c(0xFF8B1E2B),
        "com.google.android.apps.bard" to c(0xFF1A73E8),
        "com.google.android.apps.docs" to c(0xFF1FA463),
        "com.google.android.keep" to c(0xFFF6B400),
        "com.plexapp.android" to c(0xFFE5A00D),
        "com.valvesoftware.android.steam.community" to c(0xFF1B2838),
        "com.dropbox.android" to c(0xFF0061FF),
        "com.slack" to c(0xFF4A154B),
        "us.zoom.videomeetings" to c(0xFF2D8CFF),
        "com.Slack" to c(0xFF4A154B)
    )

    private const val CACHE = "tilecolors"

    /** The built-in brand colour for [pkg], or null. */
    fun brand(pkg: String): Int? = BRANDS[pkg]

    /** True for apps that came with the phone (system or updated system apps). */
    fun isSystemApp(ctx: Context, pkg: String): Boolean = try {
        val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
        (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    } catch (e: Exception) {
        false
    }

    /**
     * The colour a tile gets by default: null means "use the accent" (the phone's own apps),
     * otherwise the app's brand colour (list, then logo). Results are cached per app version.
     */
    private const val OLD_GREY = 0xFF3A3A3A.toInt()

    /** Cached "this logo has no colour" marker (white, black or grey logos keep the accent). */
    private const val NONE = 0

    /**
     * [icon] may be an icon pack glyph (white line icons like Linebit): the colour is always
     * taken from the app's REAL logo, so a pack never turns every tile into the accent.
     */
    fun colorFor(ctx: Context, pkg: String, icon: Drawable?): Int? = try {
        colorForUnsafe(ctx, pkg, icon)
    } catch (e: Throwable) {
        null // never crash a tile over its colour: it just keeps the accent
    }

    private fun colorForUnsafe(ctx: Context, pkg: String, icon: Drawable?): Int? {
        // anything that came with the phone (Samsung, Google, carrier apps) keeps the theme colour
        if (isSystemApp(ctx, pkg)) return null
        brand(pkg)?.let { return it }
        if (YtSubs.isYouTube(pkg, null)) return YT_RED // Morphe, ReVanced...
        val stamp = try {
            ctx.packageManager.getPackageInfo(pkg, 0).lastUpdateTime
        } catch (e: Exception) {
            0L
        }
        val cache = ctx.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        // v3: sampled from the real logo (v2 could sample an icon pack's white glyph and miss)
        val key = "v3:$pkg@$stamp"
        if (cache.contains(key)) {
            val c = try { cache.getInt(key, NONE) } catch (e: Exception) { NONE }
            return c.takeIf { it != NONE && it != OLD_GREY }
        }
        val found = fromIcon(realIcon(ctx, pkg) ?: icon)
        cache.edit().putInt(key, found ?: NONE).apply()
        return found
    }

    private const val YT_RED = 0xFFFF0000.toInt()

    /** The app's own launcher logo, ignoring any icon pack. */
    private fun realIcon(ctx: Context, pkg: String): Drawable? = try {
        val la = ctx.getSystemService(LauncherApps::class.java)
        la?.getActivityList(pkg, Process.myUserHandle())?.firstOrNull()?.getIcon(0)
            ?: ctx.packageManager.getApplicationIcon(pkg)
    } catch (e: Exception) {
        try { ctx.packageManager.getApplicationIcon(pkg) } catch (e2: Exception) { null }
    }

    /**
     * Picks the true colour of an app's logo:
     * 1) Adaptive icons: a coloured background (flat colour, gradient or shape) wins, since the
     *    logo drawn on it is usually white (Plex, Telegram, Shazam...).
     * 2) If the background is white/black/grey, sample the *foreground* logo
     *    (blue logo on a white icon gives a blue tile).
     * 3) Otherwise the full rendered icon, choosing the dominant usable swatch.
     */
    fun fromIcon(icon: Drawable?): Int? {
        if (icon == null) return null
        return try {
            pickLogo(icon)?.let { readable(it) }
        } catch (e: Throwable) {
            null
        }
    }

    private fun pickLogo(icon: Drawable): Int? {
        if (icon is AdaptiveIconDrawable) {
            val bg = icon.background
            if (bg is ColorDrawable) {
                val col = bg.color or 0xFF000000.toInt()
                if (usable(col)) return col
            } else if (bg != null) {
                dominantOf(bg)?.let { return it }
            }
            icon.foreground?.let { fg -> pickFromDrawable(fg)?.let { return it } }
        }
        return pickFromDrawable(icon)
    }

    /** The colour covering most of [d], when that colour is a real colour (not white/black/grey). */
    private fun dominantOf(d: Drawable): Int? {
        val bmp = render(d) ?: return null
        val p = try {
            Palette.from(bmp).maximumColorCount(16).generate()
        } catch (e: Exception) {
            null
        }
        bmp.recycle()
        val dom = p?.dominantSwatch?.rgb ?: return null
        return dom.takeIf { usable(it) }
    }

    private fun render(d: Drawable): Bitmap? = try {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val oldBounds = android.graphics.Rect(d.bounds)
        d.setBounds(0, 0, 96, 96)
        d.draw(Canvas(b))
        d.bounds = oldBounds
        b
    } catch (e: Exception) {
        null
    }

    private fun pickFromDrawable(d: Drawable): Int? {
        val bmp = render(d) ?: return null
        val p = try {
            Palette.from(bmp).maximumColorCount(24).generate()
        } catch (e: Exception) {
            null
        }
        bmp.recycle()
        if (p == null) return null

        val hsv = FloatArray(3)
        var bestRgb: Int? = null
        var bestScore = 0.0
        for (s in p.swatches) {
            val rgb = s.rgb
            if (!usable(rgb)) continue
            Color.colorToHSV(rgb, hsv)
            // Dominant area * gentle saturation boost so a blue logo beats a tiny white/grey rim
            val score = s.population.toDouble() * (0.35 + hsv[1])
            if (score > bestScore) {
                bestScore = score
                bestRgb = rgb
            }
        }
        if (bestRgb != null) return bestRgb

        // Fallback to Palette's curated swatches if nothing scored above
        val swatches = listOfNotNull(
            p.vibrantSwatch, p.darkVibrantSwatch, p.lightVibrantSwatch,
            p.dominantSwatch, p.mutedSwatch, p.darkMutedSwatch
        )
        for (s in swatches) {
            if (usable(s.rgb)) return s.rgb
        }
        // a pure black, white or grey icon: no colour of its own, so it takes your accent
        return null
    }

    /** Has enough colour to be a tile (keeps navy, teal, dark red, soft blue; rejects white/black/grey). */
    private fun usable(col: Int): Boolean {
        val hsv = FloatArray(3)
        Color.colorToHSV(col, hsv)
        return hsv[1] > 0.16f && hsv[2] > 0.16f
    }

    /** Keeps white glyphs readable: very light colours are darkened using relative luminance. */
    private fun readable(col: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(col, hsv)
        hsv[2] = hsv[2].coerceAtMost(0.88f)
        var out = Color.HSVToColor(hsv)
        // Ensure white text has comfortable contrast (target ~3.2:1+ for large flat tiles)
        var tries = 0
        while (tries < 6 && luminance(out) > 0.28) {
            hsv[2] = (hsv[2] * 0.88f).coerceAtLeast(0.25f)
            out = Color.HSVToColor(hsv)
            tries++
        }
        return out
    }

    private fun luminance(col: Int): Double =
        0.2126 * lin(Color.red(col)) + 0.7152 * lin(Color.green(col)) + 0.0722 * lin(Color.blue(col))

    private fun lin(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
    }
}
