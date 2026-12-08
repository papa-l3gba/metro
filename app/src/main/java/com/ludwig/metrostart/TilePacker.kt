package com.ludwig.metrostart

/**
 * Places tiles on the grid in pin order, Windows Phone style, so they always stack together:
 *  - medium and bigger tiles snap to the 2x2 block grid; small tiles fill any free cell
 *  - when a bigger tile can't fit next to the small tiles at the end of the grid (a wide or
 *    full-row tile after a half-filled row of small tiles), it moves up into that row and
 *    those small tiles flow in after it, so no empty band is ever left above it
 *  - a row left completely empty is always closed up
 */
object TilePacker {

    /** [spans] holds (width, height) in cells per tile. Returns (row, column) per tile. */
    fun pack(spans: List<IntArray>, cols: Int): List<IntArray> {
        val n = spans.size
        val rowsMax = 4 * n + 8
        val occ = Array(rowsMax) { IntArray(cols) { -1 } }
        val pos = Array(n) { intArrayOf(-1, -1) }

        fun w(i: Int) = minOf(cols, spans[i][0].coerceAtLeast(1))
        fun h(i: Int) = spans[i][1].coerceAtLeast(1)
        fun small(i: Int) = w(i) == 1 && h(i) == 1

        fun fits(r: Int, c: Int, wd: Int, ht: Int): Boolean {
            if (r + ht > rowsMax || c + wd > cols) return false
            for (rr in r until r + ht) for (cc in c until c + wd) if (occ[rr][cc] != -1) return false
            return true
        }

        fun mark(i: Int, r: Int, c: Int, v: Int) {
            for (rr in r until r + h(i)) for (cc in c until c + w(i)) occ[rr][cc] = v
        }

        fun firstFit(i: Int): IntArray {
            val block = w(i) >= 2 || h(i) >= 2
            for (r in 0 until rowsMax - h(i)) {
                if (block && r % 2 != 0) continue
                for (c in 0..cols - w(i)) {
                    if (block && c % 2 != 0) continue
                    if (fits(r, c, w(i), h(i))) return intArrayOf(r, c)
                }
            }
            return intArrayOf(rowsMax - h(i), 0)
        }

        fun put(i: Int, p: IntArray) {
            pos[i] = p
            mark(i, p[0], p[1], i)
        }

        for (i in 0 until n) {
            var p = firstFit(i)
            if (!small(i) && p[0] > 0) {
                // rows just above where it landed that hold only small tiles and free cells
                var top = p[0]
                while (top > 0 && occ[top - 1].all { it == -1 || small(it) }) top--
                // start at the first of those rows that still has a hole
                var a = top
                while (a < p[0] && occ[a].none { it == -1 }) a++
                if (a < p[0] && (a until p[0]).any { r -> occ[r].any { it == -1 } }) {
                    val movers = (0 until i).filter { j -> pos[j][0] >= a && pos[j][0] < p[0] }
                    if (movers.isNotEmpty() && movers.all { small(it) }) {
                        for (j in movers) mark(j, pos[j][0], pos[j][1], -1)
                        p = firstFit(i)
                        put(i, p)
                        for (j in movers) put(j, firstFit(j))
                        continue
                    }
                }
            }
            put(i, p)
        }
        // A medium tile can only start on an even row, so a row of small tiles followed by a
        // medium could leave one completely empty row between them. Close every empty row:
        // no tile crosses an empty row, so moving everything below it up is always safe.
        var used = 0
        for (i in 0 until n) used = maxOf(used, pos[i][0] + h(i))
        val empty = (0 until used).filter { r -> occ[r].all { it == -1 } }
        if (empty.isNotEmpty()) {
            for (i in 0 until n) {
                val shift = empty.count { it < pos[i][0] }
                pos[i] = intArrayOf(pos[i][0] - shift, pos[i][1])
            }
        }
        return pos.toList()
    }
}
