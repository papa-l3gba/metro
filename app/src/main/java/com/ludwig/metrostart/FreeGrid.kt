package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * Windows Phone style free placement: every tile keeps its own grid spot (row, column), so a
 * tile can be dropped anywhere on Start. Tiles it lands on step aside in their row or swap
 * into the spot it left; only when there is no room do they slide down. Other tiles stay put,
 * and only fully empty rows get closed.
 *  - medium and bigger tiles still sit on the 2x2 block grid, small tiles on any cell
 *  - the first time (or after the column count changes) the spots come from [TilePacker]
 *  - a newly pinned tile takes the first free spot that fits it
 * Spots are saved in the "tilePos" pref as "cols#key|row|col;key|row|col;...".
 */
object FreeGrid {

    private const val PREF = "tilePos"

    private var loadedCols = -1
    private val pos = HashMap<String, IntArray>()
    private var saved: String? = null

    /** Spots when the current drag began; the drag always starts again from these. */
    private var base: Map<String, IntArray>? = null
    private var lastTarget: IntArray? = null

    /** A tile that just changed size: it keeps its spot and the others make room. */
    private var anchor: String? = null

    @JvmStatic
    fun anchorNext(key: String) {
        anchor = key
    }

    /** (row, column) per tile, in the order of [keys]. Saves the spots when they change. */
    @JvmStatic
    fun layout(sp: SharedPreferences, keys: List<String>, spans: List<IntArray>, cols: Int): List<IntArray> {
        load(sp, cols)
        if (keys.none { pos.containsKey(it) }) {
            pos.clear()
            val packed = TilePacker.pack(spans, cols)
            keys.forEachIndexed { i, k -> pos[k] = packed[i] }
        }
        val a = anchor
        anchor = null
        val out = resolve(keys, spans, cols, pos, a)
        pos.clear()
        keys.forEachIndexed { i, k -> pos[k] = out[i] }
        save(sp, cols)
        return out
    }

    @JvmStatic
    fun beginDrag() {
        base = pos.mapValues { it.value.copyOf() }
        lastTarget = null
    }

    @JvmStatic
    fun endDrag() {
        base = null
        lastTarget = null
    }

    /**
     * Moves [key] to (row, col) as seen from where the drag began. Returns true when any tile
     * got a new spot, so the caller lays the tiles out again.
     */
    @JvmStatic
    fun dragTo(keys: List<String>, spans: List<IntArray>, cols: Int, key: String, row: Int, col: Int): Boolean {
        val b = base ?: return false
        val i = keys.indexOf(key)
        if (i < 0) return false
        val target = snap(spans[i], cols, row, col)
        val last = lastTarget
        if (last != null && last.contentEquals(target)) return false
        lastTarget = target
        val given = HashMap(b)
        given[key] = target
        // tiles it lands on first try to step aside in their own row or take the spot it left
        // (a swap), so nothing below moves; only when there is no room do they slide down
        val swapped = trySwap(keys, spans, cols, given, i, b[key])
        val out = resolve(keys, spans, cols, swapped ?: given, key)
        var changed = false
        keys.forEachIndexed { j, k ->
            val old = pos[k]
            if (old == null || !old.contentEquals(out[j])) changed = true
            pos[k] = out[j]
        }
        return changed
    }

    /** Sort rank of a tile by its spot (top to bottom, left to right). */
    @JvmStatic
    fun rank(key: String): Int {
        val p = pos[key] ?: return Int.MAX_VALUE
        return p[0] * 64 + p[1]
    }

    // ---------------------------------------------------------------- placement

    private fun isBig(span: IntArray): Boolean = span[0] > 1 || span[1] > 1

    private fun snap(span: IntArray, cols: Int, row: Int, col: Int): IntArray {
        val w = span[0].coerceIn(1, cols)
        var c = col.coerceIn(0, cols - w)
        var r = row.coerceAtLeast(0)
        if (isBig(span)) {
            c -= c % 2
            r -= r % 2
        }
        return intArrayOf(r, c)
    }

    private class Occ(val cols: Int) {
        val rows = ArrayList<IntArray>()

        fun at(r: Int, c: Int): Int = if (r < rows.size) rows[r][c] else -1

