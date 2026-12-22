package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The "table" pivot of the sports page: one standings table per chosen league, ESPN's public
 * standings (same source as the scores, no key). Coloured bars on the left are the league's own
 * zones (Champions League, relegation…), explained under each table. Followed teams are in the
 * accent; tap a team for its page, long press to follow it.
 */
class Standings(private val act: MainActivity, private val page: SportsPage) {

    class Row(
        val id: String,
        val name: String,
        val logo: String?,
        val rank: Int,
        val values: List<String>,
        val noteColor: Int?,
        val note: String?,
    )

    class Group(val name: String, val heads: List<String>, val rows: List<Row>)

    private class Cached(val at: Long, val groups: List<Group>)

    companion object {
        private const val KEEP_MS = 10 * 60_000L
        private val cache = HashMap<String, Cached>()
        private val failedAt = HashMap<String, Long>()

        /** Stat names per sport, in column order; the last one is drawn bold. */
        private fun columns(sport: String): List<Pair<String, String>> = when (sport) {
            "soccer" -> listOf(
                "gamesPlayed" to "P", "wins" to "W", "ties" to "D", "losses" to "L",
                "pointDifferential" to "GD", "points" to "Pts",
            )
            "hockey" -> listOf(
                "gamesPlayed" to "GP", "wins" to "W", "losses" to "L", "otLosses" to "OT", "points" to "Pts",
            )
            "football" -> listOf("wins" to "W", "losses" to "L", "ties" to "T", "winPercent" to "Pct")
            else -> listOf("wins" to "W", "losses" to "L", "gamesBehind" to "GB", "winPercent" to "Pct")
        }
    }

    private val d = act.density
    private val io = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val loading = HashSet<String>()

    private fun dp(v: Int) = (v * d).toInt()

    /** Fills [into] with every league's table; loads what is missing or old, then redraws. */
    fun render(into: LinearLayout, leagues: List<SportsPage.League>) {
        into.removeAllViews()
        if (leagues.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        for (lg in leagues) {
            val have = cache[lg.slug]
            if ((have == null || now - have.at > KEEP_MS) && lg.slug !in loading &&
                now - (failedAt[lg.slug] ?: -KEEP_MS) > 60_000L
            ) {
                load(lg)
            }
            if (have != null && have.groups.isEmpty()) continue // cups and friendlies have no table
            into.addView(title(lg.name))
            when {
                have != null -> for (g in have.groups) drawGroup(into, lg, g, have.groups.size > 1)
                lg.slug in loading -> into.addView(dim("loading table…"))
                else -> into.addView(dim("couldn't load the table, tap to try again").apply {
                    setOnClickListener { failedAt.remove(lg.slug); page.redraw() }
                })
            }
        }
    }

    /**
     * A team's place in its league table (rank, points or last column), for the "my team" card.
     * Loads the table in the background when it isn't here yet; the page redraws when it comes.
     */
    fun position(lg: SportsPage.League, teamId: String): Pair<Int, String>? {
        val now = SystemClock.elapsedRealtime()
        val have = cache[lg.slug]
        if ((have == null || now - have.at > KEEP_MS) && lg.slug !in loading &&
            now - (failedAt[lg.slug] ?: -KEEP_MS) > 60_000L
        ) {
            load(lg)
        }
        val groups = have?.groups ?: return null
        for (g in groups) {
            val r = g.rows.firstOrNull { it.id == teamId } ?: continue
            return r.rank to r.values.lastOrNull().orEmpty()
        }
        return null
    }

    private fun load(lg: SportsPage.League) {
        loading.add(lg.slug)
        io.execute {
            val got = runCatching {
                parse(lg, JSONObject(page.fetch("https://site.api.espn.com/apis/v2/sports/${lg.sport}/${lg.slug}/standings")))
            }.getOrNull()
            main.post {
                loading.remove(lg.slug)
                if (got != null) {
                    cache[lg.slug] = Cached(SystemClock.elapsedRealtime(), got)
                    failedAt.remove(lg.slug)
                } else {
                    failedAt[lg.slug] = SystemClock.elapsedRealtime()
                }
                page.redraw()
            }
        }
    }

    internal fun parse(lg: SportsPage.League, root: JSONObject): List<Group> {
        val out = ArrayList<Group>()
        collect(lg, root, out)
        return out
    }

    /** Tables sit at the top or inside "children" (conferences, groups), sometimes two levels down. */
    private fun collect(lg: SportsPage.League, node: JSONObject, out: MutableList<Group>) {
        val entries = node.optJSONObject("standings")?.optJSONArray("entries")
        if (entries != null && entries.length() > 0) {
            val cols = columns(lg.sport)
            val rows = ArrayList<Row>()
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val t = e.optJSONObject("team") ?: continue
                val stats = HashMap<String, String>()
                var rank = 0
                var seed = 0
                val arr = e.optJSONArray("stats")
                if (arr != null) {
                    for (k in 0 until arr.length()) {
                        val s = arr.optJSONObject(k) ?: continue
                        val n = s.optString("name")
                        stats[n] = s.optString("displayValue")
                        if (n == "rank") rank = s.optInt("value", s.optString("displayValue").toIntOrNull() ?: 0)
                        if (n == "playoffSeed") seed = s.optInt("value", 0)
                    }
                }
                val note = e.optJSONObject("note")
                val color = note?.optString("color")?.trimStart('#')?.takeIf { it.length == 6 }
                    ?.let { runCatching { Color.parseColor("#$it") }.getOrNull() }
                rows.add(
                    Row(
                        t.optString("id"),
                        t.optString("shortDisplayName").ifBlank { t.optString("displayName") },
                        t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") },
                        if (rank > 0) rank else if (seed > 0) seed else i + 1,
                        cols.map { (n, _) -> stats[n].orEmpty().ifBlank { "–" } },
                        color,
                        note?.optString("description")?.takeIf { it.isNotBlank() },
                    ),
                )
            }
            val sorted = if (rows.all { it.rank > 0 }) rows.sortedBy { it.rank } else rows
            out.add(Group(node.optString("name"), cols.map { it.second }, sorted))
        }
        val kids = node.optJSONArray("children") ?: return
        for (i in 0 until kids.length()) kids.optJSONObject(i)?.let { collect(lg, it, out) }
    }

