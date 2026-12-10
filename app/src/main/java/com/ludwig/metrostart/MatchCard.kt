package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Tap a match on the sports page: the match itself, full screen like the forecast card.
 * Score and minute, then goals and cards, the line-ups side by side (with subs), and a few stats.
 * ESPN's public match summary, the same source as the scores. Live matches refresh while open.
 */
object MatchCard {

    private enum class Kind { GOAL, OWN_GOAL, PEN_GOAL, PEN_MISS, YELLOW, RED, SUB }

    private class Ev(val minute: String, val kind: Kind, val home: Boolean, val who: String, val extra: String?)

    private class Player(
        val id: String,
        val jersey: String,
        val name: String,
        /** "K. Mbappé" for the pitch. */
        val short: String,
        /** ESPN position code: G, LB, CD-L, DM, AM-R, CF… */
        val pos: String,
        val order: Int,
        val starter: Boolean,
        val marks: String,
        var goals: Int,
        var assists: Int,
        val yellow: Boolean,
        val red: Boolean,
        val subOut: Boolean,
    )

    private class Lineup(val formation: String?, val starters: List<Player>, val bench: List<Player>)

    private class Info(
        val state: String?,
        val detail: String?,
        val clock: String?,
        val homeScore: String?,
        val awayScore: String?,
        val venue: String?,
        val events: List<Ev>,
        val home: Lineup?,
        val away: Lineup?,
        val stats: List<Triple<String, String, String>>,
    )

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private const val LIVE_MS = 45_000L

    private val SOCCER_STATS = listOf(
        "possessionPct" to "possession",
        "totalShots" to "shots",
        "shotsOnTarget" to "on target",
        "wonCorners" to "corners",
        "foulsCommitted" to "fouls",
        "offsides" to "offsides",
        "saves" to "saves",
    )

    fun show(act: MainActivity, page: SportsPage, m: SportsPage.Match) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        val scroll = ScrollView(act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(36), dp(22), dp(28))
        scroll.addView(col)

        col.addView(text(act, m.league.name.uppercase(Locale.getDefault()), 14f, false).also { it.alpha = 0.7f })

        // the score block: crest, name, score per team, the minute or time under it
        val homeScore = scoreLine(act, page, m.home, m.state)
        val awayScore = scoreLine(act, page, m.away, m.state)
        col.addView(homeScore.first)
        col.addView(awayScore.first)
        val state = text(act, stateText(act, m.state, m.detail, m.clock, m.start), 18f, false)
        state.setPadding(0, dp(8), 0, 0)
        state.setTextColor(if (m.state == "in") act.accent else MainActivity.DIM_TEXT)
        col.addView(state)
        val venue = text(act, "", 14f, true)
        venue.setTextColor(MainActivity.DIM_TEXT)
        venue.visibility = View.GONE
        col.addView(venue)

        val body = LinearLayout(act)
        body.orientation = LinearLayout.VERTICAL
        col.addView(body)
        val status = text(act, "loading…", 16f, true)
        status.setTextColor(MainActivity.DIM_TEXT)
        status.setPadding(0, dp(20), 0, 0)
        body.addView(status)

        m.link?.let { link ->
            val espn = text(act, "open on espn", 18f, false)
            espn.setTextColor(act.accent)
            espn.setPadding(0, dp(26), 0, dp(6))
            espn.setOnClickListener { page.browse(link, null) }
            col.addView(espn)
        }
        val google = text(act, "search on google", 18f, false)
        google.setTextColor(act.accent)
        google.setPadding(0, dp(if (m.link == null) 26 else 6), 0, dp(10))
        google.setOnClickListener {
            page.browse("https://www.google.com/search?q=" + Uri.encode("${m.home.name} vs ${m.away.name}"), null)
        }
        col.addView(google)

        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.show()
        CardMotion.rise(scroll)

