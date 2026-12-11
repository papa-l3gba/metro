package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * "My team" cards at the top of a sports pivot: each followed team of that sport gets a big
 * Windows Phone style block with its crest, its place in the table, its last five results
 * (W/D/L squares) and its live or next match with a countdown. Tap the match to open its card.
 * Form comes from ESPN's public team schedule (no key), kept for 30 minutes.
 */
class MyTeam(private val act: MainActivity, private val page: SportsPage, private val standings: Standings) {

    class Team(val league: SportsPage.League, val id: String, val name: String)

    private class Form(val at: Long, val results: List<Char>, val logo: String?)

    companion object {
        private const val FORM_KEEP_MS = 30 * 60_000L
        private val forms = HashMap<String, Form>()
        private val formFailedAt = HashMap<String, Long>()
        private val WIN = 0xFF339933.toInt()
        private val DRAW = 0xFF6A6A6A.toInt()
        private val LOSS = 0xFFE51400.toInt()
    }

    private val d = act.density
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val formLoading = HashSet<String>()

    private fun dp(v: Int) = (v * d).toInt()

    /** Adds one card per team to [into]; [matches] are the page's loaded games. */
    fun render(into: LinearLayout, teams: List<Team>, matches: List<SportsPage.Match>) {
        for (t in teams.take(3)) into.addView(card(t, matches))
    }

