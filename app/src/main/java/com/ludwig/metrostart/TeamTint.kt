package com.ludwig.metrostart

import android.graphics.drawable.GradientDrawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * The soft tint of both teams' colours behind a match, the same on the Start tile and the sports
 * page: home comes in from the left, away from the right, and they fade into a dark middle.
 *
 *     val c = TeamTint.pair(TeamTint.hex(home.color), TeamTint.hex(away.color), TeamTint.hex(away.alt))
 *     view.background = c?.let { TeamTint.drawable(it, radiusPx, 0.6f) }
 *
 * [hex] and [pair] are plain maths on ARGB ints (tested in SportFactsTest).
 */
object TeamTint {

    /** The dark middle where both colours end. */
    const val MIDDLE = 0xFF161616.toInt()

    /**
     * [colors] is home and away from [pair]. [radius] is the corner in pixels. [strength] 0..1 is
     * how much of the team colours shows over [middle]. [alpha] lets glass show through.
     */
    fun drawable(
        colors: Pair<Int, Int>,
        radius: Float = 0f,
        strength: Float = 1f,
        middle: Int = MIDDLE,
        alpha: Int = 0xFF,
    ): GradientDrawable {
        val k = strength.coerceIn(0f, 1f)
        fun a(c: Int) = (alpha.coerceIn(0, 255) shl 24) or (c and 0xFFFFFF)
        return GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(a(mix(middle, colors.first, k)), a(middle), a(mix(middle, colors.second, k))),
        ).apply { if (radius > 0f) cornerRadius = radius }
    }

    private fun mix(from: Int, to: Int, t: Float): Int {
        fun f(shift: Int) = (ch(from, shift) + (ch(to, shift) - ch(from, shift)) * t).toInt().coerceIn(0, 255) shl shift
        return (0xFF shl 24) or f(16) or f(8) or f(0)
    }

    /** "da020e" as an opaque colour, or null. */
    fun hex(s: String?): Int? {
        val h = s?.trim()?.removePrefix("#") ?: return null
        if (h.length != 6) return null
        return h.toLongOrNull(16)?.let { (it or 0xFF000000L).toInt() }
    }

    /**
     * The colours behind home and away, dark enough for white text. Two teams in about the same
     * colour (Arsenal and Man United) would melt together: then the away side takes its second one.
     */
    fun pair(home: Int?, away: Int?, awayAlt: Int?): Pair<Int, Int>? {
        if (home == null && away == null) return null
        val h = soft(home ?: NEUTRAL)
        var a = soft(away ?: NEUTRAL)
        if (home != null && close(h, a) && awayAlt != null) a = soft(awayAlt)
        return h to a
    }

    private const val NEUTRAL = 0xFF2A2A2A.toInt()
    /** White text on this luminance still has a contrast of about 5.5 to 1. */
    private const val MAX_LUM = 0.14

    private fun ch(c: Int, shift: Int) = (c ushr shift) and 0xFF

    fun luminance(c: Int): Double {
        fun lin(v: Int): Double {
            val x = v / 255.0
            return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(ch(c, 16)) + 0.7152 * lin(ch(c, 8)) + 0.0722 * lin(ch(c, 0))
    }

    private fun scale(c: Int, k: Double): Int {
        fun f(shift: Int) = (ch(c, shift) * k).toInt().coerceIn(0, 255) shl shift
        return (0xFF shl 24) or f(16) or f(8) or f(0)
    }

    private fun soft(c: Int): Int {
        var k = 0.85
        while (k > 0.1 && luminance(scale(c, k)) > MAX_LUM) k -= 0.05
        val s = scale(c, k)
        // a black kit still shows as a dark grey, not as a hole in the tile
        return if (max(ch(s, 16), max(ch(s, 8), ch(s, 0))) < 0x22) NEUTRAL else s
    }

    private fun close(a: Int, b: Int): Boolean =
        abs(ch(a, 16) - ch(b, 16)) + abs(ch(a, 8) - ch(b, 8)) + abs(ch(a, 0) - ch(b, 0)) < 90
}
