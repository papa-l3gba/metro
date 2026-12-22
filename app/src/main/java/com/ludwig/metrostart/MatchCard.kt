package com.ludwig.metrostart

import android.app.Dialog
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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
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
        /** "Forward", "Goalkeeper"… */
        val posName: String,
        /** This match: (label, value) of everything ESPN counted for the player that isn't zero. */
        val stats: List<Pair<String, String>>,
        val subMinute: String,
        val subIn: Boolean,
    )

    /** Each team's shirt colour from ESPN (by the team name the card uses), for numbers without a face. */
    private val kits = java.util.concurrent.ConcurrentHashMap<String, Int>()

    internal fun hexColor(s: String?): Int? {
        val h = s?.trim()?.removePrefix("#").orEmpty()
        if (h.length != 6) return null
        return h.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() }
    }

    /** Shirt number on the team's colour, in black or white, whichever reads better. */
    private fun styleNumber(num: TextView, team: String) {
        paintNumber(num, kits[team] ?: 0xFF1F3D2A.toInt())
    }

    internal fun paintNumber(num: TextView, bg: Int) {
        val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255
        num.setTextColor(if (lum > 0.6) Color.BLACK else Color.WHITE)
        num.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bg)
            if (lum > 0.85) setStroke((1.5f * num.resources.displayMetrics.density).toInt(), 0x33000000)
        }
    }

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
        val referee: String?,
        val attendance: Int,
        /** Last five results per side: home first. */
        val homeForm: List<Form>,
        val awayForm: List<Form>,
    )

    private class Form(val result: String, val opponent: String, val score: String, val home: Boolean)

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
        underStatusBar(act, scroll)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(16), dp(22), dp(28))
        scroll.addView(col)

        col.addView(text(act, m.league.name.uppercase(Locale.getDefault()), 14f, false).also { it.alpha = 0.7f })

        // the score block: crest, name, score per team, the minute or time under it
        val homeScore = scoreLine(act, page, m.league, m.home, m.state)
        val awayScore = scoreLine(act, page, m.league, m.away, m.state)
        val scoreBox = LinearLayout(act)
        scoreBox.orientation = LinearLayout.VERTICAL
        page.tint(m.home, m.away, 0.95f)?.let {
            scoreBox.background = it
            scoreBox.setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        scoreBox.addView(homeScore.first)
        scoreBox.addView(awayScore.first)
        col.addView(scoreBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val state = text(act, stateText(act, m.state, m.detail, m.clock, m.start), 18f, false)
        state.setPadding(0, dp(8), 0, 0)
        state.setTextColor(if (m.state == "in") NothingLook.textAccentOr(act.accent) else MainActivity.DIM_TEXT)
        col.addView(state)

        val body = LinearLayout(act)
        body.orientation = LinearLayout.VERTICAL
        col.addView(body)
        val status = text(act, "loading…", 16f, true)
        status.setTextColor(MainActivity.DIM_TEXT)
        status.setPadding(0, dp(20), 0, 0)
        body.addView(status)

        m.link?.let { link ->
            val espn = text(act, "open on espn", 18f, false)
            espn.setTextColor(NothingLook.textAccentOr(act.accent))
            espn.setPadding(0, dp(26), 0, dp(6))
            espn.setOnClickListener { page.browse(link, null) }
            col.addView(espn)
        }
        val google = text(act, "search on google", 18f, false)
        google.setTextColor(NothingLook.textAccentOr(act.accent))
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
                            state.setTextColor(if (st == "in") NothingLook.textAccentOr(act.accent) else MainActivity.DIM_TEXT)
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
                val isAway = c.optString("homeAway") == "away"
                if (isAway) aws = sc else hs = sc
                val tm = c.optJSONObject("team")
                (hexColor(tm?.optString("color")) ?: hexColor(tm?.optString("alternateColor")))?.let {
                    kits[if (isAway) m.away.name else m.home.name] = it
                }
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
            if (helper != null) {
                val evAssists = events.count { it.home == e.home && it.extra == "assist $helper" }
                all.firstOrNull { it.name == helper }?.let { if (it.assists < evAssists) it.assists = evAssists }
            }
        }
        return Info(
            type?.optString("state")?.takeIf { it.isNotBlank() },
            type?.optString("shortDetail")?.takeIf { it.isNotBlank() },
            comp?.optJSONObject("status")?.optString("displayClock")?.takeIf { it.isNotBlank() },
            hs, aws, venue, events, home, away, stats(root, m),
            root.optJSONObject("gameInfo")?.optJSONArray("officials")?.optJSONObject(0)
                ?.let { it.optString("displayName").ifBlank { it.optString("fullName") } }?.takeIf { it.isNotBlank() },
            root.optJSONObject("gameInfo")?.optInt("attendance", 0) ?: 0,
            form(root, m.home.id), form(root, m.away.id),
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
            var assists = 0
            var yellow = false
            var red = false
            var subMinute = ""
            val plays = p.optJSONArray("plays")
            if (plays != null) {
                for (k in 0 until plays.length()) {
                    val pl = plays.optJSONObject(k) ?: continue
                    val min = pl.optJSONObject("clock")?.optString("displayValue").orEmpty()
                    // didScore/didAssist are this player's own; scoringPlay is also set on the assist
                    if (pl.optBoolean("didScore")) goals++
                    if (pl.optBoolean("didAssist")) assists++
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
                marks, goals, assists, yellow, red, subOut && starter,
                p.optJSONObject("position")?.optString("displayName").orEmpty(),
                playerStats(p.optJSONArray("stats")), subMinute, subIn && !starter,
            )
            if (starter) starters.add(pl) else if (subIn) bench.add(pl)
        }
        if (starters.isEmpty()) return null
        return Lineup(r.optString("formation").takeIf { it.isNotBlank() }, starters.sortedBy { it.order }, bench)
    }

    private fun playerStats(arr: JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val st = arr.optJSONObject(i) ?: continue
            val n = st.optString("name")
            if (n == "appearances" || n == "subIns") continue
            val v = st.optString("displayValue")
            if (v.isBlank() || v == "0" || v == "0.0" || v == "-") continue
            val label = st.optString("displayName").ifBlank { st.optString("shortDisplayName") }.ifBlank { n }
            out.add(label.lowercase(Locale.getDefault()) to v)
        }
        return out
    }

    private fun form(root: JSONObject, teamId: String): List<Form> {
        val arr = root.optJSONArray("lastFiveGames") ?: return emptyList()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            if (t.optJSONObject("team")?.optString("id") != teamId) continue
            val evs = t.optJSONArray("events") ?: return emptyList()
            val out = ArrayList<Form>()
            for (k in 0 until evs.length()) {
                val e = evs.optJSONObject(k) ?: continue
                val r = e.optString("gameResult").uppercase(Locale.ROOT).take(1)
                if (r.isBlank()) continue
                val opp = e.optJSONObject("opponent")
                out.add(
                    Form(
                        r,
                        opp?.optString("displayName").orEmpty().ifBlank { opp?.optString("abbreviation").orEmpty() },
                        e.optString("score"),
                        e.optString("atVs") != "@",
                    ),
                )
            }
            return out
        }
        return emptyList()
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
            val tm = t.optJSONObject("team")
            (hexColor(tm?.optString("color")) ?: hexColor(tm?.optString("alternateColor")))?.let {
                kits.putIfAbsent(if (isAway) m.away.name else m.home.name, it)
            }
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
            for ((label, hv, av) in info.stats) body.addView(statBar(act, label, hv, av))
        }

        if (info.homeForm.isNotEmpty() || info.awayForm.isNotEmpty()) {
            any = true
            body.addView(section(act, "form"))
            body.addView(formRow(act, m.home.name, info.homeForm))
            body.addView(formRow(act, m.away.name, info.awayForm))
        }

        val facts = ArrayList<Pair<String, String>>()
        info.venue?.let { facts.add("stadium" to it) }
        info.referee?.let { facts.add("referee" to it) }
        if (info.attendance > 0) facts.add("crowd" to String.format(Locale.getDefault(), "%,d", info.attendance))
        if (facts.isNotEmpty()) {
            body.addView(section(act, "match info"))
            for ((k, v) in facts) {
                val row = LinearLayout(act)
                row.setPadding(0, dp(4), 0, dp(4))
                row.addView(text(act, k, 15f, true).also { it.setTextColor(MainActivity.DIM_TEXT) }, LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT))
                row.addView(text(act, v, 16f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
        min.setTextColor(NothingLook.textAccentOr(act.accent))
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
                it.setTextColor(NothingLook.textAccentOr(act.accent))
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
    private fun scoreLine(act: MainActivity, page: SportsPage, league: SportsPage.League, s: SportsPage.Side, state: String): Pair<View, TextView> {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(2))
        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(crest, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(12) })
        s.logo?.let { page.loadCrest(it, crest) }
        val name = text(act, s.name, 30f, true)
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // tap the club for its own page
        for (v in listOf(crest, name)) v.setOnClickListener { TeamPage.show(act, page, league, s) }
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

    internal fun section(act: MainActivity, s: String): TextView =
        text(act, s, 20f, true).also {
            it.setTextColor(NothingLook.textAccentOr(act.accent))
            it.setPadding(0, (24 * act.density).toInt(), 0, (8 * act.density).toInt())
        }

    internal fun text(act: MainActivity, s: String, size: Float, light: Boolean) = TextView(act).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create(if (light) "sans-serif-light" else "sans-serif", Typeface.NORMAL)
    }

    /** A stat with both values and a split bar under it: home in the accent, away in white. */
    private fun statBar(act: MainActivity, label: String, hv: String, av: String): View {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(6), 0, dp(6))
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(text(act, hv, 18f, false), LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
        val mid = text(act, label, 15f, true)
        mid.gravity = Gravity.CENTER
        mid.setTextColor(MainActivity.DIM_TEXT)
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val r = text(act, av, 18f, false)
        r.gravity = Gravity.END
        row.addView(r, LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(row)
        val h = hv.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 0f
        val a = av.filter { it.isDigit() || it == '.' }.toFloatOrNull() ?: 0f
        if (h + a > 0f) {
            val bar = LinearLayout(act)
            bar.setPadding(0, dp(4), 0, 0)
            val left = View(act).apply { setBackgroundColor(NothingLook.accentOr(act.accent)) }
            val right = View(act).apply { setBackgroundColor(0xCCFFFFFF.toInt()) }
            bar.addView(left, LinearLayout.LayoutParams(0, dp(4), h).apply { rightMargin = dp(3) })
            bar.addView(right, LinearLayout.LayoutParams(0, dp(4), a))
            box.addView(bar)
        }
        return box
    }

    /** Team name, then its last results as W/D/L squares, oldest first; tap a square for the game. */
    private fun formRow(act: MainActivity, team: String, games: List<Form>): View {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))
        row.addView(text(act, team, 17f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        for (g in games) {
            val sq = TextView(act)
            sq.text = g.result
            sq.gravity = Gravity.CENTER
            sq.textSize = 13f
            sq.typeface = Typeface.DEFAULT_BOLD
            sq.setTextColor(Color.WHITE)
            sq.background = GradientDrawable().apply {
                cornerRadius = 3 * d
                setColor(
                    when (g.result) {
                        "W" -> 0xFF2E7D32.toInt()
                        "L" -> 0xFFC62828.toInt()
                        else -> 0xFF616161.toInt()
                    },
                )
            }
            sq.setOnClickListener {
                Toast.makeText(act, "${g.score} ${if (g.home) "vs" else "at"} ${g.opponent}", Toast.LENGTH_SHORT).show()
            }
            row.addView(sq, LinearLayout.LayoutParams(dp(24), dp(24)).apply { leftMargin = dp(4) })
        }
        return row
    }

    /** Tap a player on the pitch: the face, who they are, and what they did in this match. */
    private fun playerCard(act: MainActivity, p: Player, team: String) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        val scroll = ScrollView(act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        underStatusBar(act, scroll)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(20), dp(22), dp(28))
        scroll.addView(col)

        col.addView(text(act, team.uppercase(Locale.getDefault()), 14f, false).also { it.alpha = 0.7f })
        val face = FrameLayout(act)
        val num = TextView(act)
        num.text = p.jersey
        num.gravity = Gravity.CENTER
        num.textSize = 40f
        styleNumber(num, team)
        face.addView(num, FrameLayout.LayoutParams(dp(128), dp(128)))
        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFDADADA.toInt()) }
        img.clipToOutline = true
        img.visibility = View.INVISIBLE
        face.addView(img, FrameLayout.LayoutParams(dp(128), dp(128)))
        loadPhoto(act, p, team, img, num)
        col.addView(face, LinearLayout.LayoutParams(dp(128), dp(128)).apply { topMargin = dp(16); bottomMargin = dp(12) })

        col.addView(text(act, p.name, 34f, true).also { it.setSingleLine(false) })
        val who = listOf("#${p.jersey}".takeIf { p.jersey.isNotBlank() }, p.posName.lowercase(Locale.getDefault()).takeIf { it.isNotBlank() })
            .filterNotNull().joinToString(" · ")
        if (who.isNotBlank()) col.addView(text(act, who, 18f, true).also { it.setTextColor(MainActivity.DIM_TEXT) })

        val did = ArrayList<String>()
        if (p.goals > 0) did.add(if (p.goals == 1) "⚽ goal" else "⚽ ${p.goals} goals")
        if (p.assists > 0) did.add(if (p.assists == 1) "\uD83D\uDC5F assist" else "\uD83D\uDC5F ${p.assists} assists")
        if (p.red) did.add("\uD83D\uDFE5 red card") else if (p.yellow) did.add("\uD83D\uDFE8 yellow card")
        if (p.subOut) did.add("↓ off" + (if (p.subMinute.isNotBlank()) " ${p.subMinute}" else ""))
        if (p.subIn) did.add("↑ on" + (if (p.subMinute.isNotBlank()) " ${p.subMinute}" else ""))
        if (did.isNotEmpty()) {
            col.addView(section(act, "this match"))
            for (t in did) col.addView(text(act, t, 18f, true).also { it.setPadding(0, dp(3), 0, dp(3)) })
        }
        if (p.stats.isNotEmpty()) {
            col.addView(section(act, "stats"))
            for ((k, v) in p.stats) {
                val row = LinearLayout(act)
                row.setPadding(0, dp(5), 0, dp(5))
                row.addView(text(act, k, 17f, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(text(act, v, 18f, false))
                col.addView(row)
            }
        }
        val google = text(act, "search on google", 18f, false)
        google.setTextColor(NothingLook.textAccentOr(act.accent))
        google.setPadding(0, dp(26), 0, dp(10))
        google.setOnClickListener {
            act.startFrom(
                android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(p.name)))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                null, "no browser found",
            )
        }
        col.addView(google)

        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.show()
        CardMotion.rise(scroll)
    }

    /** Keeps a full-screen card's scrolling content below the status bar instead of sliding under it. */
    internal fun underStatusBar(act: MainActivity, scroll: ScrollView) {
        val id = act.resources.getIdentifier("status_bar_height", "dimen", "android")
        val top = if (id > 0) act.resources.getDimensionPixelSize(id) else (24 * act.density).toInt()
        scroll.setPadding(0, top, 0, 0)
        scroll.clipToPadding = true
    }

    // ------------------------------------------------------------------ the pitch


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
        for (line in hl) top.addView(pitchRow(act, line.reversed(), m.home.name))
        box.addView(top)
        // away: keeper at the bottom, attacking up
        val bottom = LinearLayout(act)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.background = PitchHalf(d, goalAtTop = false)
        bottom.setPadding(0, dp(4), 0, dp(8))
        for (line in al.reversed()) bottom.addView(pitchRow(act, line, m.away.name))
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

    private fun pitchRow(act: MainActivity, line: List<Player>, team: String): View {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER
        row.setPadding(0, (6 * act.density).toInt(), 0, (6 * act.density).toInt())
        for (p in line) row.addView(pitchPlayer(act, p, team), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** One player on the pitch: round photo (or shirt number), badges for goals, assists, cards, off; name under. */
    private fun pitchPlayer(act: MainActivity, p: Player, team: String): View {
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
        styleNumber(num, team)
        face.addView(num, FrameLayout.LayoutParams(ring, ring, Gravity.CENTER))
        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFDADADA.toInt()) }
        img.clipToOutline = true
        img.visibility = View.INVISIBLE
        face.addView(img, FrameLayout.LayoutParams(ring, ring, Gravity.CENTER))
        loadPhoto(act, p, team, img, num)
        cell.setOnClickListener { playerCard(act, p, team) }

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
                background = GradientDrawable().apply { cornerRadius = Corners.inner(d); setColor(0xFF1A1A1A.toInt()) }
            }, Gravity.BOTTOM or Gravity.END, ViewGroup.LayoutParams.WRAP_CONTENT, dp(18))
        }
        if (p.assists > 0) {
            badge(TextView(act).apply {
                text = if (p.assists > 1) "👟${p.assists}" else "👟"
                gravity = Gravity.CENTER
                textSize = 10f
                setPadding(dp(2), 0, dp(2), 0)
                background = GradientDrawable().apply { cornerRadius = Corners.inner(d); setColor(0xFF1A1A1A.toInt()) }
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

    /** The player's face from the first source that has one; players without one keep their shirt number. */
    private fun loadPhoto(act: MainActivity, p: Player, team: String, into: ImageView, num: TextView) {
        val key = p.id.ifBlank { p.name }
        into.tag = key
        PlayerPhotos.load(act, p.id, p.name, team) { bmp ->
            if (bmp != null && into.tag == key) {
                into.setImageBitmap(bmp)
                into.visibility = View.VISIBLE
                num.visibility = View.INVISIBLE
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