        val url = "https://site.api.espn.com/apis/site/v2/sports/${m.league.sport}/${m.league.slug}/summary?event=${m.id}"
        var live = m.state == "in"
        val refresh = object : Runnable {
            override fun run() {
                io.execute {
                    val info = runCatching { parse(JSONObject(page.fetch(url)), m) }.getOrNull()
                    main.post {
                        if (!dlg.isShowing) return@post
                        if (info == null) {
                            if (body.childCount <= 1) status.text = "couldn't load this match, tap to try again"
                            status.setOnClickListener { status.text = "loading…"; run() }
                        } else {
                            homeScore.second.text = info.homeScore ?: homeScore.second.text
                            awayScore.second.text = info.awayScore ?: awayScore.second.text
                            val st = info.state ?: m.state
                            state.text = stateText(act, st, info.detail ?: m.detail, info.clock ?: m.clock, m.start)
                            state.setTextColor(if (st == "in") act.accent else MainActivity.DIM_TEXT)
                            info.venue?.let { venue.text = it.lowercase(Locale.getDefault()); venue.visibility = View.VISIBLE }
                            fill(act, body, info, m)
                            live = st == "in"
                        }
                        if (live) main.postDelayed(this, LIVE_MS)
                    }
                }
            }
        }
        dlg.setOnDismissListener { main.removeCallbacks(refresh) }
        refresh.run()
    }

    // ------------------------------------------------------------------ data

    private fun parse(root: JSONObject, m: SportsPage.Match): Info {
        val comp = root.optJSONObject("header")?.optJSONArray("competitions")?.optJSONObject(0)
        val type = comp?.optJSONObject("status")?.optJSONObject("type")
        var hs: String? = null
        var aws: String? = null
        val cs = comp?.optJSONArray("competitors")
        if (cs != null) {
            for (i in 0 until cs.length()) {
                val c = cs.optJSONObject(i) ?: continue
                val sc = c.optString("score").takeIf { it.isNotBlank() }
                if (c.optString("homeAway") == "away") aws = sc else hs = sc
            }
        }
        val venue = root.optJSONObject("gameInfo")?.optJSONObject("venue")?.let { v ->
            val city = v.optJSONObject("address")?.optString("city").orEmpty()
            listOf(v.optString("fullName"), city).filter { it.isNotBlank() }.joinToString(", ")
        }?.takeIf { it.isNotBlank() }

        val events = root.optJSONArray("keyEvents")?.let { keyEvents(it, m) }?.takeIf { it.isNotEmpty() }
            ?: comp?.optJSONArray("details")?.let { details(it, m) }
            ?: emptyList()

        var home: Lineup? = null
        var away: Lineup? = null
        val rosters = root.optJSONArray("rosters")
        if (rosters != null) {
            for (i in 0 until rosters.length()) {
                val r = rosters.optJSONObject(i) ?: continue
                val l = lineup(r) ?: continue
                val isAway = r.optString("homeAway") == "away" || r.optJSONObject("team")?.optString("id") == m.away.id
                if (isAway) away = l else home = l
            }
        }
        // goals and assists from the match events onto the players (the pitch badges)
        for (e in events) {
            if (e.kind != Kind.GOAL && e.kind != Kind.PEN_GOAL) continue
            val side = if (e.home) home else away
            val all = side?.let { it.starters + it.bench } ?: continue
            val scorer = all.firstOrNull { it.name == e.who }
            val evGoals = events.count { (it.kind == Kind.GOAL || it.kind == Kind.PEN_GOAL) && it.home == e.home && it.who == e.who }
            if (scorer != null && scorer.goals < evGoals) scorer.goals = evGoals
            val ex = e.extra
            val helper = if (ex != null && ex.startsWith("assist ")) ex.removePrefix("assist ") else null
            if (helper != null) all.firstOrNull { it.name == helper }?.let { it.assists++ }
        }
        return Info(
            type?.optString("state")?.takeIf { it.isNotBlank() },
            type?.optString("shortDetail")?.takeIf { it.isNotBlank() },
            comp?.optJSONObject("status")?.optString("displayClock")?.takeIf { it.isNotBlank() },
            hs, aws, venue, events, home, away, stats(root, m),
        )
    }

    private fun keyEvents(arr: JSONArray, m: SportsPage.Match): List<Ev>? {
        val out = ArrayList<Ev>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val teamId = e.optJSONObject("team")?.optString("id") ?: continue
            if (teamId.isBlank()) continue
            val label = e.optJSONObject("type")?.optString("text").orEmpty().lowercase(Locale.ROOT)
            val kind = kindOf(label, e.optBoolean("scoringPlay", false)) ?: continue
            val names = names(e.optJSONArray("participants"), "athlete")
            val text = e.optString("text")
            var who = names.firstOrNull().orEmpty()
            var extra: String? = null
            when (kind) {
                Kind.SUB -> {
                    // "Substitution, Arsenal. Gabriel Martinelli replaces Leandro Trossard."
                    val r = Regex("""\.\s*(.+?) replaces (.+?)(?:\.|$)""").find(text)
                    if (r != null) {
                        who = r.groupValues[1].trim()
                        extra = "for " + r.groupValues[2].trim()
                    } else if (names.size >= 2) {
                        extra = "for " + names[1]
                    }
                }
                Kind.GOAL, Kind.PEN_GOAL -> if (names.size >= 2) extra = "assist " + names[1]
                else -> {}
            }
            if (who.isBlank()) who = e.optString("shortText")
            if (who.isBlank()) continue
            out.add(Ev(e.optJSONObject("clock")?.optString("displayValue").orEmpty(), kind, teamId != m.away.id, who, extra))
        }
        return out
    }

    /** Older answers only have the scoring and card list in the header. */
    private fun details(arr: JSONArray, m: SportsPage.Match): List<Ev> {
        val out = ArrayList<Ev>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val teamId = e.optJSONObject("team")?.optString("id") ?: continue
            val kind = when {
                e.optBoolean("ownGoal") -> Kind.OWN_GOAL
                e.optBoolean("penaltyKick") && e.optBoolean("scoringPlay") -> Kind.PEN_GOAL
                e.optBoolean("scoringPlay") -> Kind.GOAL
                e.optBoolean("redCard") -> Kind.RED
                e.optBoolean("yellowCard") -> Kind.YELLOW
                else -> kindOf(e.optJSONObject("type")?.optString("text").orEmpty().lowercase(Locale.ROOT), false)
            } ?: continue
            val who = names(e.optJSONArray("athletesInvolved"), null).firstOrNull() ?: continue
            out.add(Ev(e.optJSONObject("clock")?.optString("displayValue").orEmpty(), kind, teamId != m.away.id, who, null))
        }
        return out
    }

    private fun kindOf(label: String, scoring: Boolean): Kind? = when {
        label.contains("own goal") -> Kind.OWN_GOAL
        label.contains("penalty") && (label.contains("missed") || label.contains("saved")) -> Kind.PEN_MISS
        label.contains("penalty") && (scoring || label.contains("scored")) -> Kind.PEN_GOAL
        scoring || label.startsWith("goal") -> Kind.GOAL
        label.contains("red card") || label.contains("second yellow") -> Kind.RED
        label.contains("yellow") -> Kind.YELLOW
        label.contains("substitution") -> Kind.SUB
        else -> null
    }

    private fun names(arr: JSONArray?, key: String?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val a = if (key != null) o.optJSONObject(key) ?: continue else o
            val n = a.optString("displayName").ifBlank { a.optString("shortName") }
            if (n.isNotBlank()) out.add(n)
        }
        return out
    }

    private fun lineup(r: JSONObject): Lineup? {
        val arr = r.optJSONArray("roster") ?: return null
        val starters = ArrayList<Player>()
        val bench = ArrayList<Player>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val a = p.optJSONObject("athlete") ?: continue
            val name = a.optString("displayName").ifBlank { a.optString("shortName") }
            if (name.isBlank()) continue
            val starter = p.optBoolean("starter", false)
            val subIn = didSub(p, "subbedIn")
            val subOut = didSub(p, "subbedOut")
            // goals, cards and the sub minute from the player's own plays
            var goals = 0
            var yellow = false
            var red = false
            var subMinute = ""
            val plays = p.optJSONArray("plays")
            if (plays != null) {
                for (k in 0 until plays.length()) {
                    val pl = plays.optJSONObject(k) ?: continue
                    val min = pl.optJSONObject("clock")?.optString("displayValue").orEmpty()
                    if (pl.optBoolean("didScore") || (pl.optBoolean("scoringPlay") && !pl.optBoolean("substitution"))) goals++
                    if (pl.optBoolean("redCard")) red = true
                    else if (pl.optBoolean("yellowCard")) yellow = true
                    if (pl.optBoolean("substitution") && min.isNotBlank()) subMinute = min
                }
            }
            var marks = ""
            repeat(goals) { marks += " ⚽" }
            if (red) marks += " \uD83D\uDFE5" else if (yellow) marks += " \uD83D\uDFE8"
            if (subOut && starter) marks += " ↓" + subMinute
            if (subIn && !starter) marks += " ↑" + subMinute
            val order = p.optString("formationPlace").toIntOrNull() ?: (100 + i)
            val pos = p.optJSONObject("position")?.optString("abbreviation").orEmpty().uppercase(Locale.ROOT)
            val pl = Player(
                a.optString("id"), p.optString("jersey"), name, shortName(a, name), pos, order, starter,
                marks, goals, 0, yellow, red, subOut && starter,
            )
            if (starter) starters.add(pl) else if (subIn) bench.add(pl)
        }
        if (starters.isEmpty()) return null
        return Lineup(r.optString("formation").takeIf { it.isNotBlank() }, starters.sortedBy { it.order }, bench)
    }

    /** "Kylian Mbappé" -> "K. Mbappé"; one-word names stay as they are. */
    private fun shortName(a: JSONObject, full: String): String {
        a.optString("shortName").takeIf { it.isNotBlank() }?.let { return it }
        val parts = full.trim().split(Regex("\\s+"))
        if (parts.size < 2) return full
        return parts.first().take(1) + ". " + parts.drop(1).joinToString(" ")
    }

    /** ESPN writes this as true/false or as an object with "didSub". */
    private fun didSub(p: JSONObject, key: String): Boolean =
        p.optJSONObject(key)?.optBoolean("didSub", false) ?: p.optBoolean(key, false)

    private fun stats(root: JSONObject, m: SportsPage.Match): List<Triple<String, String, String>> {
        val teams = root.optJSONObject("boxscore")?.optJSONArray("teams") ?: return emptyList()
        var h: JSONArray? = null
        var a: JSONArray? = null
        for (i in 0 until teams.length()) {
            val t = teams.optJSONObject(i) ?: continue
            val isAway = t.optString("homeAway") == "away" || t.optJSONObject("team")?.optString("id") == m.away.id
            if (isAway) a = t.optJSONArray("statistics") else h = t.optJSONArray("statistics")
        }
        val hs = statMap(h ?: return emptyList())
        val ass = statMap(a ?: return emptyList())
        val out = ArrayList<Triple<String, String, String>>()
        if (m.league.sport == "soccer") {
            for ((key, label) in SOCCER_STATS) {
                val hv = hs[key]?.second ?: continue
                val av = ass[key]?.second ?: continue
                out.add(Triple(label, if (key == "possessionPct") "$hv%" else hv, if (key == "possessionPct") "$av%" else av))
            }
        } else {
            for ((key, v) in hs) {
                val av = ass[key]?.second ?: continue
                out.add(Triple(v.first, v.second, av))
                if (out.size >= 10) break
            }
        }
        return out
    }

    /** name -> (label, value), in ESPN's order. */
    private fun statMap(arr: JSONArray): LinkedHashMap<String, Pair<String, String>> {
        val out = LinkedHashMap<String, Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val v = s.optString("displayValue")
            if (v.isBlank()) continue
            out[s.optString("name")] = s.optString("label").ifBlank { s.optString("name") }.lowercase(Locale.getDefault()) to v
        }
        return out
    }

    // ------------------------------------------------------------------ drawing

    private fun fill(act: MainActivity, body: LinearLayout, info: Info, m: SportsPage.Match) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        body.removeAllViews()
        var any = false

        val shown = info.events.filter { it.kind != Kind.SUB }
        val subs = info.events.filter { it.kind == Kind.SUB }
        if (shown.isNotEmpty()) {
            any = true
            body.addView(section(act, "goals & cards"))
            for (e in shown) body.addView(eventRow(act, e, m))
        }

        val h = info.home
        val a = info.away
        if (h != null || a != null) {
            any = true
            body.addView(section(act, "line-ups"))
            // both teams on one pitch, like Google's match card; the plain lists when that can't be drawn
            val pitchView = if (h != null && a != null) pitch(act, h, a, m) else null
            if (pitchView != null && h != null && a != null) {
                body.addView(pitchView)
                if (h.bench.isNotEmpty() || a.bench.isNotEmpty()) {
                    body.addView(section(act, "came on"))
                    val cols = LinearLayout(act)
                    cols.addView(benchCol(act, h), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
                    cols.addView(benchCol(act, a), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    body.addView(cols)
                }
            } else {
                val cols = LinearLayout(act)
                cols.addView(lineupCol(act, m.home.name, h), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
                cols.addView(lineupCol(act, m.away.name, a), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                body.addView(cols)
            }
        }

        if (subs.isNotEmpty()) {
            any = true
            body.addView(section(act, "substitutions"))
            for (e in subs) body.addView(eventRow(act, e, m))
        }

        if (info.stats.isNotEmpty()) {
            any = true
            body.addView(section(act, "stats"))
            for ((label, hv, av) in info.stats) {
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(0, dp(5), 0, dp(5))
                row.addView(text(act, hv, 18f, false), LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
                val mid = text(act, label, 15f, true)
                mid.gravity = Gravity.CENTER
                mid.setTextColor(MainActivity.DIM_TEXT)
                row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val r = text(act, av, 18f, false)
                r.gravity = Gravity.END
                row.addView(r, LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
                body.addView(row)
            }
        }

        if (!any) {
            val msg = when (info.state ?: m.state) {
                "pre" -> if (m.league.sport == "soccer") "line-ups show up about an hour before kick-off" else "details show up once the game starts"
                else -> "no details for this match"
            }
            val t = text(act, msg, 16f, true)
            t.setTextColor(MainActivity.DIM_TEXT)
            t.setSingleLine(false)
            t.setPadding(0, dp(20), 0, 0)
            body.addView(t)
        }
    }

    private fun eventRow(act: MainActivity, e: Ev, m: SportsPage.Match): View {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))
        val min = text(act, e.minute, 16f, false)
        min.setTextColor(act.accent)
        row.addView(min, LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT))

        val mark: View = when (e.kind) {
            Kind.YELLOW, Kind.RED -> View(act).apply {
                background = GradientDrawable().apply {
                    cornerRadius = 2 * d
                    setColor(if (e.kind == Kind.RED) 0xFFE53935.toInt() else 0xFFFDD835.toInt())
                }
            }
            Kind.SUB -> text(act, "⇄", 16f, false).apply { gravity = Gravity.CENTER; setTextColor(MainActivity.DIM_TEXT) }
            Kind.PEN_MISS -> text(act, "✕", 16f, false).apply { gravity = Gravity.CENTER; setTextColor(MainActivity.DIM_TEXT) }
            else -> text(act, "⚽", 15f, false).apply { gravity = Gravity.CENTER }
        }
        val card = e.kind == Kind.YELLOW || e.kind == Kind.RED
        row.addView(
            mark,
            LinearLayout.LayoutParams(if (card) dp(11) else dp(22), if (card) dp(15) else ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { rightMargin = dp(if (card) 17 else 6) },
        )

        val mid = LinearLayout(act)
        mid.orientation = LinearLayout.VERTICAL
        val tag = when (e.kind) {
            Kind.OWN_GOAL -> " (own goal)"
            Kind.PEN_GOAL -> " (pen)"
            Kind.PEN_MISS -> " (missed pen)"
            else -> ""
        }
        mid.addView(text(act, e.who + tag, 18f, true))
        val sub = listOfNotNull(e.extra, (if (e.home) m.home.name else m.away.name).lowercase(Locale.getDefault()))
            .joinToString(" · ")
        mid.addView(text(act, sub, 13f, false).also { it.setTextColor(MainActivity.DIM_TEXT) })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun lineupCol(act: MainActivity, team: String, l: Lineup?): View {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val c = LinearLayout(act)
        c.orientation = LinearLayout.VERTICAL
        c.addView(text(act, team, 17f, false))
        c.addView(text(act, l?.formation ?: if (l == null) "not out yet" else "", 13f, false).also {
            it.setTextColor(MainActivity.DIM_TEXT)
            it.setPadding(0, 0, 0, dp(6))
        })
        if (l == null) return c
        for (p in l.starters) c.addView(player(act, p))
        if (l.bench.isNotEmpty()) {
            c.addView(text(act, "came on", 13f, false).also {
                it.setTextColor(act.accent)
                it.setPadding(0, dp(10), 0, dp(2))
            })
            for (p in l.bench) c.addView(player(act, p))
        }
        return c
    }

    private fun player(act: MainActivity, p: Player): View {
        val d = act.density
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, (3 * d).toInt(), 0, (3 * d).toInt())
        val n = text(act, p.jersey, 13f, false)
        n.setTextColor(MainActivity.DIM_TEXT)
        row.addView(n, LinearLayout.LayoutParams((24 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(text(act, p.name, 15f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (p.marks.isNotBlank()) {
            val mk = text(act, p.marks.trim(), 12f, false)
            mk.setTextColor(MainActivity.DIM_TEXT)
            mk.setPadding((4 * d).toInt(), 0, 0, 0)
            row.addView(mk)
        }
        return row
    }

    /** One team in the score block: crest, name, score. Returns the row and its score view. */
    private fun scoreLine(act: MainActivity, page: SportsPage, s: SportsPage.Side, state: String): Pair<View, TextView> {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(2))
        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(crest, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(12) })
        s.logo?.let { page.loadCrest(it, crest) }
        row.addView(text(act, s.name, 30f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sc = text(act, if (state == "pre") "" else s.score.orEmpty(), 36f, false)
        sc.gravity = Gravity.END
        sc.minWidth = dp(36)
        row.addView(sc)
        return row to sc
    }

    private fun stateText(act: MainActivity, state: String, detail: String, clock: String, start: Long): String {
        val det = detail.lowercase(Locale.getDefault())
        return when (state) {
            "in" -> when {
                det.contains("half") || det == "ht" -> "half time"
                clock.isNotBlank() -> "live · $clock"
                det.isNotBlank() -> "live · $det"
                else -> "live"
            }
            "post" -> if (det.isBlank() || det == "ft") "final" else det
            else -> {
                val day = DateFormat.getMediumDateFormat(act).format(Date(start))
                "$day, ${DateFormat.getTimeFormat(act).format(Date(start))}"
            }
        }
    }

    private fun section(act: MainActivity, s: String): TextView =
        text(act, s, 20f, true).also {
            it.setTextColor(act.accent)
            it.setPadding(0, (24 * act.density).toInt(), 0, (8 * act.density).toInt())
        }

    private fun text(act: MainActivity, s: String, size: Float, light: Boolean) = TextView(act).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create(if (light) "sans-serif-light" else "sans-serif", Typeface.NORMAL)
    }

    // ------------------------------------------------------------------ the pitch

    private val photos = LruCache<String, Bitmap>(60)
    private val missing = HashSet<String>()
    private val photoIo = Executors.newFixedThreadPool(4)

    /** Which line of the team a position code belongs to: keeper 0 up to forwards 5. */
    private fun lineOf(pos: String): Int = when {
        pos == "G" || pos == "GK" -> 0
        pos.startsWith("CD") || pos.startsWith("CB") || pos == "D" || pos.startsWith("D-") ||
            pos == "SW" || pos.endsWith("B") -> 1
        pos.startsWith("DM") || pos == "CDM" -> 2
        pos.startsWith("AM") || pos == "CAM" -> 4
        pos.startsWith("CF") || pos.startsWith("F") || pos == "ST" || pos == "S" ||
            pos == "LW" || pos == "RW" || pos == "W" -> 5
        else -> 3
    }

    /** Left 0, middle 1, right 2, from the team's own view. */
    private fun sideOf(pos: String): Int = when {
        pos.endsWith("-L") || (pos.startsWith("L") && pos.length > 1) -> 0
        pos.endsWith("-R") || (pos.startsWith("R") && pos.length > 1) -> 2
        else -> 1
    }

    /** The starters in lines, keeper first, each line left to right; null when it doesn't add up to a team. */
    private fun lines(l: Lineup): List<List<Player>>? {
        if (l.starters.size != 11) return null
        val keeper = l.starters.firstOrNull { lineOf(it.pos) == 0 } ?: l.starters.minByOrNull { it.order } ?: return null
        val rest = l.starters.filter { it !== keeper }
        val known = rest.count { it.pos.isNotBlank() } == rest.size
        val counts = l.formation?.split("-")?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.sum() == 10 && it.all { n -> n > 0 } }
        val sorted = if (known) rest.sortedWith(compareBy({ lineOf(it.pos) }, { it.order })) else rest.sortedBy { it.order }
        val out = ArrayList<List<Player>>()
        out.add(listOf(keeper))
        if (counts != null) {
            var i = 0
            for (n in counts) {
                out.add(sorted.subList(i, i + n).sortedBy { sideOf(it.pos) })
                i += n
            }
        } else if (known) {
            sorted.groupBy { lineOf(it.pos) }.toSortedMap().values.forEach { line -> out.add(line.sortedBy { sideOf(it.pos) }) }
        } else {
            return null
        }
        return out
    }

    private fun pitch(act: MainActivity, h: Lineup, a: Lineup, m: SportsPage.Match): View? {
        val hl = lines(h) ?: return null
        val al = lines(a) ?: return null
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.addView(teamHead(act, m.home.name, h.formation))
        // home: keeper at the top, attacking down, so its left is on our right
        val top = LinearLayout(act)
        top.orientation = LinearLayout.VERTICAL
        top.background = PitchHalf(d, goalAtTop = true)
        top.setPadding(0, dp(8), 0, dp(4))
        for (line in hl) top.addView(pitchRow(act, line.reversed()))
        box.addView(top)
        // away: keeper at the bottom, attacking up
        val bottom = LinearLayout(act)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.background = PitchHalf(d, goalAtTop = false)
        bottom.setPadding(0, dp(4), 0, dp(8))
        for (line in al.reversed()) bottom.addView(pitchRow(act, line))
        box.addView(bottom)
        box.addView(teamHead(act, m.away.name, a.formation))
        return box
    }

    private fun teamHead(act: MainActivity, team: String, formation: String?): View {
        val d = act.density
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
        row.addView(text(act, team, 17f, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        formation?.let { row.addView(text(act, it, 15f, true).also { t -> t.setTextColor(MainActivity.DIM_TEXT) }) }
        return row
    }

    private fun pitchRow(act: MainActivity, line: List<Player>): View {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER
        row.setPadding(0, (6 * act.density).toInt(), 0, (6 * act.density).toInt())
        for (p in line) row.addView(pitchPlayer(act, p), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** One player on the pitch: round photo (or shirt number), badges for goals, assists, cards, off; name under. */
    private fun pitchPlayer(act: MainActivity, p: Player): View {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val cell = LinearLayout(act)
        cell.orientation = LinearLayout.VERTICAL
        cell.gravity = Gravity.CENTER_HORIZONTAL

        val face = FrameLayout(act)
        val ring = dp(46)
        val num = TextView(act)
        num.text = p.jersey
        num.gravity = Gravity.CENTER
        num.textSize = 16f
        num.setTextColor(Color.WHITE)
        num.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1F3D2A.toInt()) }
        face.addView(num, FrameLayout.LayoutParams(ring, ring, Gravity.CENTER))
        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFDADADA.toInt()) }
        img.clipToOutline = true
        img.visibility = View.INVISIBLE
        face.addView(img, FrameLayout.LayoutParams(ring, ring, Gravity.CENTER))
        if (p.id.isNotBlank()) loadPhoto(p.id, img, num)

        fun badge(v: View, g: Int, w: Int, h: Int) = face.addView(v, FrameLayout.LayoutParams(w, h, g))
        if (p.subOut) {
            badge(TextView(act).apply {
                text = "↓"
                gravity = Gravity.CENTER
                textSize = 11f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFB71C1C.toInt()) }
            }, Gravity.TOP or Gravity.START, dp(18), dp(18))
        }
        if (p.red || p.yellow) {
            badge(View(act).apply {
                background = GradientDrawable().apply {
                    cornerRadius = 2 * d
                    setColor(if (p.red) 0xFFE53935.toInt() else 0xFFFDD835.toInt())
                }
            }, Gravity.TOP or Gravity.END, dp(11), dp(15))
        }
        if (p.goals > 0) {
            badge(TextView(act).apply {
                text = if (p.goals > 1) "⚽${p.goals}" else "⚽"
                gravity = Gravity.CENTER
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(dp(2), 0, dp(2), 0)
                background = GradientDrawable().apply { cornerRadius = 9 * d; setColor(0xFF1A1A1A.toInt()) }
            }, Gravity.BOTTOM or Gravity.END, ViewGroup.LayoutParams.WRAP_CONTENT, dp(18))
        }
        if (p.assists > 0) {
            badge(TextView(act).apply {
                text = if (p.assists > 1) "👟${p.assists}" else "👟"
                gravity = Gravity.CENTER
                textSize = 10f
                setPadding(dp(2), 0, dp(2), 0)
                background = GradientDrawable().apply { cornerRadius = 9 * d; setColor(0xFF1A1A1A.toInt()) }
            }, Gravity.BOTTOM or Gravity.START, ViewGroup.LayoutParams.WRAP_CONTENT, dp(18))
        }
        cell.addView(face, LinearLayout.LayoutParams(dp(64), dp(54)))

        val name = TextView(act)
        name.text = "${p.jersey} ${p.short}".trim()
        name.textSize = 12f
        name.setTextColor(Color.WHITE)
        name.setSingleLine(true)
        name.ellipsize = TextUtils.TruncateAt.END
        name.gravity = Gravity.CENTER
        name.setShadowLayer(3 * d, 0f, 1 * d, 0x99000000.toInt())
        name.setPadding(dp(2), dp(2), dp(2), 0)
        cell.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return cell
    }

    /** ESPN's player headshot; players without one keep their shirt number. */
    private fun loadPhoto(id: String, into: ImageView, num: TextView) {
        photos.get(id)?.let { bmp ->
            into.setImageBitmap(bmp)
            into.visibility = View.VISIBLE
            num.visibility = View.INVISIBLE
            return
        }
        if (id in missing) return
        into.tag = id
        photoIo.execute {
            val bmp = runCatching {
                val c = URL("https://a.espncdn.com/i/headshots/soccer/players/full/$id.png").openConnection() as HttpURLConnection
                c.connectTimeout = 8_000
                c.readTimeout = 10_000
                try {
                    if (c.responseCode != 200) null
                    else {
                        val bytes = c.inputStream.use { it.readBytes() }
                        val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    }
                } finally {
                    c.disconnect()
                }
            }.getOrNull()
            main.post {
                if (bmp == null) {
                    missing.add(id)
                    return@post
                }
                photos.put(id, bmp)
                if (into.tag == id) {
                    into.setImageBitmap(bmp)
                    into.visibility = View.VISIBLE
                    num.visibility = View.INVISIBLE
                }
            }
        }
    }

    private fun benchCol(act: MainActivity, l: Lineup): View {
        val c = LinearLayout(act)
        c.orientation = LinearLayout.VERTICAL
        for (p in l.bench) c.addView(player(act, p))
        return c
    }

    /** Half a football pitch: grass stripes, the box and six-yard box at the goal end, half the centre circle at the other. */
    private class PitchHalf(private val d: Float, private val goalAtTop: Boolean) : Drawable() {
        private val grass = Paint().apply { color = 0xFF3F7A50.toInt() }
        private val stripe = Paint().apply { color = 0xFF447F55.toInt() }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * d
            color = 0x88FFFFFF.toInt()
        }

        override fun draw(c: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            c.save()
            c.translate(b.left.toFloat(), b.top.toFloat())
            if (!goalAtTop) {
                // draw it as the top half, flipped
                c.scale(1f, -1f, w / 2f, h / 2f)
            }
            c.drawRect(0f, 0f, w, h, grass)
            val bands = 6
            val bh = h / bands
            for (i in 0 until bands step 2) c.drawRect(0f, i * bh, w, (i + 1) * bh, stripe)
            val m = line.strokeWidth / 2f
            // touch lines and goal line
            c.drawLine(m, 0f, m, h, line)
            c.drawLine(w - m, 0f, w - m, h, line)
            c.drawLine(0f, m, w, m, line)
            // penalty box and six-yard box
            val boxW = w * 0.59f
            val boxH = h * 0.26f
            c.drawRect((w - boxW) / 2f, m, (w + boxW) / 2f, boxH, line)
            val sixW = w * 0.27f
            val sixH = h * 0.09f
            c.drawRect((w - sixW) / 2f, m, (w + sixW) / 2f, sixH, line)
            // the arc on top of the box
            val r = w * 0.13f
            c.drawArc(w / 2f - r, boxH - r * 1.1f, w / 2f + r, boxH + r * 0.9f, 20f, 140f, false, line)
            // halfway line and half the centre circle
            c.drawLine(0f, h - m, w, h - m, line)
            c.drawArc(w / 2f - r, h - r, w / 2f + r, h + r, 180f, 180f, false, line)
            c.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