    private fun card(t: Team, matches: List<SportsPage.Match>): View {
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(12), dp(14), dp(12))
        box.setBackgroundColor(0xFF1C1C1C.toInt())
        box.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12) }

        val label = TextView(act)
        label.text = "my team"
        label.setTextColor(act.accent)
        label.textSize = 13f
        box.addView(label)

        // crest, name, place in the table, form squares
        val top = LinearLayout(act)
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(0, dp(6), 0, 0)
        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        top.addView(crest, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) })
        val form = formOf(t)
        val logo = matches.firstNotNullOfOrNull { m ->
            when (t.id) {
                m.home.id -> m.home.logo
                m.away.id -> m.away.logo
                else -> null
            }
        } ?: form?.logo
        logo?.let { page.loadCrest(it, crest, 2) }

        val info = LinearLayout(act)
        info.orientation = LinearLayout.VERTICAL
        val name = TextView(act)
        name.text = t.name.lowercase(Locale.getDefault())
        name.setTextColor(Color.WHITE)
        name.textSize = 26f
        name.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        name.setSingleLine(true)
        name.ellipsize = TextUtils.TruncateAt.END
        info.addView(name)
        val pos = standings.position(t.league, t.id)
        val place = TextView(act)
        place.text = if (pos != null) {
            val pts = if (t.league.sport == "soccer" && pos.second.isNotBlank()) " · ${pos.second} pts" else ""
            "${ordinal(pos.first)} in ${t.league.name.lowercase(Locale.getDefault())}$pts"
        } else {
            t.league.name.lowercase(Locale.getDefault())
        }
        place.setTextColor(MainActivity.DIM_TEXT)
        place.textSize = 14f
        info.addView(place)
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(top)

        val results = form?.results.orEmpty()
        if (results.isNotEmpty()) {
            val row = LinearLayout(act)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(10), 0, 0)
            row.addView(TextView(act).apply {
                text = "form"
                setTextColor(MainActivity.DIM_TEXT)
                textSize = 13f
                setPadding(0, 0, dp(10), 0)
            })
            for (r in results) {
                val sq = TextView(act)
                sq.text = r.toString()
                sq.gravity = Gravity.CENTER
                sq.textSize = 12f
                sq.setTextColor(Color.WHITE)
                sq.typeface = Typeface.DEFAULT_BOLD
                sq.setBackgroundColor(
                    when (r) {
                        'W' -> WIN
                        'L' -> LOSS
                        else -> DRAW
                    },
                )
                row.addView(sq, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(4) })
            }
            box.addView(row)
        }

        // the live or next match
        val now = System.currentTimeMillis()
        val ours = matches.filter { it.home.id == t.id || it.away.id == t.id }
        val live = ours.firstOrNull { it.state == "in" || (it.state == "pre" && it.start <= now && now - it.start < 3 * 3_600_000L) }
        val next = live ?: ours.filter { it.state == "pre" && it.start > now }.minByOrNull { it.start }
        val nextLine = TextView(act)
        nextLine.textSize = 17f
        nextLine.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        nextLine.setPadding(0, dp(10), 0, 0)
        nextLine.setSingleLine(true)
        nextLine.ellipsize = TextUtils.TruncateAt.END
        if (next == null) {
            nextLine.text = "no match this week"
            nextLine.setTextColor(MainActivity.DIM_TEXT)
        } else {
            val home = next.home.id == t.id
            val opp = if (home) next.away else next.home
            val where = if (home) "vs" else "at"
            if (next === live) {
                val us = (if (home) next.home.score else next.away.score) ?: "0"
                val them = opp.score ?: "0"
                val clock = next.clock.takeIf { it.isNotBlank() && next.league.sport == "soccer" } ?: "live"
                nextLine.text = "live $clock  $us–$them $where ${opp.name}"
                nextLine.setTextColor(act.accent)
            } else {
                nextLine.text = "next: $where ${opp.name} · ${whenText(next.start)}"
                nextLine.setTextColor(Color.WHITE)
            }
            box.setOnClickListener { MatchCard.show(act, page, next) }
        }
        box.addView(nextLine)
        return box
    }

    private fun whenText(start: Long): String {
        val zone = ZoneId.systemDefault()
        val lc = Locale.getDefault()
        val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val today = LocalDate.now()
        val dayName = when (day) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            else -> day.dayOfWeek.getDisplayName(TextStyle.SHORT, lc).lowercase(lc)
        }
        val time = DateFormat.getTimeFormat(act).format(Date(start))
        val mins = (start - System.currentTimeMillis()) / 60_000L
        val left = when {
            mins < 60 -> "in $mins min"
            mins < 24 * 60 -> "in ${mins / 60} h ${mins % 60} min"
            else -> null
        }
        return listOfNotNull("$dayName $time", left).joinToString(" · ")
    }

    private fun ordinal(n: Int): String {
        val suf = if (n % 100 in 11..13) "th" else when (n % 10) {
            1 -> "st"
            2 -> "nd"
            3 -> "rd"
            else -> "th"
        }
        return "$n$suf"
    }

    /** The team's last five results, oldest first; loads them in the background when missing. */
    private fun formOf(t: Team): Form? {
        val key = "${t.league.slug}|${t.id}"
        val have = forms[key]
        val now = SystemClock.elapsedRealtime()
        if ((have == null || now - have.at > FORM_KEEP_MS) && key !in formLoading &&
            now - (formFailedAt[key] ?: -FORM_KEEP_MS) > 5 * 60_000L
        ) {
            formLoading.add(key)
            io.execute {
                val got = runCatching { fetchForm(t) }.getOrNull()
                main.post {
                    formLoading.remove(key)
                    if (got != null) forms[key] = got else formFailedAt[key] = SystemClock.elapsedRealtime()
                    page.redraw()
                }
            }
        }
        return have
    }

    private fun fetchForm(t: Team): Form {
        val root = JSONObject(
            page.fetch("https://site.api.espn.com/apis/site/v2/sports/${t.league.sport}/${t.league.slug}/teams/${t.id}/schedule"),
        )
        val logo = root.optJSONObject("team")?.let { tm ->
            tm.optString("logo").takeIf { it.startsWith("http") }
                ?: tm.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
        }
        val evs = root.optJSONArray("events")
        val done = ArrayList<Pair<Long, Char>>()
        if (evs != null) {
            for (i in 0 until evs.length()) {
                val e = evs.optJSONObject(i) ?: continue
                val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val state = comp.optJSONObject("status")?.optJSONObject("type")?.optString("state")
                if (state != "post") continue
                val cs = comp.optJSONArray("competitors") ?: continue
                var us: JSONObject? = null
                var them: JSONObject? = null
                for (k in 0 until cs.length()) {
                    val c = cs.optJSONObject(k) ?: continue
                    if (c.optJSONObject("team")?.optString("id") == t.id) us = c else them = c
                }
                val u = us ?: continue
                val o = them ?: continue
                val r = when {
                    u.optBoolean("winner", false) -> 'W'
                    o.optBoolean("winner", false) -> 'L'
                    score(u) != null && score(u) == score(o) -> 'D'
                    t.league.sport == "soccer" -> 'D'
                    else -> continue
                }
                val at = runCatching { Instant.parse(fixIso(e.optString("date"))).toEpochMilli() }.getOrNull() ?: continue
                done.add(at to r)
            }
        }
        return Form(SystemClock.elapsedRealtime(), done.sortedBy { it.first }.takeLast(5).map { it.second }, logo)
    }

    /** ESPN gives the score as an object here ({value, displayValue}) and as a string elsewhere. */
    private fun score(c: JSONObject): String? =
        c.optJSONObject("score")?.optString("displayValue")?.takeIf { it.isNotBlank() }
            ?: c.optString("score").takeIf { it.isNotBlank() && !it.startsWith("{") }

    private fun fixIso(s: String): String =
        if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s
}
