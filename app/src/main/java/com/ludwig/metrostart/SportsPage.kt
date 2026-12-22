package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The page left of the calendar (swipe right twice from Start): sports, mostly football.
 * Live matches first, then today and the coming week, then the last few days' results,
 * for the leagues Ludwig picks. Long press a match to follow a team; "my teams" shows only
 * those. Data is ESPN's public scoreboard (no key, nothing baked into the APK). Times are the
 * phone's own time zone.
 */
@SuppressLint("ViewConstructor")
class SportsPage(private val act: MainActivity) : FrameLayout(act) {

    class League(val sport: String, val slug: String, val name: String)

    class Side(
        val id: String,
        val name: String,
        val score: String?,
        val logo: String?,
        val winner: Boolean,
        /** Club colours from ESPN ("a50044"), missing in some answers. */
        val color: String? = null,
        val alt: String? = null,
    )

    class Match(
        val id: String,
        val league: League,
        val start: Long,
        /** pre, in or post */
        val state: String,
        val detail: String,
        val clock: String,
        val home: Side,
        val away: Side,
        val link: String?,
        /** False while the league has only set the day of the game. */
        val timeSet: Boolean = true,
    )

    companion object {
        val LEAGUES = listOf(
            League("soccer", "esp.1", "LaLiga"),
            League("soccer", "eng.1", "Premier League"),
            League("soccer", "uefa.champions", "Champions League"),
            League("soccer", "uefa.europa", "Europa League"),
            League("soccer", "fra.1", "Ligue 1"),
            League("soccer", "ita.1", "Serie A"),
            League("soccer", "ger.1", "Bundesliga"),
            League("soccer", "por.1", "Liga Portugal"),
            League("soccer", "ned.1", "Eredivisie"),
            League("soccer", "usa.1", "MLS"),
            League("soccer", "mex.1", "Liga MX"),
            League("soccer", "esp.copa_del_rey", "Copa del Rey"),
            League("soccer", "eng.fa", "FA Cup"),
            League("soccer", "eng.league_cup", "Carabao Cup"),
            League("soccer", "esp.super_cup", "Supercopa de España"),
            League("soccer", "fra.coupe_de_france", "Coupe de France"),
            League("soccer", "ita.coppa_italia", "Coppa Italia"),
            League("soccer", "ger.dfb_pokal", "DFB-Pokal"),
            League("soccer", "uefa.europa.conf", "Conference League"),
            League("soccer", "uefa.super_cup", "UEFA Super Cup"),
            League("soccer", "fifa.intercontinental_cup", "Intercontinental Cup"),
            League("soccer", "fifa.cwc", "Club World Cup"),
            League("soccer", "club.friendly", "Club friendlies"),
            League("soccer", "concacaf.champions", "Concacaf Champions Cup"),
            League("soccer", "fifa.friendly", "International friendlies"),
            League("hockey", "nhl", "NHL"),
            League("basketball", "nba", "NBA"),
            League("football", "nfl", "NFL"),
            League("baseball", "mlb", "MLB"),
        )
        /**
         * The cups and European competitions a club of this league can play in. A favourite's
         * games in every competition always load, ticked or not (Real Madrid's Copa del Rey game was missing).
         */
        fun cupsFor(slug: String): List<String> {
            val europe = listOf("uefa.champions", "uefa.europa", "uefa.europa.conf", "uefa.super_cup")
            // every club can play these: friendlies, Club World Cup, Intercontinental Cup
            val world = listOf("club.friendly", "fifa.cwc", "fifa.intercontinental_cup")
            if (LEAGUES.none { it.slug == slug && it.sport == "soccer" }) return emptyList()
            return world + when (slug) {
                "esp.1" -> listOf("esp.copa_del_rey", "esp.super_cup") + europe
                "eng.1" -> listOf("eng.fa", "eng.league_cup") + europe
                "fra.1" -> listOf("fra.coupe_de_france") + europe
                "ita.1" -> listOf("ita.coppa_italia") + europe
                "ger.1" -> listOf("ger.dfb_pokal") + europe
                "por.1", "ned.1" -> europe
                "usa.1", "mex.1" -> listOf("concacaf.champions")
                // a club followed from a cup or European list: its country is unknown, so every cup
                else -> listOf("esp.copa_del_rey", "esp.super_cup", "eng.fa", "eng.league_cup", "fra.coupe_de_france", "ita.coppa_italia", "ger.dfb_pokal") + europe
            }
        }

        private const val DEFAULT_LEAGUES = "esp.1,eng.1,uefa.champions,fra.1,usa.1"
        private const val PREF_LEAGUES = "sportLeagues"
        /** Followed teams: "slug|teamId|name" joined by newlines. */
        private const val PREF_TEAMS = "sportTeams"
        private const val PREF_MINE = "sportMineOnly"
        /** Old int pivot pref (0 matches, 1 my teams, 2 table), read once to carry the choice over. */
        private const val PREF_TAB = "sportTab"
        /** Which pivot shows, by key: football, mine, table, a league slug (nhl…), ufc or boxing. */
        private const val PREF_TAB_KEY = "sportTabKey"
        private const val TAB_FOOTBALL = "football"
        private const val TAB_MINE = "mine"
        private const val TAB_TABLE = "table"
        private const val TAB_UFC = "ufc"
        private const val TAB_BOXING = "boxing"
        /** NHL always has its own pivot (Ludwig), picked in leagues or not. */
        private const val NHL = "nhl"
        /** NBA too, right after UFC (Ludwig). */
        private const val NBA = "nba"
        private val ALWAYS = listOf(NBA, NHL)
        private const val DAYS_BACK = 3L
        private const val DAYS_AHEAD = 7L
        /** Each tap on "earlier games" reaches this many more days back. */
        private const val OLDER_STEP = 14L
        private const val JUMP_KEEP = 0
        private const val JUMP_TOP = 1
        private const val JUMP_PAST = 2
        private const val LIVE_REFRESH_MS = 45_000L
        private const val IDLE_REFRESH_MS = 10 * 60_000L
        /** Clubs without a colour of their own: two greys that take white text. */
        private const val SILVER = 0xFF66727C.toInt()
        private const val SILVER_DARK = 0xFF3E474E.toInt()
        /** Height of one club's bar in the lists, in dp. */
        private const val BAR = 38
        private const val COBALT = 0xFF0047B8.toInt()
        /** Dark-background logos ESPN doesn't have; asked once. */
        private val noDark = HashSet<String>()
        private val crests = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount.coerceAtLeast(1)
        }

