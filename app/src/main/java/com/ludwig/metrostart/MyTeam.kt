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

    private class Result(val match: SportsPage.Match, val result: Char)

    private class Form(val at: Long, val results: List<Result>, val logo: String?)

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
    /** Teams whose earlier games are unfolded. */
    private val opened = HashSet<String>()

    private fun dp(v: Int) = (v * d).toInt()

    /** Adds one card per team to [into]; [matches] are the page's loaded games. */
    fun render(into: LinearLayout, teams: List<Team>, matches: List<SportsPage.Match>) {
        for (t in teams.take(8)) into.addView(card(t, matches))
    }

    private fun card(t: Team, matches: List<SportsPage.Match>): View {
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        // flat, Windows Phone style: an accent bar down the left, no box behind it
        val outer = LinearLayout(act)
        outer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8); bottomMargin = dp(4) }
        val bar = View(act)
        bar.setBackgroundColor(NothingLook.accentOr(act.accent))
        outer.addView(bar, LinearLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT))
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(2), 0, dp(4))
        outer.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val labelRow = LinearLayout(act)
        labelRow.gravity = Gravity.CENTER_VERTICAL
        labelRow.addView(TextView(act).apply {
            text = "favorite"
            setTextColor(NothingLook.textAccentOr(act.accent))
            textSize = 14f
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        labelRow.addView(TextView(act).apply {
            text = "change"
            setTextColor(MainActivity.DIM_TEXT)
            textSize = 14f
            setPadding(dp(16), dp(4), 0, dp(4))
            setOnClickListener { page.chooseTeam() }
        })
        box.addView(labelRow)

        // crest, name, place in the table
        val top = LinearLayout(act)
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(0, dp(4), 0, 0)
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
        info.addView(TextView(act).apply {
            text = t.name.lowercase(Locale.getDefault())
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = light
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        })
        val pos = standings.position(t.league, t.id)
        info.addView(TextView(act).apply {
            text = if (pos != null) {
                val pts = if (t.league.sport == "soccer" && pos.second.isNotBlank()) " · ${pos.second} pts" else ""
                "${ordinal(pos.first)} in ${t.league.name.lowercase(Locale.getDefault())}$pts"
            } else {
                t.league.name.lowercase(Locale.getDefault())
            }
            setTextColor(MainActivity.DIM_TEXT)
            textSize = 14f
        })
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(top)

        // the live or next match, with its full date
        val now = System.currentTimeMillis()
        val ours = matches.filter { it.home.id == t.id || it.away.id == t.id }
        val live = ours.firstOrNull { it.state == "in" || (it.state == "pre" && it.start <= now && now - it.start < 3 * 3_600_000L) }
        val next = live ?: ours.filter { it.state == "pre" && it.start > now }.minByOrNull { it.start }
        box.addView(small(if (next === live && live != null) "live now" else "next", NothingLook.textAccentOr(act.accent)))
        if (next == null) {
            box.addView(TextView(act).apply {
                text = "no match this week"
                setTextColor(MainActivity.DIM_TEXT)
                textSize = 18f
                typeface = light
            })
        } else {
            val home = next.home.id == t.id
            val opp = if (home) next.away else next.home
            val where = if (home) "vs" else "at"
            val line = TextView(act)
            line.textSize = 21f
            line.typeface = light
            line.setSingleLine(true)
            line.ellipsize = TextUtils.TruncateAt.END
            val sub = TextView(act)
            sub.textSize = 14f
            sub.setTextColor(MainActivity.DIM_TEXT)
            if (next === live) {
                val us = (if (home) next.home.score else next.away.score) ?: "0"
                val them = opp.score ?: "0"
                line.text = "$us–$them $where ${opp.name}"
                line.setTextColor(NothingLook.textAccentOr(act.accent))
                sub.text = next.clock.takeIf { it.isNotBlank() && next.league.sport == "soccer" } ?: "live"
            } else {
                line.text = "$where ${opp.name}"
                line.setTextColor(Color.WHITE)
                sub.text = whenText(next.start)
            }
            val nb = LinearLayout(act)
            nb.orientation = LinearLayout.VERTICAL
            nb.addView(line)
            nb.addView(sub)
            nb.setOnClickListener { MatchCard.show(act, page, next) }
            box.addView(nb)
        }

        // earlier games: the last five, newest first, each with its date; tap one to open it
        val results = form?.results.orEmpty()
        if (results.isNotEmpty()) {
            // folded: one slim line of W/D/L squares; tap it for the games with their dates
            val open = t.id in opened
            val head = LinearLayout(act)
            head.gravity = Gravity.CENTER_VERTICAL
            head.setPadding(0, dp(12), 0, dp(4))
            head.addView(TextView(act).apply {
                text = "earlier games"
                setTextColor(NothingLook.textAccentOr(act.accent))
                textSize = 13f
                setPadding(0, 0, dp(10), 0)
            })
            if (!open) {
                for (r in results.asReversed()) head.addView(square(r.result, 16), LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(3) })
            }
            head.addView(TextView(act).apply {
                text = if (open) "hide" else "show"
                setTextColor(MainActivity.DIM_TEXT)
                textSize = 13f
                setPadding(dp(8), 0, 0, 0)
            })
            head.setOnClickListener {
                if (!opened.remove(t.id)) opened.add(t.id)
                page.redraw()
            }
            box.addView(head)
            if (open) for (r in results.asReversed()) box.addView(resultRow(t, r))
        }
        return outer
    }

    /** A W/D/L square in its colour. */
    private fun square(res: Char, size: Int) = TextView(act).apply {
        text = res.toString()
        gravity = Gravity.CENTER
        textSize = if (size < 20) 9f else 11f
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        setBackgroundColor(
            when (res) {
                'W' -> WIN
                'L' -> LOSS
                else -> DRAW
            },
        )
    }

    private fun small(s: String, color: Int) = TextView(act).apply {
        text = s
        setTextColor(color)
        textSize = 13f
        setPadding(0, dp(12), 0, dp(2))
    }

    private fun resultRow(t: Team, r: Result): View {
        val m = r.match
        val home = m.home.id == t.id
        val us = if (home) m.home else m.away
        val opp = if (home) m.away else m.home
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(5), 0, dp(5))
        val sq = square(r.result, 20)
        row.addView(sq, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(10) })
        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(crest, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
        opp.logo?.let { page.loadCrest(it, crest) }
        row.addView(TextView(act).apply {
            text = "${us.score ?: "–"}–${opp.score ?: "–"} ${if (home) "vs" else "at"} ${opp.name}"
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(act).apply {
            text = shortDate(m.start)
            setTextColor(MainActivity.DIM_TEXT)
            textSize = 13f
            setPadding(dp(8), 0, 0, 0)
        })
        row.setOnClickListener { MatchCard.show(act, page, m) }
        return row
    }

    /** "sat 6 dec" */
    private fun shortDate(at: Long): String {
        val lc = Locale.getDefault()
        val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        val dow = day.dayOfWeek.getDisplayName(TextStyle.SHORT, lc).lowercase(lc).trimEnd('.')
        val mon = day.month.getDisplayName(TextStyle.SHORT, lc).lowercase(lc).trimEnd('.')
        return "$dow ${day.dayOfMonth} $mon"
    }

    /** "sunday 14 december · 3:00 p.m. · in 3 days" (today / tomorrow by name). */
    private fun whenText(start: Long): String {
        val zone = ZoneId.systemDefault()
        val lc = Locale.getDefault()
        val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
        val today = LocalDate.now()
        val full = "${day.dayOfWeek.getDisplayName(TextStyle.FULL, lc).lowercase(lc)} ${day.dayOfMonth} " +
            day.month.getDisplayName(TextStyle.FULL, lc).lowercase(lc)
        val dayName = when (day) {
            today -> "today"
            today.plusDays(1) -> "tomorrow, $full"
            else -> full
        }
        val time = DateFormat.getTimeFormat(act).format(Date(start))
        val mins = (start - System.currentTimeMillis()) / 60_000L
        val days = today.until(day, java.time.temporal.ChronoUnit.DAYS)
        val left = when {
            mins < 60 -> "in $mins min"
            mins < 24 * 60 -> "in ${mins / 60} h ${mins % 60} min"
            days > 1 -> "in $days days"
            else -> null
        }
        return listOfNotNull(dayName, time, left).joinToString(" · ")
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
        val done = ArrayList<Result>()
        if (evs != null) {
            for (i in 0 until evs.length()) {
                val e = evs.optJSONObject(i) ?: continue
                val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val type = comp.optJSONObject("status")?.optJSONObject("type")
                if (type?.optString("state") != "post") continue
                val cs = comp.optJSONArray("competitors") ?: continue
                var us: JSONObject? = null
                var them: JSONObject? = null
                var home: SportsPage.Side? = null
                var away: SportsPage.Side? = null
                for (k in 0 until cs.length()) {
                    val c = cs.optJSONObject(k) ?: continue
                    val tm = c.optJSONObject("team") ?: continue
                    if (tm.optString("id") == t.id) us = c else them = c
                    val side = SportsPage.Side(
                        tm.optString("id"),
                        tm.optString("shortDisplayName").ifBlank { tm.optString("displayName") },
                        score(c),
                        tm.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
                            ?: tm.optString("logo").takeIf { it.startsWith("http") },
                        c.optBoolean("winner", false),
                    )
                    if (c.optString("homeAway") == "away") away = side else home = side
                }
                val u = us ?: continue
                val o = them ?: continue
                val h = home ?: continue
                val a = away ?: continue
                val r = when {
                    u.optBoolean("winner", false) -> 'W'
                    o.optBoolean("winner", false) -> 'L'
                    score(u) != null && score(u) == score(o) -> 'D'
                    t.league.sport == "soccer" -> 'D'
                    else -> continue
                }
                val at = runCatching { Instant.parse(fixIso(e.optString("date"))).toEpochMilli() }.getOrNull() ?: continue
                val m = SportsPage.Match(
                    e.optString("id"), t.league, at, "post",
                    type?.optString("shortDetail").orEmpty().ifBlank { "FT" }, "", h, a, null,
                )
                done.add(Result(m, r))
            }
        }
        return Form(SystemClock.elapsedRealtime(), done.sortedBy { it.match.start }.takeLast(5), logo)
    }

    /** ESPN gives the score as an object here ({value, displayValue}) and as a string elsewhere. */
    private fun score(c: JSONObject): String? =
        c.optJSONObject("score")?.optString("displayValue")?.takeIf { it.isNotBlank() }
            ?: c.optString("score").takeIf { it.isNotBlank() && !it.startsWith("{") }

    private fun fixIso(s: String): String =
        if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s
}
