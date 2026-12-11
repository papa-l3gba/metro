package com.ludwig.metrostart

import android.content.SharedPreferences
import java.util.Locale

/**
 * Favourite fighters (UFC and boxing), next to the favourite teams the sports page already keeps
 * in "sportTeams". Saved by name as "KIND|name" lines (KIND is UFC or BOXING): boxing nights only
 * come with names, so a name is what both sources share.
 */
object Favorites {

    private const val PREF_FIGHTERS = "sportFighters"

    /** (kind, name) of every favourite fighter. */
    fun fighters(sp: SharedPreferences): List<Pair<String, String>> =
        (sp.getString(PREF_FIGHTERS, "") ?: "").split("\n").mapNotNull { line ->
            val i = line.indexOf('|')
            if (i <= 0 || i == line.length - 1) null else line.substring(0, i) to line.substring(i + 1)
        }

    private fun norm(s: String) = s.trim().lowercase(Locale.ROOT)

    fun isFighter(sp: SharedPreferences, name: String): Boolean {
        val n = norm(name)
        return n.isNotEmpty() && fighters(sp).any { norm(it.second) == n }
    }

    fun toggleFighter(sp: SharedPreferences, kind: String, name: String) {
        val now = fighters(sp)
        val n = norm(name)
        val next = if (now.any { norm(it.second) == n }) now.filter { norm(it.second) != n } else now + (kind to name.trim())
        sp.edit().putString(PREF_FIGHTERS, next.joinToString("\n") { "${it.first}|${it.second}" }).apply()
    }

    /** The fighters on a night: every bout's corners (UFC), or the names in "A vs B" (boxing). */
    fun fightersOf(e: Fights.Event): List<String> {
        if (e.bouts.isNotEmpty()) return e.bouts.flatMap { listOf(it.a.name, it.b.name) }.filter { it.isNotBlank() }
        return e.name.split(Regex("\\s+vs\\.?\\s+", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotBlank() }
    }

    /** Whether one of your favourite fighters is on this night's card. */
    fun hasFavorite(sp: SharedPreferences, e: Fights.Event): Boolean {
        val favs = fighters(sp).map { norm(it.second) }.toSet()
        if (favs.isEmpty()) return false
        if (fightersOf(e).any { norm(it) in favs }) return true
        val title = norm(e.name)
        return favs.any { it.length > 3 && title.contains(it) }
    }

    /** The bout with a favourite in it (else the main event), for the tile. */
    fun favoriteBout(sp: SharedPreferences, e: Fights.Event): Fights.Bout? {
        val favs = fighters(sp).map { norm(it.second) }.toSet()
        return e.bouts.firstOrNull { norm(it.a.name) in favs || norm(it.b.name) in favs } ?: e.bouts.firstOrNull()
    }
}
