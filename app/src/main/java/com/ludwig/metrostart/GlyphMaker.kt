package com.ludwig.metrostart

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds the logo in an app icon and returns it as a clean white shape: no plate, no rim, no soft
 * shadow. Works on plain pixel arrays (ARGB, n x n), so it can be tested without a phone.
 *
 * The icon's plate is found by spreading inwards from its edge over smoothly changing colours, so
 * gradients, glows and soft shadows count as plate and the logo's hard edges stop it. When what is
 * left is only a card or a disc, the logo is looked for again inside that.
 */
object GlyphMaker {

    /** Colours closer than this to the plate belong to the plate (largest channel difference). */
    private const val NEAR = 40
    /** The most a plate may change from one pixel to the next. */
    private const val STEP = 6
    /** A shape filling more of its box than this is a plain card or disc, not a logo. */
    private const val BLOB = 0.74f

    /**
     * The glyph, or null when the icon has no readable logo.
     * [art] is the icon or, for an adaptive icon, its foreground; [back] its opaque background.
     */
    fun make(art: IntArray, back: IntArray?, n: Int): IntArray? {
        if (n < 16 || art.size != n * n || (back != null && back.size != n * n)) return null
        val covered = BooleanArray(art.size) { (art[it] ushr 24) >= 128 }
        val share = covered.count { it } / art.size.toFloat()
        if (back != null && share < 0.8f) {
            // the foreground is the logo, minus the parts that show the background's own colour
            val px = IntArray(art.size) { over(art[it], back[it]) }
            val ink = BooleanArray(art.size) { covered[it] && apart(px[it], back[it]) >= NEAR }
            settle(px, ink, n, 0)?.let { return paint(it, n) }
            return settle(px, covered, n, 0)?.let { paint(it, n) }
        }
        val px = if (back == null) art else IntArray(art.size) { over(art[it], back[it]) }
        val area = if (back == null) covered else BooleanArray(art.size) { true }
        return settle(px, area, n, 0)?.let { paint(it, n) }
    }

    /** A ready-made single colour layer (themed icon): its shape, or null when it is only a blob. */
    fun shape(layer: IntArray, n: Int): IntArray? {
        if (n < 16 || layer.size != n * n) return null
        val ink = clean(BooleanArray(layer.size) { (layer[it] ushr 24) >= 128 }, n)
        return if (isLogo(ink, n)) paint(ink, n) else null
    }

    private fun settle(px: IntArray, area: BooleanArray, n: Int, depth: Int): BooleanArray? {
        val ink = clean(area, n)
        if (isLogo(ink, n)) return ink
        if (depth >= 3 || !isBlob(ink, n)) return null
        settle(px, withoutPlate(px, filled(ink, n), n), n, depth + 1)?.let { return it }
        // nothing inside it: a solid logo (camera, heart, envelope) is fine, a plain card or dot is not
        return ink.takeIf { big(it, n) && !isPlain(it, n) && it.count { on -> on } < n * n * 0.55f }
    }

    /** [ink] with everything it encloses. */
    private fun filled(ink: BooleanArray, n: Int): BooleanArray {
        val out = ink.copyOf()
        pieces(ink, n, false) { cells, count ->
            var open = false
            for (k in 0 until count) {
                val x = cells[k] % n
                val y = cells[k] / n
                if (x == 0 || y == 0 || x == n - 1 || y == n - 1) open = true
            }
            if (!open) for (k in 0 until count) out[cells[k]] = true
        }
        return out
    }

    /** A rectangle or an ellipse. */
    private fun isPlain(ink: BooleanArray, n: Int): Boolean {
        val b = box(ink, n) ?: return true
        val w = (b[2] - b[0]).toFloat()
        val h = (b[3] - b[1]).toFloat()
        if (ink.count { it } > w * h * 0.9f) return true
        var off = 0
        for (y in b[1] until b[3]) for (x in b[0] until b[2]) {
            val dx = (x + 0.5f - b[0]) / w * 2 - 1
            val dy = (y + 0.5f - b[1]) / h * 2 - 1
            if (ink[y * n + x] != (dx * dx + dy * dy <= 1f)) off++
        }
        return off < w * h * 0.05f
    }