        fun fits(r: Int, c: Int, w: Int, h: Int): Boolean {
            if (r < 0 || c < 0 || c + w > cols) return false
            for (rr in r until r + h) for (cc in c until c + w) if (at(rr, cc) != -1) return false
            return true
        }

        fun mark(r: Int, c: Int, w: Int, h: Int, v: Int) {
            while (rows.size < r + h) rows.add(IntArray(cols) { -1 })
            for (rr in r until r + h) for (cc in c until c + w) rows[rr][cc] = v
        }
    }

    private fun trySwap(
        keys: List<String>, spans: List<IntArray>, cols: Int,
        given: Map<String, IntArray>, ai: Int, origin: IntArray?
    ): Map<String, IntArray>? {
        val n = keys.size
        val w = IntArray(n) { spans[it][0].coerceIn(1, cols) }
        val h = IntArray(n) { spans[it][1].coerceAtLeast(1) }
        val spot = HashMap<Int, IntArray>()
        for (j in 0 until n) {
            val g = given[keys[j]] ?: continue
            spot[j] = snap(spans[j], cols, g[0], g[1])
        }
        val a = spot[ai] ?: return null
        fun overlaps(j: Int): Boolean {
            val p = spot[j] ?: return false
            return p[0] < a[0] + h[ai] && a[0] < p[0] + h[j] && p[1] < a[1] + w[ai] && a[1] < p[1] + w[j]
        }
        val displaced = (0 until n).filter { it != ai && overlaps(it) }
            .sortedWith(compareBy({ spot.getValue(it)[0] }, { spot.getValue(it)[1] }))
        if (displaced.isEmpty()) return null
        val occ = Occ(cols)
        for ((j, p) in spot) if (j !in displaced) occ.mark(p[0], p[1], w[j], h[j], j)
        val out = HashMap(given)
        for (j in displaced) {
            val p0 = spot.getValue(j)
            val big = isBig(spans[j])
            val rows = LinkedHashSet<Int>()
            rows.add(p0[0])
            if (origin != null) rows.add(if (big) origin[0] - origin[0] % 2 else origin[0])
            var found: IntArray? = null
            for (r in rows) {
                val colsByDistance = (0..cols - w[j]).filter { !big || it % 2 == 0 }
                    .sortedBy { kotlin.math.abs(it - p0[1]) }
                val c = colsByDistance.firstOrNull { occ.fits(r, it, w[j], h[j]) } ?: continue
                found = intArrayOf(r, c)
                break
            }
            val f = found ?: return null // no room beside it: fall back to sliding down
            occ.mark(f[0], f[1], w[j], h[j], j)
            out[keys[j]] = f
        }
        return out
    }

