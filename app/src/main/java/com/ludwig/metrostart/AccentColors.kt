package com.ludwig.metrostart

/**
 * More accent colours (Ludwig, Dec 11): the 48 Windows 10 Mobile accent colours, added after the
 * Windows Phone ones in the colour picker. The old lists stay exactly as they were (the Windows
 * Phone list also picks automatic tile colours, so it must never change).
 */
object AccentColors {

    private val WIN10 = intArrayOf(
        0xFFFFB900.toInt(), 0xFFFF8C00.toInt(), 0xFFF7630C.toInt(), 0xFFCA5010.toInt(),
        0xFFDA3B01.toInt(), 0xFFEF6950.toInt(), 0xFFD13438.toInt(), 0xFFFF4343.toInt(),
        0xFFE74856.toInt(), 0xFFE81123.toInt(), 0xFFEA005E.toInt(), 0xFFC30052.toInt(),
        0xFFE3008C.toInt(), 0xFFBF0077.toInt(), 0xFFC239B3.toInt(), 0xFF9A0089.toInt(),
        0xFF0078D7.toInt(), 0xFF0063B1.toInt(), 0xFF8E8CD8.toInt(), 0xFF6B69D6.toInt(),
        0xFF8764B8.toInt(), 0xFF744DA9.toInt(), 0xFFB146C2.toInt(), 0xFF881798.toInt(),
        0xFF0099BC.toInt(), 0xFF2D7D9A.toInt(), 0xFF00B7C3.toInt(), 0xFF038387.toInt(),
        0xFF00B294.toInt(), 0xFF018574.toInt(), 0xFF00CC6A.toInt(), 0xFF10893E.toInt(),
        0xFF7A7574.toInt(), 0xFF5D5A58.toInt(), 0xFF68768A.toInt(), 0xFF515C6B.toInt(),
        0xFF567C73.toInt(), 0xFF486860.toInt(), 0xFF498205.toInt(), 0xFF107C10.toInt(),
        0xFF767676.toInt(), 0xFF4C4A48.toInt(), 0xFF69797E.toInt(), 0xFF4A5459.toInt(),
        0xFF647C64.toInt(), 0xFF525E54.toInt(), 0xFF847545.toInt(), 0xFF7E735F.toInt(),
    )

    /** The extra colours that aren't already in [shown], in order. */
    @JvmStatic
    fun extra(shown: List<Int?>): List<Int> {
        val have = shown.filterNotNull().toHashSet()
        return WIN10.filter { it !in have }
    }

    /**
     * Ready-made colours in colour-family order (Ludwig, Dec 11: "blue with blue, red with red"):
     * "auto" (null) stays first, exact duplicates are dropped, bright colours flow by hue (reds,
     * oranges, yellows, greens, teals, blues, purples, pinks), lightest first inside a family,
     * then browns, then greys / black / white from light to dark. Only the order changes.
     */
    @JvmStatic
    fun byFamily(colors: List<Int?>): List<Int?> {
        val hasAuto = colors.any { it == null }
        val unique = LinkedHashSet<Int>()
        colors.forEach { c -> if (c != null) unique.add(c) }
        val sorted = unique.sortedWith(compareBy<Int>({ group(it) }, { bucket(it) }, { -value(it) }))
        return if (hasAuto) listOf<Int?>(null) + sorted else sorted
    }

    private fun hsv(c: Int): FloatArray {
        val out = FloatArray(3)
        android.graphics.Color.colorToHSV(c, out)
        return out
    }

    private fun value(c: Int): Float = hsv(c)[2]

    /** 0 = bright colour, 1 = brown, 2 = grey / black / white. */
    private fun group(c: Int): Int {
        val (h, s, v) = hsv(c).let { Triple(it[0], it[1], it[2]) }
        return when {
            s < 0.22f || v < 0.25f || (s < 0.33f && v < 0.6f) -> 2
            h >= 10f && h < 50f && v < 0.6f -> 1
            else -> 0
        }
    }

    /** 30 degree hue families, shifted so deep reds near 350 sit with the other reds. */
    private fun bucket(c: Int): Int = (((hsv(c)[0] + 15f) % 360f) / 30f).toInt()
}
