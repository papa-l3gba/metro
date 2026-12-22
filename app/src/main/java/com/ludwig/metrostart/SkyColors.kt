package com.ludwig.metrostart

/**
 * The clock tile's background follows the sky (Ludwig, Dec 21): deep blue at night, warm around
 * sunrise and sunset, blue on a clear day, grey under clouds. Dark enough everywhere for white
 * text. Plain colour maths on ARGB ints, so it can be tested without Android.
 */
object SkyColors {

    private const val MIN = 60_000L

    /** From full night to the warmest sky, and from there to full day (minutes around the event). */
    private const val DUSK = 50f
    private const val GOLD = 75f

    private val NIGHT = intArrayOf(0xFF081233.toInt(), 0xFF10214F.toInt(), 0xFF1C3570.toInt())
    private val WARM = intArrayOf(0xFF33306B.toInt(), 0xFF87426B.toInt(), 0xFFC4602F.toInt())
    private val DAY = intArrayOf(0xFF1C69B8.toInt(), 0xFF2B7BC8.toInt(), 0xFF3F8DD4.toInt())
    private val NIGHT_GREY = intArrayOf(0xFF161B26.toInt(), 0xFF1F2633.toInt(), 0xFF2B3443.toInt())
    private val DAY_GREY = intArrayOf(0xFF4C5865.toInt(), 0xFF5A6673.toInt(), 0xFF6B7783.toInt())
    private val STORM_GREY = intArrayOf(0xFF2F3843.toInt(), 0xFF3B4551.toInt(), 0xFF4A5561.toInt())

    /**
     * Whether the tile style leaves room for a sky: not on frosted glass or on tiles that show
     * the background picture. (MainActivity.wallInTile alone doesn't tell: it is true for the
     * clock in every style, which kept the sky away.)
     */
    fun shows(glass: Boolean, windowTiles: Boolean, wall: String?): Boolean =
        !glass && !(windowTiles && wall != "system")

    /**
     * Top, middle and bottom colour of the sky at [now]. [sun] is today's sunrise and sunset, or
     * null when the sun doesn't rise or set (then [isDay] decides). [code] is the WMO weather code.
     */
    fun at(now: Long, sun: Pair<Long, Long>?, isDay: Boolean, code: Int): IntArray {
        // minutes into the day side of the nearest sunrise or sunset; below zero = night side
        val x = if (sun == null) (if (isDay) GOLD else -DUSK)
        else minOf(now - sun.first, sun.second - now) / MIN.toFloat()
        val clear = through(x, NIGHT, WARM, DAY)
        val clouds = clouds(code)
        if (clouds <= 0f) return clear
        val dayGrey = if (code >= 95 || code in 61..67 || code in 80..82) STORM_GREY else DAY_GREY
        val light = ((x + DUSK) / (DUSK + GOLD)).coerceIn(0f, 1f)
        return mix(clear, mix(NIGHT_GREY, dayGrey, light), clouds)
    }

    /** How much of the sky the clouds take, 0 (clear) to 1. */
    private fun clouds(code: Int): Float = when (code) {
        0 -> 0f
        1 -> 0.15f
        2 -> 0.4f
        else -> 0.9f // a grey sky, with only a hint of the light behind it
    }

    private fun through(x: Float, night: IntArray, warm: IntArray, day: IntArray): IntArray = when {
        x <= -DUSK -> night.copyOf()
        x < 0f -> mix(night, warm, (x + DUSK) / DUSK)
        x < GOLD -> mix(warm, day, x / GOLD)
        else -> day.copyOf()
    }

    private fun mix(a: IntArray, b: IntArray, t: Float): IntArray = IntArray(a.size) { i -> mix(a[i], b[i], t) }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val p = (a ushr shift) and 0xFF
            val q = (b ushr shift) and 0xFF
            return (p + (q - p) * t).toInt().coerceIn(0, 255) shl shift
        }
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }
}
