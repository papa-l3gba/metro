package com.ludwig.metrostart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class GlyphMakerTest {

    private val n = 192

    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b

    private fun cross(x: Int, y: Int): Boolean {
        val dx = abs(x - 96)
        val dy = abs(y - 96)
        return (dx < 10 && dy < 40) || (dy < 10 && dx < 40)
    }

    private fun image(at: (Int, Int) -> Int) = IntArray(n * n) { at(it % n, it / n) }

    private fun solid(px: IntArray, x: Int, y: Int) = (px[y * n + x] ushr 24) > 128

    @Test
    fun `a redrawn phone icon leaves no contour and no shadow`() {
        val px = image { x, y ->
            val r = hypot(x - 96.0, y - 96.0)
            when {
                r > 92 -> 0
                cross(x, y) -> rgb(40, 90, 230)
                r > 88 -> rgb(150, 150, 160) // the rim
                else -> { // white plate, darker near the logo
                    val shade = (255 - maxOf(0.0, 60 - abs(r - 40)) * 0.8).toInt()
                    rgb(shade, shade, shade)
                }
            }
        }
        val out = GlyphMaker.make(px, null, n)
        assertNotNull(out)
        for (i in 0 until n * n) {
            val x = i % n
            val y = i / n
            val near = (-2..2).any { a -> (-2..2).any { b -> cross(x + a, y + b) } }
            if (!near) assertEquals("leftover at $x,$y", 0, (out ?: return)[i] ushr 24)
        }
        assertTrue(solid(out ?: return, 96, 96))
    }

    @Test
    fun `a logo on a gradient background is kept whole`() {
        val back = image { x, y -> rgb(x, 60, 255 - y) }
        val front = image { x, y -> if (cross(x, y)) -1 else 0 }
        val out = GlyphMaker.make(front, back, n)
        assertNotNull(out)
        assertTrue(solid(out ?: return, 60, 96) && solid(out, 96, 130) && !solid(out, 20, 20))
    }

    @Test
    fun `a card shows the logo on it, and an empty card shows nothing`() {
        val back = image { _, _ -> rgb(20, 20, 20) }
        fun card(x: Int, y: Int) = x in 40..152 && y in 40..152
        val withLogo = image { x, y -> if (cross(x, y)) rgb(200, 0, 0) else if (card(x, y)) -1 else 0 }
        val out = GlyphMaker.make(withLogo, back, n)
        assertNotNull(out)
        assertTrue(solid(out ?: return, 96, 96) && !solid(out, 60, 60))
        assertNull(GlyphMaker.make(image { x, y -> if (card(x, y)) -1 else 0 }, back, n))
        assertNull(GlyphMaker.make(image { _, _ -> rgb(9, 99, 199) }, null, n))
    }

    @Test
    fun `odd input never throws`() {
        assertNull(GlyphMaker.make(IntArray(0), null, 0))
        assertNull(GlyphMaker.make(IntArray(n * n), null, n))
        assertNull(GlyphMaker.make(IntArray(n * n), IntArray(4), n))
        assertNull(GlyphMaker.shape(IntArray(n * n) { -1 }, n))
    }
}