    private fun resolve(
        keys: List<String>, spans: List<IntArray>, cols: Int,
        given: Map<String, IntArray>, anchorKey: String?
    ): List<IntArray> {
        val n = keys.size
        val w = IntArray(n) { spans[it][0].coerceIn(1, cols) }
        val h = IntArray(n) { spans[it][1].coerceAtLeast(1) }
        val step = IntArray(n) { if (isBig(spans[it])) 2 else 1 }
        val out = Array(n) { intArrayOf(0, 0) }
        val occ = Occ(cols)

        fun put(i: Int, r: Int, c: Int) {
            out[i] = intArrayOf(r, c)
            occ.mark(r, c, w[i], h[i], i)
        }

        fun pushDown(i: Int, p: IntArray) {
            var r = p[0]
            while (!occ.fits(r, p[1], w[i], h[i])) r += step[i]
            put(i, r, p[1])
        }

        // 1. the tile being moved (or resized) takes its spot first
        val ai = if (anchorKey == null) -1 else keys.indexOf(anchorKey)
        val anchorSpot = if (ai >= 0) given[keys[ai]] else null
        if (ai >= 0 && anchorSpot != null) {
            val p = snap(spans[ai], cols, anchorSpot[0], anchorSpot[1])
            put(ai, p[0], p[1])
        }
        // 2. the others keep their spots, top to bottom; any it lands on slide down
        val placed = (0 until n).filter { it != ai && given[keys[it]] != null }
            .map { it to snap(spans[it], cols, given.getValue(keys[it])[0], given.getValue(keys[it])[1]) }
            .sortedWith(compareBy({ it.second[0] }, { it.second[1] }))
        for ((i, p) in placed) pushDown(i, p)
        // 3. new tiles take the first free spot that fits them
        for (i in 0 until n) {
            if (i == ai && anchorSpot != null) continue
            if (given[keys[i]] != null) continue
            var r = 0
            var spot: IntArray? = null
            while (spot == null) {
                var c = 0
                while (c + w[i] <= cols) {
                    if (occ.fits(r, c, w[i], h[i])) {
                        spot = intArrayOf(r, c)
                        break
                    }
                    c += step[i]
                }
                r += step[i]
            }
            put(i, spot[0], spot[1])
        }
        // 4. other tiles never move on their own (Ludwig: the one under shouldn't move), but a
        //    band of completely empty rows is closed up, two rows at a time so medium and
        //    bigger tiles stay on the block grid
        var used = 0
        for (i in 0 until n) used = maxOf(used, out[i][0] + h[i])
        val drop = IntArray(used + 1)
        var r = 0
        var removed = 0
        while (r < used) {
            if ((0 until cols).all { occ.at(r, it) == -1 }) {
                var end = r
                while (end < used && (0 until cols).all { occ.at(end, it) == -1 }) end++
                val run = end - r
                for (rr in r until end) drop[rr] = removed
                removed += run - run % 2
                r = end
            } else {
                drop[r] = removed
                r++
            }
        }
        drop[used] = removed
        return (0 until n).map { i -> intArrayOf(out[i][0] - drop[out[i][0]], out[i][1]) }
    }

    // ---------------------------------------------------------------- storage

    /**
     * Gives [key] the spot [rowsDown] rows under [under] (same column) and anchors it, so the
     * tiles already there slide down instead of it landing at the end. Does nothing if [under]
     * has no saved spot. Never throws.
     */
    @JvmStatic
    fun placeUnder(sp: SharedPreferences, key: String, under: String, rowsDown: Int) {
        runCatching {
            val s = sp.getString(PREF, null) ?: return
            val hash = s.indexOf('#')
            if (hash < 0) return
            var spot: IntArray? = null
            for (part in s.substring(hash + 1).split(';')) {
                val b = part.lastIndexOf('|')
                if (b <= 0) continue
                val a = part.lastIndexOf('|', b - 1)
                if (a <= 0 || part.substring(0, a) != under) continue
                val r = part.substring(a + 1, b).toIntOrNull() ?: continue
                val c = part.substring(b + 1).toIntOrNull() ?: continue
                spot = intArrayOf(r + rowsDown, c)
            }
            val p = spot ?: return
            val tail = if (s.endsWith(";") || s.endsWith("#")) "" else ";"
            sp.edit().putString(PREF, s + tail + key + "|" + p[0] + "|" + p[1] + ";").apply()
            anchorNext(key)
        }
    }

    private fun load(sp: SharedPreferences, cols: Int) {
        val stored = sp.getString(PREF, null)
        if (loadedCols == cols && stored == saved) return // a restored backup brings new spots
        loadedCols = cols
        pos.clear()
        saved = stored
        val s = stored ?: return
        val hash = s.indexOf('#')
        if (hash < 0 || s.substring(0, hash).toIntOrNull() != cols) return // grid changed: start fresh
        for (part in s.substring(hash + 1).split(';')) {
            val b = part.lastIndexOf('|')
            if (b <= 0) continue
            val a = part.lastIndexOf('|', b - 1)
            if (a <= 0) continue
            val r = part.substring(a + 1, b).toIntOrNull() ?: continue
            val c = part.substring(b + 1).toIntOrNull() ?: continue
            pos[part.substring(0, a)] = intArrayOf(r, c)
        }
    }

    private fun save(sp: SharedPreferences, cols: Int) {
        val sb = StringBuilder().append(cols).append('#')
        for ((k, p) in pos) sb.append(k).append('|').append(p[0]).append('|').append(p[1]).append(';')
        val s = sb.toString()
        if (s == saved) return
        saved = s
        sp.edit().putString(PREF, s).apply()
    }
}