    // ------------------------------------------------------------------ drawing

    private fun title(s: String) = TextView(act).apply {
        text = s.lowercase(Locale.getDefault())
        setTextColor(Color.WHITE)
        textSize = 24f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(24), 0, dp(4))
    }

    private fun dim(s: String) = TextView(act).apply {
        text = s
        setTextColor(MainActivity.DIM_TEXT)
        textSize = 15f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(6), 0, dp(4))
    }

    private fun drawGroup(into: LinearLayout, lg: SportsPage.League, g: Group, named: Boolean) {
        if (named && g.name.isNotBlank()) {
            into.addView(TextView(act).apply {
                text = g.name.lowercase(Locale.getDefault())
                setTextColor(NothingLook.textAccentOr(act.accent))
                textSize = 16f
                setPadding(0, dp(12), 0, dp(2))
            })
        }
        into.addView(line(null, "#", null, "team", g.heads, null, head = true))
        for (r in g.rows) {
            val fav = page.isFollowed(lg, r.id)
            val v = line(r.noteColor, r.rank.toString(), r.logo, r.name, r.values, if (fav) NothingLook.accentOr(act.accent) else null, head = false)
            // my team's row stands out in a soft band of the accent, easy to find in a long table
            if (fav) v.setBackgroundColor((NothingLook.accentOr(act.accent) and 0x00FFFFFF) or 0x33000000)
            v.setOnClickListener { TeamPage.show(act, page, lg, SportsPage.Side(r.id, r.name, null, r.logo, false)) }
            v.setOnLongClickListener { teamMenu(lg, r); true }
            into.addView(v)
        }
        // what the coloured bars mean
        val notes = LinkedHashMap<String, Int>()
        for (r in g.rows) {
            val n = r.note ?: continue
            val c = r.noteColor ?: continue
            if (n !in notes) notes[n] = c
        }
        for ((n, c) in notes) {
            val l = LinearLayout(act)
            l.gravity = Gravity.CENTER_VERTICAL
            l.setPadding(0, dp(3), 0, 0)
            val dot = View(act)
            dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
            l.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(8) })
            l.addView(TextView(act).apply {
                text = n.lowercase(Locale.getDefault())
                setTextColor(MainActivity.DIM_TEXT)
                textSize = 12f
            })
            into.addView(l)
        }
    }

    internal fun line(
        bar: Int?, rank: String, logo: String?, name: String, values: List<String>, nameColor: Int?, head: Boolean,
    ): View {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, if (head) dp(6) else dp(5), 0, if (head) dp(4) else dp(5))
        val b = View(act)
        b.setBackgroundColor(bar ?: if (head) Color.TRANSPARENT else 0xFF2A2A2A.toInt())
        row.addView(b, LinearLayout.LayoutParams(dp(4), if (head) dp(12) else dp(22)))

        val rk = cell(rank, head, Gravity.END)
        row.addView(rk, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })

        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(crest, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
        logo?.let { page.loadCrest(it, crest) }

        val nm = TextView(act)
        nm.text = name
        nm.setSingleLine(true)
        nm.ellipsize = TextUtils.TruncateAt.END
        if (head) {
            nm.textSize = 12f
            nm.setTextColor(MainActivity.DIM_TEXT)
        } else {
            nm.textSize = 17f
            nm.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            nm.setTextColor(nameColor ?: Color.WHITE)
        }
        row.addView(nm, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        values.forEachIndexed { i, s ->
            val last = i == values.size - 1
            val c = cell(s, head, Gravity.END)
            if (last && !head) {
                c.typeface = Typeface.DEFAULT_BOLD
                c.setTextColor(Color.WHITE)
            }
            row.addView(c, LinearLayout.LayoutParams(dp(if (last) 34 else 28), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return row
    }

    private fun cell(s: String, head: Boolean, g: Int) = TextView(act).apply {
        text = s
        gravity = g
        setSingleLine(true)
        textSize = if (head) 12f else 14f
        setTextColor(if (head) MainActivity.DIM_TEXT else 0xFFCFCFCF.toInt())
    }

    private fun teamMenu(lg: SportsPage.League, r: Row) {
        val side = SportsPage.Side(r.id, r.name, null, r.logo, false)
        val labels = listOf(if (page.isFollowed(lg, r.id)) "stop following ${r.name}" else "follow ${r.name}")
        val acts = listOf(Runnable { page.toggleFollow(lg, side) })
        act.showMenu(r.name, labels, acts, -1)
    }
}
