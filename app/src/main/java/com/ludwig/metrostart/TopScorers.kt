package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
 * "top scorers", beside the "table" button of the sports page: goals and assists of every chosen
 * league (points, assists and rebounds for the NBA…), from ESPN's public season leaders.
 * Five players per list, "show more" unfolds it. Players of your favorites are in the accent;
 * tap a player to open the team's page.
 */
class TopScorers(private val act: MainActivity, private val page: SportsPage) {

    private class Cached(val at: Long, val boards: List<TeamData.Board>)

    companion object {
        private const val KEEP_MS = 30 * 60_000L
        private const val RETRY_MS = 60_000L
        private const val SHORT = 5
        private const val LONG = 20
        private val cache = HashMap<String, Cached>()
        private val failedAt = HashMap<String, Long>()
    }

    private val io = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val loading = HashSet<String>()
    /** Lists unfolded with "show more": "esp.1 goals". */
    private val opened = HashSet<String>()

    private fun dp(v: Int) = (v * act.density).toInt()

    fun render(into: LinearLayout, leagues: List<SportsPage.League>) {
        into.removeAllViews()
        val now = SystemClock.elapsedRealtime()
        var shown = 0
        for (lg in leagues) {
            val have = cache[lg.slug]
            val failed = failedAt[lg.slug]
            if ((have == null || now - have.at > KEEP_MS) && lg.slug !in loading && (failed == null || now - failed > RETRY_MS)) load(lg)
            if (have != null && have.boards.isEmpty()) continue // friendlies, or a season not started
            shown++
            into.addView(title(lg.name))
            when {
                have != null -> for (b in have.boards) board(into, lg, b)
                lg.slug in loading -> into.addView(dim("loading top scorers…"))
                else -> into.addView(dim("couldn't load the top scorers, tap to try again").apply {
                    setOnClickListener { failedAt.remove(lg.slug); page.redraw() }
                })
            }
        }
        if (shown == 0) into.addView(dim("no top scorers yet this season"))
    }

    private fun load(lg: SportsPage.League) {
        loading.add(lg.slug)
        io.execute {
            val got = runCatching { fetch(lg) }.getOrNull()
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

    private fun fetch(lg: SportsPage.League): List<TeamData.Board> {
        val url = if (lg.sport == "soccer") {
            "https://site.api.espn.com/apis/site/v2/sports/soccer/${lg.slug}/statistics"
        } else {
            "https://site.api.espn.com/apis/site/v3/sports/${lg.sport}/${lg.slug}/leaders?limit=10" // ESPN answers http 500 to 20
        }
        return TeamData.boards(lg.sport, JSONObject(Espn.get(act, url, KEEP_MS)))
    }

    // ------------------------------------------------------------------ drawing

    private fun board(into: LinearLayout, lg: SportsPage.League, b: TeamData.Board) {
        val key = "${lg.slug} ${b.title}"
        val open = key in opened
        into.addView(TextView(act).apply {
            text = b.title
            setTextColor(NothingLook.textAccentOr(act.accent))
            textSize = 16f
            setPadding(0, dp(12), 0, dp(4))
        })
        var rank = 0
        var last = ""
        b.leaders.take(if (open) LONG else SHORT).forEachIndexed { i, l ->
            // players level on goals share a place
            if (l.value != last) rank = i + 1
            last = l.value
            into.addView(row(lg, rank, l))
        }
        if (b.leaders.size > SHORT) {
            into.addView(dim(if (open) "show less" else "show more").apply {
                setPadding(dp(32), dp(10), dp(24), dp(12))
                setOnClickListener {
                    if (!opened.remove(key)) opened.add(key)
                    page.redraw()
                }
            })
        }
    }

    private fun row(lg: SportsPage.League, rank: Int, l: TeamData.Leader): View {
        val fav = l.teamId.isNotBlank() && page.isFollowed(lg, l.teamId)
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(5), 0, dp(5))
        row.addView(MatchCard.text(act, rank.toString(), 14f, false).apply {
            setTextColor(MainActivity.DIM_TEXT)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(10) })
        row.addView(
            TeamPage.face(act, page, lg, l.id, l.name, l.team, l.jersey, l.photo, MatchCard.hexColor(l.color)),
            LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) },
        )
        val mid = LinearLayout(act)
        mid.orientation = LinearLayout.VERTICAL
        mid.addView(MatchCard.text(act, l.name, 18f, true).apply { if (fav) setTextColor(NothingLook.textAccentOr(act.accent)) })
        val club = LinearLayout(act)
        club.gravity = Gravity.CENTER_VERTICAL
        l.logo?.let { url ->
            val crest = ImageView(act)
            crest.scaleType = ImageView.ScaleType.FIT_CENTER
            club.addView(crest, LinearLayout.LayoutParams(dp(14), dp(14)).apply { rightMargin = dp(6) })
            page.loadCrest(url, crest)
        }
        club.addView(MatchCard.text(act, l.team.lowercase(Locale.getDefault()), 13f, false).apply { setTextColor(MainActivity.DIM_TEXT) })
        mid.addView(club)
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(MatchCard.text(act, l.value, 20f, false).apply { setPadding(dp(8), 0, 0, 0) })
        if (l.teamId.isNotBlank()) {
            row.setOnClickListener { TeamPage.show(act, page, lg, SportsPage.Side(l.teamId, l.team, null, l.logo, false)) }
        }
        return row
    }

    private fun title(s: String) = TextView(act).apply {
        text = s.lowercase(Locale.getDefault())
        setTextColor(Color.WHITE)
        textSize = 24f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(24), 0, 0)
    }

    private fun dim(s: String) = TextView(act).apply {
        text = s
        setTextColor(MainActivity.DIM_TEXT)
        textSize = 15f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(6), 0, dp(4))
    }
}
