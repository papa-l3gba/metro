package com.ludwig.metrostart

import org.json.JSONObject
import java.util.Locale

/**
 * What the sports tile says about a match, worked out from ESPN's answer: how it stands ("61'",
 * "half time", "0:41 · 2nd", "postponed") and who scored.
 * No Android in here, so all of it is unit tested (SportFactsTest).
 */
object SportFacts {

    /** A live answer older than this is no longer called live: the tile says when it is from. */
    const val OLD_MS = 5 * 60_000L

    // ------------------------------------------------------------------ how it stands

    /** "postponed", "cancelled"… for a game that isn't played as planned, else null. ESPN calls some of them finished, 0-0. */
    fun calledOff(type: String, detail: String): String? {
        val s = "$type $detail".uppercase(Locale.ROOT)
        return when {
            "POSTPONE" in s || "PPD" in s -> "postponed"
            "CANCEL" in s -> "cancelled"
            "ABANDON" in s -> "abandoned"
            "SUSPEND" in s -> "suspended"
            "FORFEIT" in s -> "forfeit"
            else -> null
        }
    }

    fun delayed(type: String): Boolean = "DELAY" in type.uppercase(Locale.ROOT)

    /** The corner text of a game being played. [at] is when ESPN gave this answer. */
    fun live(sport: String, type: String, detail: String, clock: String, at: Long, now: Long): String {
        val t = type.uppercase(Locale.ROOT)
        val det = detail.trim().lowercase(Locale.ROOT)
        if (delayed(type)) return "delayed"
        if ("HALFTIME" in t || det == "ht" || det == "halftime" || det == "half time") return "half time"
        if (sport == "soccer") {
            if ("SHOOTOUT" in t || det.startsWith("pen")) return "penalties"
            return if (clock.isBlank()) "live" else minute(clock, at, now)
        }
        // the clock alone says nothing in these sports ("0:00" all through a baseball game):
        // ESPN's own line has the period too ("0:41 - 2nd", "Top 5th")
        return det.replace(" - ", " · ").ifBlank { "live" }
    }

    /**
     * The minute as ESPN gave it, moved on by the time since that answer, so it keeps running
     * between fetches but never past the end of the half. Stoppage time is shown as given.
     */
    fun minute(clock: String, at: Long, now: Long): String {
        val c = clock.trim()
        val base = Regex("^(\\d+)'?$").find(c)?.groupValues?.get(1)?.toIntOrNull() ?: return c
        val more = if (at <= 0L) 0 else ((now - at) / 60_000L).toInt().coerceIn(0, 10)
        val end = intArrayOf(45, 90, 105, 120).firstOrNull { base <= it } ?: base
        return "${minOf(base + more, end)}'"
    }

    /** The corner text of a finished game: "final", or how it was decided. */
    fun finished(detail: String): String {
        val det = detail.trim().lowercase(Locale.ROOT)
        return when {
            "pen" in det -> "final · penalties"
            det == "aet" || "extra" in det -> "final · extra time"
            det.startsWith("final/") -> "final · " + det.removePrefix("final/")
            else -> "final"
        }
    }

    // ------------------------------------------------------------------ who scored

    class Goal(val teamId: String, val who: String, val minute: String, val own: Boolean, val pen: Boolean)

    /** The goals of a scoreboard game, in order; the kicks of a shoot-out are not goals. */
    fun goals(comp: JSONObject): List<Goal> {
        val arr = comp.optJSONArray("details") ?: return emptyList()
        val out = ArrayList<Goal>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            if (!e.optBoolean("scoringPlay") || e.optBoolean("shootout")) continue
            val p = e.optJSONArray("athletesInvolved")?.optJSONObject(0)
            val who = surname(p?.optString("shortName").orEmpty().ifBlank { p?.optString("displayName").orEmpty() })
            out.add(
                Goal(
                    e.optJSONObject("team")?.optString("id").orEmpty(),
                    who.ifBlank { "goal" },
                    e.optJSONObject("clock")?.optString("displayValue").orEmpty(),
                    e.optBoolean("ownGoal"),
                    e.optBoolean("penaltyKick"),
                ),
            )
        }
        return out
    }

    /** "B. Fernandes" is "Fernandes"; "Pedri" stays. */
    private fun surname(s: String): String = s.trim().replace(Regex("^(\\S{1,3}\\.\\s*)+"), "")

    /**
     * Home and away goals. An own goal counts for the other side, and sources differ on whose
     * name it is listed under, so the side that adds up to the real score is the one used.
     */
    fun sides(goals: List<Goal>, homeId: String, awayId: String, homeScore: Int?): Pair<List<Goal>, List<Goal>> {
        val known = goals.filter { it.teamId == homeId || it.teamId == awayId }
        val asListed = known.partition { it.teamId == homeId }
        if (homeScore == null || asListed.first.size == homeScore) return asListed
        val turned = known.partition { (it.teamId == homeId) != it.own }
        return if (turned.first.size == homeScore) turned else asListed
    }

    /** One line per scorer, "Fernandes 45'+4' (p), 52'", at most [max] lines. */
    fun scorers(goals: List<Goal>, max: Int): String {
        val by = LinkedHashMap<String, MutableList<String>>()
        for (g in goals) {
            val tag = if (g.own) " (og)" else if (g.pen) " (p)" else ""
            by.getOrPut(g.who) { ArrayList() }.add(g.minute + tag)
        }
        val lines = by.map { (who, at) -> "$who ${at.joinToString(", ")}".trim() }
        if (lines.size <= max) return lines.joinToString("\n")
        return (lines.take(max - 1) + "+${lines.size - max + 1} more").joinToString("\n")
    }
}
