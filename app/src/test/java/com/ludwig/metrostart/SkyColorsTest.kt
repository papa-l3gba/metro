package com.ludwig.metrostart

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class SkyColorsTest {

    private val h = 3_600_000L
    private val sun = Pair(7 * h, 16 * h)

    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun blue(c: Int) = c and 0xFF

    @Test
    fun `night and day are blue, sunrise and sunset are warm, clouds are grey`() {
        val night = SkyColors.at(2 * h, sun, false, 0)
        val noon = SkyColors.at(12 * h, sun, true, 0)
        val sunset = SkyColors.at(16 * h, sun, true, 0)
        val cloudy = SkyColors.at(12 * h, sun, true, 3)
        assertTrue(blue(night[2]) > red(night[2]))
        assertTrue(blue(noon[2]) > blue(night[2]))
        assertTrue(red(sunset[2]) > blue(sunset[2]) * 2)
        assertArrayEquals(sunset, SkyColors.at(7 * h, sun, true, 0))
        assertTrue(blue(cloudy[2]) - red(cloudy[2]) < 40)
        assertFalse(night.contentEquals(noon))
    }

    @Test
    fun `the sky shows on normal tiles and stays off glass and picture tiles`() {
        assertTrue(SkyColors.shows(false, false, "black"))
        assertTrue(SkyColors.shows(false, false, null))
        assertTrue(SkyColors.shows(false, true, "system"))
        assertFalse(SkyColors.shows(true, false, "black"))
        assertFalse(SkyColors.shows(false, true, "black"))
    }

    @Test
    fun `without sunrise or sunset the day flag decides`() {
        assertArrayEquals(SkyColors.at(12 * h, sun, true, 0), SkyColors.at(0, null, true, 0))
        assertArrayEquals(SkyColors.at(2 * h, sun, false, 0), SkyColors.at(0, null, false, 0))
    }

    @Test
    fun `white text stays readable on every sky`() {
        fun lin(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        for (code in listOf(0, 1, 2, 3, 45, 61, 71, 95)) for (m in 0L until 24 * 60 step 5) {
            for (c in SkyColors.at(m * 60_000L, sun, m in 420..960, code)) {
                val l = 0.2126 * lin(red(c)) + 0.7152 * lin((c shr 8) and 0xFF) + 0.0722 * lin(blue(c))
                val contrast = 1.05 / (l + 0.05)
                assertTrue("code $code at minute $m: $contrast", contrast >= 3.4)
            }
        }
    }
}