    /** What stands out from the plate inside [area]. The outer edge (rims, highlights) is left out. */
    private fun withoutPlate(px: IntArray, area: BooleanArray, n: Int): BooleanArray {
        val out = BooleanArray(px.size)
        val depth = insideDistance(area, n)
        val b = box(area, n) ?: return out
        val rim = max(2, (min(b[2] - b[0], b[3] - b[1]) * 0.05f).roundToInt())
        // the plate's colour: the most common one just inside the rim
        val count = IntArray(4096)
        for (i in px.indices) if (depth[i] == rim + 1) count[bin(px[i])]++
        val top = count.indices.maxByOrNull { count[it] } ?: return out
        if (count[top] == 0) return out
        val plate = BooleanArray(px.size)
        val queue = IntArray(px.size)
        var tail = 0
        for (i in px.indices) {
            if (depth[i] == rim + 1 && bin(px[i]) == top) {
                plate[i] = true
                queue[tail++] = i
            }
        }
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % n
            val y = i / n
            for (k in 0 until 4) {
                val xx = x + DX[k]
                val yy = y + DY[k]
                if (xx < 0 || yy < 0 || xx >= n || yy >= n) continue
                val j = yy * n + xx
                if (plate[j] || depth[j] <= rim || apart(px[i], px[j]) > STEP) continue
                plate[j] = true
                queue[tail++] = j
            }
        }
        val local = localPlate(px, plate, n)
        for (i in px.indices) {
            if (depth[i] <= rim || plate[i]) continue
            out[i] = apart(px[i], local[(i / n) * GRID / n * GRID + (i % n) * GRID / n]) >= NEAR
        }
        return out
    }

    /** The plate's average colour in each part of the icon, so holes in letters match a gradient. */
    private fun localPlate(px: IntArray, plate: BooleanArray, n: Int): IntArray {
        val r = LongArray(GRID * GRID)
        val g = LongArray(GRID * GRID)
        val b = LongArray(GRID * GRID)
        val c = LongArray(GRID * GRID)
        for (i in px.indices) {
            if (!plate[i]) continue
            val k = (i / n) * GRID / n * GRID + (i % n) * GRID / n
            r[k] += ((px[i] shr 16) and 255).toLong()
            g[k] += ((px[i] shr 8) and 255).toLong()
            b[k] += (px[i] and 255).toLong()
            c[k]++
        }
        return IntArray(GRID * GRID) { k ->
            // widen the search until there is some plate to average
            var out = 0
            for (reach in 0 until GRID) {
                var sr = 0L
                var sg = 0L
                var sb = 0L
                var sc = 0L
                for (y in max(0, k / GRID - reach)..min(GRID - 1, k / GRID + reach)) {
                    for (x in max(0, k % GRID - reach)..min(GRID - 1, k % GRID + reach)) {
                        val j = y * GRID + x
                        sr += r[j]
                        sg += g[j]
                        sb += b[j]
                        sc += c[j]
                    }
                }
                if (sc > 0) {
                    out = ((sr / sc).toInt() shl 16) or ((sg / sc).toInt() shl 8) or (sb / sc).toInt()
                    break
                }
            }
            out
        }
    }

    /** Drops specks and hairlines, and closes pinholes. */
    private fun clean(ink: BooleanArray, n: Int): BooleanArray {
        val out = ink.copyOf()
        val total = ink.count { it }
        val speck = max(n * n / 1500, total / 60)
        pieces(out, n, true) { cells, count ->
            if (count < speck) for (k in 0 until count) out[cells[k]] = false
        }
        pieces(out, n, false) { cells, count ->
            if (count < n * n / 2500) for (k in 0 until count) out[cells[k]] = true
        }
        return out
    }

    private inline fun pieces(m: BooleanArray, n: Int, value: Boolean, each: (IntArray, Int) -> Unit) {
        val seen = BooleanArray(m.size)
        val cells = IntArray(m.size)
        for (s in m.indices) {
            if (seen[s] || m[s] != value) continue
            var head = 0
            var tail = 0
            cells[tail++] = s
            seen[s] = true
            while (head < tail) {
                val i = cells[head++]
                val x = i % n
                val y = i / n
                for (k in 0 until 4) {
                    val xx = x + DX[k]
                    val yy = y + DY[k]
                    if (xx < 0 || yy < 0 || xx >= n || yy >= n) continue
                    val j = yy * n + xx
                    if (seen[j] || m[j] != value) continue
                    seen[j] = true
                    cells[tail++] = j
                }
            }
            each(cells, tail)
        }
    }

    private fun isLogo(ink: BooleanArray, n: Int): Boolean = big(ink, n) && !isBlob(ink, n)

    private fun big(ink: BooleanArray, n: Int): Boolean {
        val b = box(ink, n) ?: return false
        return max(b[2] - b[0], b[3] - b[1]) >= n * 0.12f && ink.count { it } >= n * n * 0.004f
    }

    private fun isBlob(ink: BooleanArray, n: Int): Boolean {
        val b = box(ink, n) ?: return false
        val size = (b[2] - b[0]) * (b[3] - b[1])
        val solid = ink.count { it }
        if (solid <= size * BLOB) return false
        // a full shape with something clearly cut out of it (a play button) reads well as it is
        return filled(ink, n).count { it } - solid < size * 0.05f
    }

    /** left, top, right, bottom (the last two just past the shape), or null when empty. */
    private fun box(m: BooleanArray, n: Int): IntArray? {
        var l = n
        var t = n
        var r = -1
        var b = -1
        for (i in m.indices) {
            if (!m[i]) continue
            val x = i % n
            val y = i / n
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
        }
        return if (r < 0) null else intArrayOf(l, t, r + 1, b + 1)
    }

    /** How many pixels each point lies inside [m] (0 outside). */
    private fun insideDistance(m: BooleanArray, n: Int): IntArray {
        val d = IntArray(m.size)
        for (y in 0 until n) for (x in 0 until n) {
            val i = y * n + x
            if (!m[i]) continue
            val up = if (y > 0) d[i - n] else 0
            val left = if (x > 0) d[i - 1] else 0
            d[i] = min(up, left) + 1
        }
        for (y in n - 1 downTo 0) for (x in n - 1 downTo 0) {
            val i = y * n + x
            if (!m[i]) continue
            val down = if (y < n - 1) d[i + n] else 0
            val right = if (x < n - 1) d[i + 1] else 0
            d[i] = min(d[i], min(down, right) + 1)
        }
        return d
    }

    /** White pixels with a one pixel soft edge. */
    private fun paint(ink: BooleanArray, n: Int): IntArray = IntArray(ink.size) { i ->
        val x = i % n
        val y = i / n
        var sum = 0
        for (dy in -1..1) for (dx in -1..1) {
            val xx = x + dx
            val yy = y + dy
            if (xx in 0 until n && yy in 0 until n && ink[yy * n + xx]) sum++
        }
        ((sum * 255 / 9) shl 24) or 0x00FFFFFF
    }

    private fun over(top: Int, under: Int): Int {
        val a = top ushr 24
        fun mix(s: Int) = (((top shr s) and 255) * a + ((under shr s) and 255) * (255 - a)) / 255
        return (255 shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private fun apart(a: Int, b: Int): Int = max(
        abs(((a shr 16) and 255) - ((b shr 16) and 255)),
        max(abs(((a shr 8) and 255) - ((b shr 8) and 255)), abs((a and 255) - (b and 255))),
    )

    private fun bin(p: Int): Int = ((p shr 12) and 0xF00) or ((p shr 8) and 0xF0) or ((p shr 4) and 0xF)

    private const val GRID = 12
    private val DX = intArrayOf(1, -1, 0, 0)
    private val DY = intArrayOf(0, 0, 1, -1)
}