        /** Android asked for memory back: crests load again when shown. */
        @JvmStatic
        fun trim() = crests.evictAll()
    }

    private val d = act.density
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val io = Executors.newFixedThreadPool(5)
    private val main = Handler(Looper.getMainLooper())

    private var matches: List<Match> = emptyList()
    /** Older results loaded with "earlier games", kept across refreshes. */
    private var older: List<Match> = emptyList()
    /** How many days back the results reach now. */
    private var olderBack = DAYS_BACK
    private var olderLoading = false
    /** The "live now" or "today" header: a redraw keeps it where it was on screen. */
    private var anchor: View? = null
    /** The most recent past day's header, shown at the top right after "earlier games" is tapped. */
    private var pastAnchor: View? = null
    /** Past games stay hidden until "earlier games" is tapped (Ludwig: today on top). */
    private var showPast = false
    /** What the next draw does with the scroll: keep the place, go to the top, or show the past. */
    private var jump = JUMP_TOP
    private var loadedAt = 0L
    private var loading = false
    private var failed = false
    /** What went wrong on the last load, shown small under the status so problems can be reported. */
    @Volatile private var lastError: String? = null
    private var loadGen = 0
    /** The saved favourites text and what it says: asked for every row, so read once per change. */
    private var followedRead: Pair<String, List<Triple<String, String, String>>> = "" to emptyList()

    private val scroll = ScrollView(act)
    private val col = LinearLayout(act)
    /** The pivot names, rebuilt when the leagues change (one per sport: Ludwig wants them apart). */
    private val tabRow = LinearLayout(act)
    private val tabViews = LinkedHashMap<String, TextView>()
    private val fights = Fights(act, this)
    private val edit = TextView(act)
    private val tabScroll = TabScroll(act)
    internal val standings = Standings(act, this)
    private val scorers = TopScorers(act, this)
    private val myTeam = MyTeam(act, this, standings)
    /** The league table shown in place of the games, from the "table" button beside "earlier games". */
    private var showTable = false
    /** The same for the "top scorers" button; never on together with the table. */
    private var showScorers = false
    private val list = LinearLayout(act)
    private val status = TextView(act)
    private val sync = TextView(act)
    private var syncedAt = 0L
    private val addTeam = TextView(act)
    private val pinTeam = TextView(act)

    private val tick = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            if (!showing()) return
            val age = SystemClock.elapsedRealtime() - loadedAt
            val live = matches.any { it.state == "in" || starting(it) }
            if (age > if (live) LIVE_REFRESH_MS else IDLE_REFRESH_MS) load()
            else if (matches.any { starting(it) && it.start > System.currentTimeMillis() - age }) load() // kick-off since the last load
            else render() // a game whose time came moves to live now right away
            main.postDelayed(this, 15_000L)
        }
    }

    init {
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(12), dp(16), dp(40))

        val small = TextView(act)
        small.text = "SPORTS"
        small.setTextColor(MainActivity.DIM_TEXT)
        small.textSize = 14f
        // SPORTS on the left, "↻ updated 3:05 p.m." on the right: tap it to sync now
        val headRow = LinearLayout(act)
        headRow.gravity = Gravity.CENTER_VERTICAL
        headRow.addView(small, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sync.setTextColor(MainActivity.DIM_TEXT)
        sync.textSize = 14f
        sync.setPadding(dp(12), dp(6), 0, dp(6))
        sync.setOnClickListener { if (fightTab()) fights.load() else load() }
        headRow.addView(sync)
        col.addView(headRow)

        // Windows Phone pivot headers: the one showing is white, the other dim
        tabRow.gravity = Gravity.BOTTOM
        buildTabs()
        // the names scroll sideways when they don't all fit (Ludwig: "table" was cut off)
        tabScroll.addView(tabRow)
        col.addView(tabScroll)

        status.setTextColor(MainActivity.DIM_TEXT)
        status.textSize = 15f
        status.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        status.setPadding(0, dp(6), 0, 0)
        status.setOnClickListener { if (fightTab()) fights.load() else load() }
        col.addView(status)

        // on "my teams": pick a team straight from a league's list
        addTeam.text = "+ add favorites"
        addTeam.setTextColor(Color.WHITE)
        addTeam.textSize = 20f
        addTeam.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        addTeam.setPadding(0, dp(12), 0, dp(4))
        addTeam.setOnClickListener { chooseTeam() }
        col.addView(addTeam)
        pinTeam.text = "+ favorites tile on start"
        pinTeam.setTextColor(Color.WHITE)
        pinTeam.textSize = 20f
        pinTeam.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        pinTeam.setPadding(0, dp(4), 0, dp(4))
        pinTeam.setOnClickListener { SportTile.pinMenu(act) }
        col.addView(pinTeam)

        list.orientation = LinearLayout.VERTICAL
        col.addView(list)

        edit.text = "+ leagues"
        edit.setTextColor(Color.WHITE)
        edit.textSize = 18f
        edit.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        edit.setPadding(0, dp(18), 0, dp(8))
        edit.setOnClickListener { pickLeagues() }
        col.addView(edit)

        scroll.addView(col)
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        render()
    }

    private fun dp(v: Int) = (v * d).toInt()

    private fun showing() = act.resumed && act.page == -2

    /**
     * The pivots: football, boxing, UFC, then one per other sport (NHL always, NBA/NFL/MLB when
     * picked in leagues), then my teams and table.
     */
    private fun tabKeys(): List<String> {
        val on = chosenLeagues().map { it.slug }.toSet()
        val others = LEAGUES.filter { it.sport != "soccer" && it.slug !in ALWAYS && it.slug in on }.map { it.slug }
        // Ludwig's order: football first, then boxing, UFC, NBA, NHL
        // no separate table pivot: each tab has its own "table" button beside "earlier games" (Ludwig)
        // favorites first (Ludwig), then the sports
        return listOf(TAB_MINE, TAB_FOOTBALL, TAB_BOXING, TAB_UFC) + ALWAYS + others
    }

    private fun tabLabel(key: String) = when (key) {
        TAB_FOOTBALL -> "football"
        TAB_MINE -> "favorites"
        TAB_TABLE -> "table"
        else -> key.lowercase(Locale.ROOT)
    }

    private fun buildTabs() {
        val keys = tabKeys()
        if (keys == tabViews.keys.toList()) return
        tabRow.removeAllViews()
        tabViews.clear()
        for (k in keys) {
            val t = TextView(act)
            t.text = tabLabel(k)
            t.textSize = 30f
            t.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            t.setSingleLine(true)
            t.setPadding(0, 0, dp(18), 0)
            t.setOnClickListener { setTab(k) }
            tabRow.addView(t)
            tabViews[k] = t
        }
    }

    private fun tab(): String {
        val saved = act.sp.getString(PREF_TAB_KEY, null) ?: when (runCatching { act.sp.getInt(PREF_TAB, -1) }.getOrDefault(-1)) {
            1 -> TAB_MINE
            2 -> TAB_TABLE
            3 -> TAB_UFC
            else -> if (act.sp.getBoolean(PREF_MINE, false)) TAB_MINE else TAB_FOOTBALL
        }
        return if (saved in tabKeys()) saved else TAB_FOOTBALL
    }

    private fun mineOnly() = tab() == TAB_MINE

    private fun fightTab() = tab() == TAB_UFC || tab() == TAB_BOXING

    private fun setTab(t: String) {
        val was = tab()
        act.sp.edit().putString(PREF_TAB_KEY, t).putBoolean(PREF_MINE, t == TAB_MINE).apply()
        if (t != was) {
            showPast = false
            showTable = false
            showScorers = false
            fights.showPast = false
        }
        jump = JUMP_TOP
        render()
        tabScroll.reveal(tabViews[t])
        if (t == was) return
        val keys = tabKeys()
        list.alpha = 0f
        list.translationX = dp(if (keys.indexOf(t) > keys.indexOf(was)) 40 else -40).toFloat()
        list.animate().alpha(1f).translationX(0f).setDuration(220).start()
    }

    /** Redraws the page (the table calls this when a league's standings arrive). */
    internal fun redraw() = render()

    /** Called when the page comes into view and when Fenêtres comes back. */
    fun refresh() {
        showPast = false
        showTable = false
        showScorers = false
        fights.showPast = false
        jump = JUMP_TOP
        render()
        tabScroll.reveal(tabViews[tab()])
        if (SystemClock.elapsedRealtime() - loadedAt > 60_000L || matches.isEmpty()) load()
        main.removeCallbacks(tick)
        main.postDelayed(tick, 15_000L)
    }

    // ------------------------------------------------------------------ settings

    private fun chosenLeagues(): List<League> {
        val on = (act.sp.getString(PREF_LEAGUES, DEFAULT_LEAGUES) ?: DEFAULT_LEAGUES)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val followed = followed().map { it.first }.toSet()
        return LEAGUES.filter { it.slug in on || it.slug in followed }
    }

    /** (league slug, team id, team name) of every followed team. */
    internal fun followed(): List<Triple<String, String, String>> {
        val raw = act.sp.getString(PREF_TEAMS, "") ?: ""
        val (from, have) = followedRead
        if (from == raw) return have
        val teams = raw.split("\n").mapNotNull { line ->
            val p = line.split("|")
            if (p.size >= 3 && p[1].isNotEmpty()) Triple(p[0], p[1], p.drop(2).joinToString("|")) else null
        }
        followedRead = raw to teams
        return teams
    }

    /** ESPN gives a hockey and a basketball team the same id, so the sport has to match too. */
    private fun same(t: Triple<String, String, String>, league: League, teamId: String) =
        t.second == teamId && (t.first == league.slug || LEAGUES.any { it.slug == t.first && it.sport == league.sport })

    internal fun isFollowed(league: League, teamId: String) = followed().any { same(it, league, teamId) }

    private fun ours(m: Match) = isFollowed(m.league, m.home.id) || isFollowed(m.league, m.away.id)

    internal fun toggleFollow(league: League, side: Side) {
        val now = followed()
        val next = if (now.any { same(it, league, side.id) }) {
            now.filter { !same(it, league, side.id) }
        } else {
            now + Triple(league.slug, side.id, side.name)
        }
        act.sp.edit().putString(PREF_TEAMS, next.joinToString("\n") { "${it.first}|${it.second}|${it.third}" }).apply()
        render()
    }

    private fun pickLeagues() {
        val on = (act.sp.getString(PREF_LEAGUES, DEFAULT_LEAGUES) ?: DEFAULT_LEAGUES)
            .split(",").filter { it.isNotBlank() }.toMutableSet()
        val labels = ArrayList<String>()
        val acts = ArrayList<Runnable>()
        for (lg in LEAGUES) {
            labels.add((if (lg.slug in on) "✓ " else "    ") + lg.name)
            acts.add(Runnable {
                if (!on.remove(lg.slug)) on.add(lg.slug)
                act.sp.edit().putString(PREF_LEAGUES, LEAGUES.filter { it.slug in on }.joinToString(",") { it.slug }).apply()
                older = emptyList()
                olderBack = DAYS_BACK
                load()
                pickLeagues() // stays open so several can be ticked
            })
        }
        val teams = followed()
        if (teams.isNotEmpty()) {
            labels.add("stop following a team")
            acts.add(Runnable { unfollowMenu() })
        }
        act.showMenu("leagues", labels, acts, -1)
    }

    /** The full-screen Windows Phone style team chooser; the games reload when it closes. */
    internal fun chooseTeam() = TeamPicker.show(act, this) { load() }

    /** The fights feed, for choosing favourite fighters. */
    internal val fightFeed: Fights get() = fights

    private fun unfollowMenu() {
        val teams = followed()
        val labels = teams.map { "★ ${it.third}" }
        val acts = teams.map { t ->
            Runnable {
                act.sp.edit().putString(
                    PREF_TEAMS,
                    teams.filter { it != t }.joinToString("\n") { "${it.first}|${it.second}|${it.third}" },
                ).apply()
                render()
            }
        }
        act.showMenu("favorites", labels, acts, -1)
    }

    // ------------------------------------------------------------------ data

    /** Cups and European games of favourite clubs, loaded even when not ticked (shown only for those clubs). */
    private fun favCups(): List<League> {
        // favourites' cups, plus the cups and European games of every ticked league (all games show)
        val ticked = chosenLeagues().filter { it.sport == "soccer" }.map { it.slug }
        val slugs = (followed().map { it.first } + ticked).flatMap { cupsFor(it) }.toSet()
        return LEAGUES.filter { it.slug in slugs }
    }

    /** What gets loaded: the picked leagues, the favourites' cups, plus the NHL for its own pivot. */
    private fun loadLeagues(): List<League> {
        val on = chosenLeagues()
        val extra = (favCups() + LEAGUES.filter { it.slug in ALWAYS }).filter { e -> on.none { it.slug == e.slug } }
        return on + extra.distinctBy { it.slug }
    }

    private fun load() {
        val leagues = loadLeagues()
        val gen = ++loadGen
        loading = true
        failed = false
        render()
        if (leagues.isEmpty()) {
            loading = false
            matches = emptyList()
            render()
            return
        }
        val fmt = DateTimeFormatter.BASIC_ISO_DATE
        val today = LocalDate.now()
        val days = (-DAYS_BACK..DAYS_AHEAD).map { today.plusDays(it).format(fmt) }
        lastError = null
        Espn.staleHits.set(0)
        val results = arrayOfNulls<List<Match>>(leagues.size)
        var left = leagues.size
        var anyOk = false
        leagues.forEachIndexed { i, lg ->
            io.execute {
                val got = runCatching { fetchAll(lg, days) }
                    .onFailure { lastError = errorLine(lg, it) }
                    .getOrNull()
                main.post {
                    if (gen != loadGen) return@post
                    results[i] = got
                    if (got != null) anyOk = true
                    left--
                    if (left == 0) {
                        loading = false
                        // saved games shown because ESPN refused: show them, with a small "couldn't update"
                        failed = !anyOk || Espn.staleHits.get() > 0
                        if (anyOk) {
                            // the same game can come from two answers: keep the most advanced state (live over not started)
                            matches = results.filterNotNull().flatten()
                                .groupBy { it.id }.values
                                .map { same -> same.maxByOrNull { rank(it.state) } ?: same.first() }
                                .sortedBy { it.start }
                            loadedAt = SystemClock.elapsedRealtime()
                            syncedAt = System.currentTimeMillis()
                            warmFaces()
                        }
                        render()
                    }
                }
            }
        }
    }

    internal fun fetch(url: String): String = get(url)

    /** A short line that says what went wrong, in words. */
    private fun errorLine(lg: League, t: Throwable): String {
        val code = (t as? Espn.HttpError)?.code
        return when {
            code == 403 || code == 429 -> "ESPN is refusing requests for a few minutes (http $code)"
            code != null -> "${lg.name}: ESPN answered http $code"
            t is java.io.IOException -> "no connection to ESPN"
            else -> "${lg.name}: ${t.javaClass.simpleName} ${t.message.orEmpty()}".take(140)
        }
    }

    /**
     * Gets the faces of the teams you will most likely open ready in the background: your teams,
     * their opponents today, and every team playing right now (football only).
     */
    private fun warmFaces() {
        val today = LocalDate.now()
        val teams = LinkedHashSet<Pair<String, String>>()
        for ((slug, id, _) in followed()) if (LEAGUES.any { it.slug == slug && it.sport == "soccer" }) teams.add(slug to id)
        for (m in matches) {
            if (m.league.sport != "soccer") continue
            val soon = m.state == "in" || starting(m) || day(m) == today
            val mine = ours(m)
            if (mine && (soon || m.state == "post" && !day(m).isBefore(today.minusDays(1))) || m.state == "in") {
                teams.add(m.league.slug to m.home.id)
                teams.add(m.league.slug to m.away.id)
            }
        }
        PlayerPhotos.warmTeams(act, teams.take(8))
    }

    private fun get(url: String): String = Espn.get(act, url)

    /**
     * How old a saved answer for a past day may be: only answers saved after that day was over
     * (plus 8 hours for late games and time zones) are final, so a game saved while live is asked again.
     */
    private fun settled(day: String): Long {
        val end = runCatching {
            LocalDate.parse(day, DateTimeFormatter.BASIC_ISO_DATE).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        }.getOrNull() ?: return 0L
        return (System.currentTimeMillis() - (end + 8 * 3_600_000L)).coerceAtLeast(0L)
    }

    /** ESPN refused a date range once this run: don't spend a request per league asking again. */
    @Volatile private var rangesRefused = false

    /**
     * The whole week in one call when ESPN takes a date range; when it refuses one (it answers
     * 400 for ranges on some leagues), day by day. Plus the plain scoreboard, which always
     * has what is live right now.
     */
    private fun fetchAll(lg: League, days: List<String>): List<Match> {
        val base = "https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/${lg.slug}/scoreboard"
        val out = ArrayList<Match>()
        var ok = false
        var err: Throwable? = null
        runCatching { parse(lg, get(base)) }.onSuccess { out.addAll(it); ok = true }.onFailure { err = it }
        if (Espn.refused(err)) throw err ?: IllegalStateException("no data")
        // ESPN stopped taking date ranges (http 400 on every league, Dec 2026): one try per run, then day by day
        val range = if (rangesRefused) null else {
            val r = runCatching { parse(lg, get("$base?dates=${days.first()}-${days.last()}")) }
            if ((r.exceptionOrNull() as? Espn.HttpError)?.code == 400) rangesRefused = true
            r.getOrNull()
        }
        if (range != null) {
            out.addAll(range)
            ok = true
        } else {
            // day by day, from saved answers where they can't have changed: past days keep, days ahead keep 3 hours
            val today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
            for (day in days.sortedBy { if (it == today) 0 else if (it > today) 1 else 2 }) {
                if (Espn.paused() && ok) break
                val fresh = when {
                    day < today -> settled(day)
                    day > today -> 3 * 3_600_000L
                    else -> 0L
                }
                runCatching { parse(lg, Espn.get(act, "$base?dates=$day", fresh)) }
                    .onSuccess { out.addAll(it); ok = true }
                    .onFailure { err = it }
            }
        }
        if (!ok) throw err ?: IllegalStateException("no data")
        return out
    }

    /** [leagueOf]: a club's own schedule mixes competitions, so there each game says its league. */
    internal fun parse(lg: League, body: String, leagueOf: (JSONObject) -> League = { lg }): List<Match> {
        val root = JSONObject(body)
        val evs = root.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<Match>()
        for (i in 0 until evs.length()) {
            val e = evs.optJSONObject(i) ?: continue
            val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val cs = comp.optJSONArray("competitors") ?: continue
            var home: Side? = null
            var away: Side? = null
            for (k in 0 until cs.length()) {
                val c = cs.optJSONObject(k) ?: continue
                val t = c.optJSONObject("team") ?: continue
                val logo = t.optString("logo").takeIf { it.startsWith("http") }
                    ?: t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
                val side = Side(
                    t.optString("id"),
                    t.optString("shortDisplayName").ifBlank { t.optString("displayName") },
                    // plain text on scoreboards, an object on a team's schedule
                    (c.optJSONObject("score")?.optString("displayValue") ?: c.optString("score")).takeIf { it.isNotBlank() },
                    logo,
                    c.optBoolean("winner", false),
                    t.optString("color").takeIf { it.length == 6 },
                    t.optString("alternateColor").takeIf { it.length == 6 },
                )
                if (c.optString("homeAway") == "away") away = side else home = side
            }
            val h = home ?: continue
            val a = away ?: continue
            val st = (comp.optJSONObject("status") ?: e.optJSONObject("status"))
            val type = st?.optJSONObject("type")
            val start = runCatching { Instant.parse(fixIso(e.optString("date"))).toEpochMilli() }.getOrNull() ?: continue
            val links = e.optJSONArray("links")
            var link: String? = null
            if (links != null) {
                for (k in 0 until links.length()) {
                    val href = links.optJSONObject(k)?.optString("href").orEmpty()
                    if (href.startsWith("http")) { link = href; break }
                }
            }
            out.add(
                Match(
                    e.optString("id"), leagueOf(e), start,
                    // a postponed game comes back as finished, 0-0: it hasn't been played
                    if (type?.optString("name").orEmpty().let { it.contains("POSTPONED") || it.contains("CANCELED") }) "pre"
                    else type?.optString("state").orEmpty().ifBlank { "pre" },
                    type?.optString("shortDetail").orEmpty(),
                    st?.optString("displayClock").orEmpty(),
                    h, a, link, e.optBoolean("timeValid", true),
                ),
            )
        }
        return out
    }

    /** ESPN writes "2026-12-06T13:00Z" without seconds, which Instant.parse refuses. */
    private fun fixIso(s: String): String =
        if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s

    // ------------------------------------------------------------------ drawing

    private fun render() {
        // remember where today was, so rows added above it (earlier games, a refresh) don't move the list
        val oldAnchorY = anchor?.let { if (it.isAttachedToWindow) yIn(it) else null }
        val oldScroll = scroll.scrollY
        anchor = null
        pastAnchor = null
        draw()
        val mode = jump
        if (matches.isEmpty() && !fightTab()) return // keep the jump for when the games arrive
        jump = JUMP_KEEP
        when (mode) {
            JUMP_TOP -> scroll.post { scroll.scrollTo(0, 0) }
            JUMP_PAST -> pastAnchor?.let { placeAnchor(it, { pastAnchor }, null, oldScroll, 3) }
            else -> anchor?.let { placeAnchor(it, { anchor }, oldAnchorY, oldScroll, 3) }
        }
    }

    /** Scrolls so [a] shows at the top (or stays where it was at [oldY]) once it has been laid out. */
    private fun placeAnchor(a: View, current: () -> View?, oldY: Int?, oldScroll: Int, tries: Int) {
        scroll.post {
            if (current() !== a) return@post
            if (a.height == 0 && tries > 0) { placeAnchor(a, current, oldY, oldScroll, tries - 1); return@post }
            val y = yIn(a)
            scroll.scrollTo(0, if (oldY != null) oldScroll + (y - oldY) else (y - dp(8)).coerceAtLeast(0))
        }
    }

    /** The view's top inside the scrolling column. */
    private fun yIn(v: View): Int {
        var y = 0
        var cur: View? = v
        while (cur != null && cur !== col) {
            y += cur.top
            cur = cur.parent as? View
        }
        return y
    }

    private fun draw() {
        buildTabs()
        val mine = mineOnly()
        val table = tab() == TAB_TABLE
        val busy = if (fightTab()) fights.isLoading else loading
        sync.text = when {
            busy -> "↻ syncing…"
            syncedAt > 0 -> "↻ updated " + DateFormat.getTimeFormat(act).format(Date(syncedAt))
            else -> "↻ sync"
        }
        sync.setTextColor(if (busy) NothingLook.textAccentOr(act.accent) else MainActivity.DIM_TEXT)
        val t = tab()
        for ((k, v) in tabViews) v.setTextColor(if (k == t) Color.WHITE else 0xFF5A5A5A.toInt())
        edit.visibility = if (fightTab()) View.GONE else View.VISIBLE
        addTeam.visibility = if (mine) View.VISIBLE else View.GONE
        pinTeam.visibility = View.GONE // Ludwig: not on the favorites tab
        list.removeAllViews()

        if (fightTab()) {
            status.text = fights.render(list, if (t == TAB_UFC) "UFC" else "BOXING")
            status.visibility = if (status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            return
        }

        if (table) {
            status.text = if (chosenLeagues().isEmpty()) "pick your leagues below" else ""
            status.visibility = if (status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            standings.render(list, mineFirst(chosenLeagues()))
            return
        }

        val teams = followed().map { it.second }.toSet()
        // favorites tab with nothing picked yet: just the hint and "+ add favorites", no empty sections
        val noFavs = mine && teams.isEmpty() && Favorites.fighters(act.sp).isEmpty()
        edit.visibility = if (noFavs) View.GONE else View.VISIBLE
        val all = if (older.isEmpty()) matches else {
            val ids = matches.map { it.id }.toHashSet()
            matches + older.filter { it.id !in ids }
        }
        val football = t == TAB_FOOTBALL
        val shown = when {
            mine -> all.filter { ours(it) }
            football -> {
                // every game of every competition loaded; club friendlies only for favourites (too many otherwise)
                all.filter { it.league.sport == "soccer" && (it.league.slug != "club.friendly" || ours(it)) }
            }
            else -> all.filter { it.league.slug == t }
        }

        status.text = when {
            loading && matches.isEmpty() -> "loading matches…"
            failed && matches.isEmpty() -> "couldn't load matches, tap to try again" + (lastError?.let { "\n$it" } ?: "")
            football && chosenLeagues().none { it.sport == "soccer" } -> "pick your leagues below"
            mine && teams.isEmpty() && Favorites.fighters(act.sp).isEmpty() -> "no favorites yet: follow teams of any sport and fighters"
            failed && Espn.lastRefusal > 0 -> "ESPN is refusing requests, showing saved games. tap to try again"
            failed -> "couldn't update, tap to try again"
            else -> ""
        }
        status.visibility = if (status.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        if (noFavs) return
        val favFights = if (mine) runCatching { fights.favoriteEvents() }.getOrDefault(emptyList()) else emptyList()
        if (matches.isEmpty() && favFights.isEmpty()) return

        val today = LocalDate.now()
        // today on top; "earlier games" above it shows the past days (oldest first, scroll up for more),
        // and "table" right beside it shows this sport's league tables in place of the games
        list.addView(topButtons(!mine))
        if ((showTable || showScorers) && !mine) {
            val leagues = if (football) chosenLeagues().filter { it.sport == "soccer" } else LEAGUES.filter { it.slug == t }
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            list.addView(box)
            if (showScorers) scorers.render(box, mineFirst(leagues)) else standings.render(box, mineFirst(leagues))
            return
        }
        // one list for every tab: matches, plus favourite fighters' nights on the favorites tab.
        // My team's games come first in every block (Ludwig).
        val fav: (Match) -> Boolean = { ours(it) }
        class Item(val start: Long, val day: LocalDate, val live: Boolean, val done: Boolean, val pre: Boolean, val first: Boolean, val view: () -> View)
        val items = ArrayList<Item>()
        for (m in shown) {
            items.add(Item(m.start, day(m), m.state == "in" || starting(m), m.state == "post", m.state == "pre" && !starting(m), fav(m)) { row(m) })
        }
        if (mine) {
            for (e in favFights) {
                val live = fights.isLive(e)
                items.add(Item(e.start, fights.dayOf(e), live, e.state == "post", e.state == "pre" && !live, true) { fights.rowOf(e) })
            }
        }
        val order = compareBy<Item>({ it.day }, { !it.first }, { it.start })
        var lastDay: LocalDate? = null
        if (showPast) {
            val from = today.minusDays(olderBack)
            val results = items.filter { it.done && it.day.isBefore(today) && !it.day.isBefore(from) }.sortedWith(order)
            for (m in results) {
                if (m.day != lastDay) {
                    val h = header(dayName(m.day), Color.WHITE)
                    pastAnchor = h
                    list.addView(h)
                    lastDay = m.day
                }
                list.addView(m.view())
            }
            if (results.isEmpty() && !olderLoading) list.addView(nothing(if (mine) "no results for your favorites in the last $olderBack days" else "no results in the last days"))
        }

        val live = items.filter { it.live }.sortedWith(compareBy<Item>({ !it.first }, { it.start }))
        if (live.isNotEmpty()) {
            val h = header("live now", NothingLook.textAccentOr(act.accent))
            anchor = h
            list.addView(h)
            for (m in live) list.addView(m.view())
        }
        // today and the coming days: everything not finished, plus today's finished games
        val until = today.plusDays(if (mine) 30L else DAYS_AHEAD)
        val ahead = items.filter {
            (it.pre || (it.done && it.day == today)) && !it.day.isBefore(today) && !it.day.isAfter(until)
        }.sortedWith(order)
        lastDay = null
        for (m in ahead) {
            if (m.day != lastDay) {
                val h = header(dayName(m.day), Color.WHITE)
                if (anchor == null) anchor = h
                list.addView(h)
                lastDay = m.day
            }
            list.addView(m.view())
        }
        if (ahead.isEmpty() && live.isEmpty()) {
            val n = nothing(if (mine) "no games coming up for your favorites" else if (football) "no matches this week" else "no games this week")
            if (anchor == null) anchor = n
            list.addView(n)
        }
    }

    /** Leagues with a followed team first, so my team's table is the first one. */
    private fun mineFirst(leagues: List<League>): List<League> {
        val mineSlugs = followed().map { it.first }.toSet()
        return leagues.sortedBy { it.slug !in mineSlugs }
    }

    /** "earlier games", then "table" and "top scorers"; the one showing turns into "matches" to go back. */
    private fun topButtons(withTable: Boolean): View {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        if (!withTable || !showTable && !showScorers) row.addView(earlierButton().apply { setPadding(0, dp(12), dp(28), dp(10)) })
        if (withTable) {
            row.addView(viewButton("table", showTable) { showTable = !showTable; showScorers = false })
            val people = if (tab() == "nfl" || tab() == "mlb") "top players" else "top scorers"
            row.addView(viewButton(people, showScorers) { showScorers = !showScorers; showTable = false })
        }
        // three buttons don't fit a narrow phone while "loading earlier games…" shows: they scroll
        return TabScroll(act).apply { addView(row) }
    }

    private fun viewButton(name: String, on: Boolean, switch: () -> Unit) = TextView(act).apply {
        text = if (on) "matches" else name
        setTextColor(if (on) NothingLook.textAccentOr(act.accent) else MainActivity.DIM_TEXT)
        textSize = 18f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(12), dp(28), dp(10))
        setOnClickListener {
            switch()
            jump = JUMP_TOP
            render()
            CardMotion.rise(list)
        }
    }

    /** Above today: the first tap shows the last days' results, each next one loads two more weeks. */
    private fun earlierButton() = TextView(act).apply {
        text = when {
            olderLoading -> "loading earlier games…"
            showPast -> "even earlier games"
            else -> "earlier games"
        }
        setTextColor(if (olderLoading) NothingLook.textAccentOr(act.accent) else MainActivity.DIM_TEXT)
        textSize = 18f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(12), 0, dp(10))
        setOnClickListener {
            if (!showPast) {
                showPast = true
                jump = JUMP_PAST
                render()
            } else {
                loadOlder()
            }
        }
    }

    private fun loadOlder() {
        if (olderLoading) return
        val leagues = loadLeagues()
        if (leagues.isEmpty()) return
        olderLoading = true
        render()
        val fmt = DateTimeFormatter.BASIC_ISO_DATE
        val today = LocalDate.now()
        val from = olderBack + OLDER_STEP
        val days = (from downTo olderBack + 1).map { today.minusDays(it).format(fmt) }.reversed()
        val got = java.util.Collections.synchronizedList(ArrayList<Match>())
        var left = leagues.size
        for (lg in leagues) {
            io.execute {
                runCatching { fetchPast(lg, days) }.onSuccess { got.addAll(it) }
                main.post {
                    left--
                    if (left == 0) {
                        olderLoading = false
                        olderBack = from
                        val have = older.map { it.id }.toHashSet()
                        older = older + got.filter { it.state == "post" && have.add(it.id) }
                        render()
                    }
                }
            }
        }
    }

    /** Finished games on the given days: one range call, or day by day when ESPN refuses ranges. */
    private fun fetchPast(lg: League, days: List<String>): List<Match> {
        val base = "https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/${lg.slug}/scoreboard"
        if (!rangesRefused) runCatching { parse(lg, get("$base?dates=${days.first()}-${days.last()}")) }.onSuccess { return it }
        val out = ArrayList<Match>()
        for (day in days) {
            if (Espn.paused()) break
            runCatching { parse(lg, Espn.get(act, "$base?dates=$day", settled(day))) }.onSuccess { out.addAll(it) }
        }
        return out
    }

    private fun day(m: Match): LocalDate = Instant.ofEpochMilli(m.start).atZone(zone).toLocalDate()

    private fun dayName(day: LocalDate): String {
        val lc = Locale.getDefault()
        val today = LocalDate.now()
        return when (day) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            today.minusDays(1) -> "yesterday"
            else -> {
                val dow = day.dayOfWeek.getDisplayName(TextStyle.FULL, lc).lowercase(lc)
                val mon = day.month.getDisplayName(TextStyle.FULL, lc).lowercase(lc)
                "$dow ${day.dayOfMonth} $mon"
            }
        }
    }

    /** A day's name, as big as a league's name over its table. */
    private fun header(s: String, color: Int) = TextView(act).apply {
        text = s
        setTextColor(color)
        textSize = 24f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(22), 0, dp(8))
    }

    private fun nothing(s: String) = TextView(act).apply {
        text = s
        setTextColor(MainActivity.DIM_TEXT)
        textSize = 16f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(10), 0, dp(4))
    }

    /**
     * One match: the time or live minute on the left, then one club under the other, each on
     * its own flat colour, and the league under them (Ludwig: easier to read than side by side).
     */
    private fun row(m: Match): View {
        val row = LinearLayout(act)
        row.setPadding(0, 0, 0, dp(12))
        val left = TextView(act)
        left.textSize = 15f
        left.gravity = Gravity.CENTER_VERTICAL
        when (m.state) {
            "in" -> {
                left.text = liveText(m)
                left.setTextColor(NothingLook.textAccentOr(act.accent))
                left.typeface = Typeface.DEFAULT_BOLD
            }
            "post" -> {
                left.text = m.detail.ifBlank { "FT" }.lowercase(Locale.getDefault()).let { if (it == "ft") "final" else it }
                left.setTextColor(MainActivity.DIM_TEXT)
            }
            else -> if (starting(m)) {
                left.text = "kick-off"
                left.setTextColor(NothingLook.textAccentOr(act.accent))
                left.typeface = Typeface.DEFAULT_BOLD
            } else {
                val postponed = m.detail.contains("postp", true) || m.detail.contains("canc", true)
                left.text = if (postponed) m.detail.lowercase(Locale.getDefault()) else DateFormat.getTimeFormat(act).format(Date(m.start))
                left.setTextColor(Color.WHITE)
                left.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            }
        }
        left.setSingleLine(true)
        row.addView(left, LinearLayout.LayoutParams(dp(84), dp(2 * BAR + 2)))

        val (first, second) = clubColors(m)
        val mid = LinearLayout(act)
        mid.orientation = LinearLayout.VERTICAL
        mid.addView(teamBar(m, m.home, first), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(BAR)).apply { bottomMargin = dp(2) })
        mid.addView(teamBar(m, m.away, second), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(BAR)))
        val lg = TextView(act)
        lg.text = m.league.name.lowercase(Locale.getDefault())
        lg.setTextColor(MainActivity.DIM_TEXT)
        lg.textSize = 12f
        lg.setPadding(0, dp(3), 0, 0)
        mid.addView(lg)
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        row.setOnClickListener { MatchCard.show(act, this, m) }
        row.setOnLongClickListener { matchMenu(m); true }
        return row
    }

    /**
     * Both clubs as two flat tiles side by side, Windows Phone style: solid club colour, logo on
     * the left, score on the right, for the match card. The logo opens the club's page. Returns the row and the two score views, home first.
     */
    internal fun sideTiles(m: Match): Pair<View, List<TextView>> {
        val (first, second) = clubColors(m)
        val pair = LinearLayout(act)
        val scores = ArrayList<TextView>()
        for ((s, c) in listOf(m.home to first, m.away to second)) {
            val (tile, score) = sideTile(m, s, c)
            scores.add(score)
            pair.addView(tile, LinearLayout.LayoutParams(0, dp(112), 1f).apply { if (s === m.away) leftMargin = dp(4) })
        }
        return pair to scores
    }

    /** Both clubs' flat colours; two without a colour of their own (Nets, Spurs) get two different greys. */
    private fun clubColors(m: Match): Pair<Int, Int> {
        val c = TeamTint.pair(
            TeamTint.hex(m.home.color ?: m.home.alt), TeamTint.hex(m.away.color ?: m.away.alt), TeamTint.hex(m.away.alt),
        )
        val first = flat(c?.first)
        return first to flat(c?.second, first == SILVER)
    }

    private fun lost(m: Match, s: Side) = m.state == "post" && !s.winner && (if (s === m.home) m.away.winner else m.home.winner)

    /** One club in the list: logo (opens its page), name, a star for a favourite, the score at the right. */
    private fun teamBar(m: Match, s: Side, color: Int): View {
        val ink = if (lost(m, s)) 0xB3FFFFFF.toInt() else Color.WHITE
        val bar = LinearLayout(act)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = GradientDrawable().apply { setColor(color); cornerRadius = Corners.inner(act) }
        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        // the touch area is the logo with its margins, not only the picture
        crest.setPadding(dp(10), dp(5), dp(10), dp(5))
        crest.setOnClickListener { if (s.id.isNotBlank()) TeamPage.show(act, this, m.league, s) }
        crest.setOnLongClickListener { matchMenu(m); true }
        bar.addView(crest, LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT))
        s.logo?.let { loadLogo(it, crest) }

        val name = TextView(act)
        name.text = if (isFollowed(m.league, s.id)) "${s.name} ★" else s.name
        name.textSize = 18f
        name.setTextColor(ink)
        name.setSingleLine(true)
        name.ellipsize = TextUtils.TruncateAt.END
        bar.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (m.state != "pre") {
            val score = TextView(act)
            score.text = s.score.orEmpty()
            score.textSize = 22f
            score.typeface = if (lost(m, s)) Typeface.create("sans-serif-light", Typeface.NORMAL) else Typeface.DEFAULT
            score.setTextColor(ink)
            score.includeFontPadding = false
            score.setPadding(dp(8), 0, dp(12), 0)
            bar.addView(score)
        }
        return bar
    }

    private fun sideTile(m: Match, s: Side, color: Int): Pair<View, TextView> {
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val tile = FrameLayout(act)
        tile.background = GradientDrawable().apply { setColor(color); cornerRadius = Corners.inner(act) }

        val ink = if (lost(m, s)) 0xB3FFFFFF.toInt() else Color.WHITE

        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        val side = dp(44)
        val pad = dp(10)
        // the touch area is the logo with its margins, not only the picture
        crest.setPadding(pad, pad, dp(8), pad)
        crest.setOnClickListener { if (s.id.isNotBlank()) TeamPage.show(act, this, m.league, s) }
        s.logo?.let { loadLogo(it, crest) }

        val name = TextView(act)
        name.text = if (isFollowed(m.league, s.id)) "${s.name} ★" else s.name
        name.textSize = 18f
        name.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        name.setTextColor(ink)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END

        val score = TextView(act)
        score.text = if (m.state == "pre") "" else s.score.orEmpty()
        score.textSize = 46f
        score.typeface = light
        score.setTextColor(ink)
        score.includeFontPadding = false
        score.setSingleLine(true)

        // logo and score on top, the name in the bottom left corner like a tile's label
        tile.addView(crest, LayoutParams(side + pad + dp(8), side + 2 * pad, Gravity.TOP or Gravity.START))
        tile.addView(score, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
            .apply { topMargin = dp(8); rightMargin = dp(12) })
        tile.addView(name, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            .apply { leftMargin = pad; rightMargin = pad; bottomMargin = dp(8) })
        return tile to score
    }

    /**
     * A club colour as a flat tile: black, white and grey kits become silver, and a navy so dark
     * that it looks black is lifted until it reads as blue. White text stays readable on all.
     */
    internal fun flat(c: Int?, other: Boolean = false): Int {
        val silver = if (other) SILVER_DARK else SILVER
        if (c == null) return silver
        val rgb = listOf(Color.red(c), Color.green(c), Color.blue(c))
        val top = rgb.max()
        if (top - rgb.min() < 24) return silver
        // ESPN gives Everton and others the raw screen blue: Windows Phone's cobalt instead
        if (rgb[0] < 0x20 && rgb[1] < 0x20 && rgb[2] > 0xA0) return COBALT
        if (top >= 0x60) return c
        val k = 0x60 / top.toFloat()
        return Color.rgb((rgb[0] * k).toInt(), (rgb[1] * k).toInt(), (rgb[2] * k).toInt())
    }

    private fun rank(state: String) = when (state) {
        "post" -> 2
        "in" -> 1
        else -> 0
    }

    /** Its time has come but ESPN still says "not started": shown under live now, refreshed often. */
    private fun starting(m: Match): Boolean {
        if (m.state != "pre") return false
        if (m.detail.contains("postp", true) || m.detail.contains("canc", true) || m.detail.contains("delay", true)) return false
        val now = System.currentTimeMillis()
        return m.start <= now && now - m.start < 3 * 3_600_000L
    }

    private fun liveText(m: Match): String {
        val det = m.detail.lowercase(Locale.getDefault())
        return when {
            det.contains("half") || det == "ht" -> "half time"
            m.league.sport == "soccer" && m.clock.isNotBlank() -> m.clock
            det.isNotBlank() -> det
            else -> "live"
        }
    }

    /** ESPN's logo made for dark backgrounds (Liverpool's red bird on red would vanish), else the usual one. */
    internal fun loadLogo(url: String, into: ImageView) {
        val dark = url.replace("/500/", "/500-dark/")
        if (dark == url || dark in noDark) return loadCrest(url, into)
        loadCrest(dark, into, missing = {
            noDark.add(dark)
            if (into.tag == dark) loadCrest(url, into)
        })
    }

    /** [sample] 4 for small crests and flags, 1 for big pictures (fighters, posters). */
    internal fun loadCrest(url: String, into: ImageView, sample: Int = 4, missing: () -> Unit = {}, shown: () -> Unit = {}) {
        val key = if (sample == 4) url else "$url#$sample"
        val have = crests.get(key)
        if (have != null) {
            into.setImageBitmap(have)
            shown()
            return
        }
        into.tag = url
        io.execute {
            val bmp = runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 8_000
                c.readTimeout = 10_000
                try {
                    val bytes = c.inputStream.use { it.readBytes() }
                    val o = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                } finally {
                    c.disconnect()
                }
            }.getOrNull()
            main.post {
                if (bmp == null) {
                    missing()
                    return@post
                }
                crests.put(key, bmp)
                if (into.tag == url) {
                    into.setImageBitmap(bmp)
                    shown()
                }
            }
        }
    }

    private fun matchMenu(m: Match) {
        val labels = ArrayList<String>()
        val acts = ArrayList<Runnable>()
        for (s in listOf(m.home, m.away)) {
            labels.add(if (isFollowed(m.league, s.id)) "stop following ${s.name}" else "follow ${s.name}")
            acts.add(Runnable { toggleFollow(m.league, s) })
        }
        for (s in listOf(m.home, m.away)) {
            labels.add("add ${s.name} to the start tile")
            acts.add(Runnable {
                if (!isFollowed(m.league, s.id)) toggleFollow(m.league, s)
                act.pinSpecial(SportTile.ALL, 'w')
                act.pager.setPage(0, true)
            })
        }
        labels.add("search on google")
        acts.add(Runnable { open(m, null) })
        m.link?.let { link ->
            labels.add("open on espn")
            acts.add(Runnable { browse(link, null) })
        }
        act.showMenu("${m.home.name} vs ${m.away.name}", labels, acts, -1)
    }

    /** Google's own match card (line-ups, stats, highlights), from the long press menu. */
    private fun open(m: Match, from: View?) =
        browse("https://www.google.com/search?q=" + Uri.encode("${m.home.name} vs ${m.away.name}"), from)

    internal fun browse(url: String, from: View?) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        act.startFrom(i, from, "no browser found")
    }
}
