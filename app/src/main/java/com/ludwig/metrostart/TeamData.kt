package com.ludwig.metrostart

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Reads ESPN's answers for the team page and the top scorers. Nothing here touches the screen,
 * and every field may be missing: a player without a name is skipped, anything else stays empty.
 */
object TeamData {

    class Player(
        val id: String,
        val name: String,
        val jersey: String,
        /** "goalkeepers", "guards"… */
        val group: String,
        val photo: String?,
        /** "16 games · 5 goals · 3 assists", or the age when ESPN counts nothing here. */
        val line: String,
    )

    class Leader(
        val id: String,
        val name: String,
        val photo: String?,
        val jersey: String,
        val teamId: String,
        val team: String,
        val logo: String?,
        val color: String?,
        val value: String,
    )

    /** One list of a league: "goals" and its players, best first. */
    class Board(val title: String, val leaders: List<Leader>)

    // ------------------------------------------------------------------ squad

    /** The squad in groups by position, goalkeepers first for football, ESPN's own order otherwise. */
    fun squad(root: JSONObject): List<Pair<String, List<Player>>> {
        val arr = root.optJSONArray("athletes") ?: return emptyList()
        val out = ArrayList<Player>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val items = o.optJSONArray("items")
            if (items == null) {
                player(o, null)?.let { out.add(it) }
            } else {
                // hockey, American football and baseball come already grouped
                val group = str(o, "position").replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase(Locale.ROOT)
                for (k in 0 until items.length()) items.optJSONObject(k)?.let { p -> player(p, group) }?.let { out.add(it) }
            }
        }
        val order = listOf("goalkeepers", "defenders", "midfielders", "forwards")
        return out.groupBy { it.group }.toList()
            .sortedBy { (g, _) -> order.indexOf(g).let { if (it < 0) order.size else it } }
            .map { (g, ps) -> g to ps.sortedBy { it.jersey.toIntOrNull() ?: 1000 } }
    }

    private fun player(o: JSONObject, group: String?): Player? {
        val name = str(o, "displayName").ifBlank { str(o, "fullName") }
        if (name.isBlank()) return null
        val pos = o.optJSONObject("position")
        val posName = (pos?.let { str(it, "displayName").ifBlank { str(it, "name") } }.orEmpty()).lowercase(Locale.ROOT)
        val st = seasonStats(o)
        fun count(key: String, one: String, many: String): String? =
            st[key]?.takeIf { it > 0 }?.let { "$it ${if (it == 1) one else many}" }
        val did = listOfNotNull(
            count("appearances", "game", "games"),
            count("totalGoals", "goal", "goals"),
            count("goalAssists", "assist", "assists"),
        )
        val age = o.optInt("age", 0)
        val line = when {
            did.isNotEmpty() -> did.joinToString(" · ")
            else -> listOfNotNull(posName.takeIf { group != null && it.isNotBlank() }, "age $age".takeIf { age > 0 }).joinToString(" · ")
        }
        return Player(
            str(o, "id"), name, str(o, "jersey"),
            group?.ifBlank { null } ?: if (posName.isBlank()) "players" else posName + "s",
            photo(o), line,
        )
    }

    /** Every number ESPN counted for the player this season, by name. */
    private fun seasonStats(o: JSONObject): Map<String, Int> {
        val cats = o.optJSONObject("statistics")?.optJSONObject("splits")?.optJSONArray("categories") ?: return emptyMap()
        val out = HashMap<String, Int>()
        for (i in 0 until cats.length()) {
            val stats = cats.optJSONObject(i)?.optJSONArray("stats") ?: continue
            for (k in 0 until stats.length()) {
                val s = stats.optJSONObject(k) ?: continue
                out[str(s, "name")] = s.optDouble("value", 0.0).let { if (it.isNaN()) 0 else it.toInt() }
            }
        }
        return out
    }

    // ------------------------------------------------------------------ top scorers

    /** Which lists a sport shows: ESPN's category name to our title. */
    private fun wanted(sport: String): List<Pair<String, String>> = when (sport) {
        "soccer" -> listOf("goalsLeaders" to "goals", "assistsLeaders" to "assists")
        "hockey" -> listOf("goals" to "goals", "assists" to "assists", "points" to "points")
        "basketball" -> listOf("pointsPerGame" to "points per game", "assistsPerGame" to "assists per game", "reboundsPerGame" to "rebounds per game")
        "football" -> listOf("passingYards" to "passing yards", "rushingYards" to "rushing yards", "receivingYards" to "receiving yards")
        else -> listOf("homeRuns" to "home runs", "RBIs" to "runs batted in", "avg" to "batting average")
    }

    /** Football answers hold "stats" as a list, the other sports "leaders.categories". */
    fun boards(sport: String, root: JSONObject): List<Board> {
        val cats = root.optJSONArray("stats")
            ?: root.optJSONObject("stats")?.optJSONArray("categories")
            ?: root.optJSONObject("leaders")?.optJSONArray("categories")
            ?: return emptyList()
        return wanted(sport).mapNotNull { (key, title) ->
            val cat = (0 until cats.length()).firstNotNullOfOrNull { i -> cats.optJSONObject(i)?.takeIf { str(it, "name") == key } }
            val list = leaders(cat?.optJSONArray("leaders"), key == "avg")
            if (list.isEmpty()) null else Board(title, list)
        }
    }

    private fun leaders(arr: JSONArray?, average: Boolean): List<Leader> {
        if (arr == null) return emptyList()
        val out = ArrayList<Leader>()
        for (i in 0 until arr.length()) {
            val l = arr.optJSONObject(i) ?: continue
            val a = l.optJSONObject("athlete") ?: continue
            val name = str(a, "displayName")
            val v = l.optDouble("value", 0.0)
            if (name.isBlank() || v.isNaN() || v <= 0.0) continue // small cups list everyone, also with 0 goals
            val t = l.optJSONObject("team") ?: a.optJSONObject("team")
            val shown = str(l, "displayValue")
            out.add(
                Leader(
                    str(a, "id"), name, photo(a), str(a, "jersey"),
                    t?.let { str(it, "id") }.orEmpty(),
                    t?.let { x -> str(x, "shortDisplayName").ifBlank { str(x, "name") }.ifBlank { str(x, "displayName") } }.orEmpty(),
                    t?.optJSONArray("logos")?.optJSONObject(0)?.let { str(it, "href") }?.takeIf { it.startsWith("http") },
                    t?.let { str(it, "color") }?.takeIf { it.isNotBlank() },
                    when {
                        average -> String.format(Locale.ROOT, "%.3f", v).removePrefix("0")
                        // football writes "Matches: 16, Goals: 22" and baseball the whole season line
                        shown.isBlank() || shown.length > 7 -> if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.ROOT, "%.1f", v)
                        else -> shown
                    },
                ),
            )
        }
        return out
    }

    // ------------------------------------------------------------------ helpers

    private fun photo(a: JSONObject): String? =
        (a.optJSONObject("headshot")?.let { str(it, "href") } ?: str(a, "headshot")).takeIf { it.startsWith("http") }

    /** optString turns a JSON null into the word "null" on Android. */
    private fun str(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key)

    /** 1st, 2nd, 3rd, 4th, 11th… */
    fun ordinal(n: Int): String {
        val end = if (n % 100 in 11..13) "th" else when (n % 10) {
            1 -> "st"
            2 -> "nd"
            3 -> "rd"
            else -> "th"
        }
        return "$n$end"
    }

    /** The rows of a table around the team: two above and two below, always five when there are that many. */
    fun <T> around(rows: List<T>, at: Int, size: Int = 5): List<T> {
        if (at < 0) return emptyList()
        val from = (at - size / 2).coerceAtMost(rows.size - size).coerceAtLeast(0)
        return rows.subList(from, (from + size).coerceAtMost(rows.size))
    }
}
