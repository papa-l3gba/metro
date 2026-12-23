package com.ludwig.metrostart

import java.text.Normalizer
import java.util.Locale

/**
 * How a typed word finds an app (Ludwig, Dec 23). Accents and capitals never matter, the start of
 * any word counts ("maps" finds Google Maps), so do initials ("gm") and names typed without their
 * spaces. Only when nothing matches like that, names that are a typo away are shown ("yuotube").
 */
object AppSearch {

    private const val NONE = -1
    private const val TYPO = 5

    private val MARKS = Regex("\\p{Mn}+")
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case, without accents. */
    @JvmStatic
    fun norm(s: String): String =
        MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)
            .replace("œ", "oe").replace("æ", "ae").trim()

    /** How well [label] fits [query], both from [norm]: 0 is best, -1 is no match. Never a typo. */
    fun rank(label: String, query: String): Int {
        if (query.isEmpty()) return NONE
        if (label.startsWith(query)) return 0
        val words = label.split(SPLIT).filter { it.isNotEmpty() }
        if (words.any { it.startsWith(query) }) return 1
        if (label.contains(query)) return 2
        val typed = query.replace(SPLIT, "")
        if (typed.length < 2) return NONE
        if (words.size > 1 && words.joinToString("") { it.take(1) }.startsWith(typed)) return 3
        if (words.joinToString("").contains(typed)) return 4
        return NONE
    }

    /** True when [query] is one typo (two in a long word) away from [label] or from one of its words. */
    fun typo(label: String, query: String): Boolean {
        val typed = query.replace(SPLIT, "")
        if (typed.length < 4) return false
        val allowed = if (typed.length >= 7) 2 else 1
        val words = label.split(SPLIT).filter { it.isNotEmpty() }
        // from each word to the end, so "gogle maps" and "wats" (still typing) fit too
        return words.indices.any { i -> prefixDistance(typed, words.drop(i).joinToString("")) <= allowed }
    }

    /**
     * The fewest edits (a wrong, missing or extra letter, or two swapped ones) that turn [typed]
     * into the start of [word].
     */
    private fun prefixDistance(typed: String, word: String): Int {
        val w = word.take(typed.length + 2)
        var before = IntArray(0)
        var prev = IntArray(w.length + 1) { it }
        for (i in 1..typed.length) {
            val row = IntArray(w.length + 1)
            row[0] = i
            for (j in 1..w.length) {
                val same = typed[i - 1] == w[j - 1]
                var d = minOf(prev[j] + 1, row[j - 1] + 1, prev[j - 1] + if (same) 0 else 1)
                if (i > 1 && j > 1 && typed[i - 1] == w[j - 2] && typed[i - 2] == w[j - 1]) {
                    d = minOf(d, before[j - 2] + 1)
                }
                row[j] = d
            }
            before = prev
            prev = row
        }
        return prev.min()
    }

    /** The items whose name fits [query], best first; equal ones by [weight] (most used), then as given. */
    fun <T> find(items: List<T>, query: String, name: (T) -> String, weight: (T) -> Float): List<T> {
        val q = norm(query)
        if (q.isEmpty()) return emptyList()
        val names = items.map { norm(name(it)) }
        var hits = items.indices.map { it to rank(names[it], q) }.filter { it.second != NONE }
        if (hits.isEmpty()) hits = items.indices.filter { typo(names[it], q) }.map { it to TYPO }
        return hits.sortedWith(compareBy<Pair<Int, Int>> { it.second }.thenByDescending { weight(items[it.first]) })
            .map { items[it.first] }
    }
}
