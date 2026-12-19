package com.ludwig.metrostart

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A Start tile for one team you follow: its next match (opponent, day and time) or, while it
 * plays, the live score and minute. Key "team:<league slug>:<team id>". Tap opens the sports page.
 * Data is ESPN's public team endpoint (no key); the last answer is kept so the tile shows
 * something right away, also offline.
 */
object SportTile {
    const val PREFIX = "team:"

    fun isTeam(key: String?): Boolean = key != null && key.startsWith(PREFIX)

    fun key(slug: String, id: String) = "$PREFIX$slug:$id"

    private fun parts(key: String): Pair<String, String>? {
        val p = key.removePrefix(PREFIX).split(":")
        return if (p.size == 2 && p[0].isNotEmpty() && p[1].isNotEmpty()) p[0] to p[1] else null
    }

    private fun league(slug: String) = SportsPage.LEAGUES.firstOrNull { it.slug == slug }

    /** The one tile for all followed teams. Older per-team keys show all teams too. */
    const val ALL = PREFIX + "all"

    /** Followed teams as (league slug, team id, name), saved by the sports page ("slug|id|name" lines). */
    fun followedTeams(act: MainActivity): List<Triple<String, String, String>> =
        (act.sp.getString("sportTeams", "") ?: "").split("\n").mapNotNull { line ->
            val p = line.split("|")
            if (p.size >= 3 && p[1].isNotEmpty()) Triple(p[0], p[1], p.drop(2).joinToString("|")) else null
        }

    fun title(act: MainActivity, key: String): String {
        if (key == ALL) return "favorites"
        val (slug, id) = parts(key) ?: return "favorites"
        val cached = store(act).getString("name_$slug:$id", null)
        return cached ?: (act.sp.getString("sportTeams", "") ?: "").split("\n")
            .map { it.split("|") }
            .firstOrNull { it.size >= 3 && it[0] == slug && it[1] == id }
            ?.drop(2)?.joinToString("|") ?: "team"
    }


    private class Next(
        val state: String,
        val start: Long,
        val detail: String,
        val clock: String,
        val homeName: String,
        val awayName: String,
        val homeLogo: String?,
        val awayLogo: String?,
        val homeScore: String?,
        val awayScore: String?,
        val venue: String,
        val place: String,
        val league: String,
        /** For the match card: ESPN event id, league slug and sport, both team ids. */
        val eventId: String = "",
        val slug: String = "",
        val sport: String = "soccer",
        val homeId: String = "",
        val awayId: String = "",
        val link: String? = null,
    ) {
        /** When this answer was fetched: the live minute moves on from there between fetches. */
        var at = 0L
    }


    /** The sport of a favourite fighter's bout on the tile (no score, "vs" in the middle). */
    private const val FIGHT = "fight"

    /**
     * The fight nights last fetched, shared by every sports tile and kept while Fenêtres runs
     * (a time saved on disk with the nights only in memory left a rebuilt tile with none for 30 minutes).
     */
    private var fightCache: List<Fights.Event> = emptyList()
    private var fightAt = 0L

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val crests = object : LruCache<String, Bitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount.coerceAtLeast(1)
    }

    /** Android asked for memory back: crests load again when shown. */
    @JvmStatic
    fun trim() = crests.evictAll()

    private fun store(ctx: Context) = ctx.getSharedPreferences("sport_tiles", Context.MODE_PRIVATE)

    /**
     * Tap on the tile: Google's own card for the match it shows (Ludwig: "if I see Real Madrid
     * it opens the info on Google"); with no match on it, the sports page. Inside the sports page
     * a tap on a match still opens the in-app match card.
     */
    fun tap(act: MainActivity, tile: View?) {
        val query = findTeamView(tile)?.currentQuery()
        if (query == null) {
            act.pager.setPage(-2, true)
            return
        }
        val q = android.net.Uri.encode(query)
        val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=$q"))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!act.startFrom(i, tile, "no browser found")) act.pager.setPage(-2, true)
    }

    private fun findTeamView(v: View?): TeamView? {
        if (v is TeamView) return v
        val g = v as? ViewGroup ?: return null
        for (i in 0 until g.childCount) findTeamView(g.getChildAt(i))?.let { return it }
        return null
    }

    /** Pins the one "my teams" tile to Start; with no team followed, says where to add one. */
    fun pinMenu(act: MainActivity) {
        val teams = followedTeams(act)
        if (teams.isEmpty() && Favorites.fighters(act.sp).isEmpty()) {
            android.widget.Toast.makeText(act, "pick favorites on the sports page first (favorites, + add favorites)", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (act.isPinned(ALL)) {
            android.widget.Toast.makeText(act, "your teams tile is already on start", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        act.pinSpecial(ALL, 'w')
    }

    // ------------------------------------------------------------------ tile


    fun build(act: MainActivity, t: FrameLayout, key: String, size: Char, tw: Int, th: Int) {
        val v = TeamView(act, key, size, tw, th)
        t.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /**
     * Two faces that flip over each other, Windows Phone style, on their own random timing:
     * the match (both crests and names, kick-off time or the live score in the middle) and
     * where it is played (stadium, city, countdown to kick-off).
     */
    @SuppressLint("ViewConstructor")
    private class TeamView(
        val act: MainActivity,
        val key: String,
        val size: Char,
        val tw: Int,
        val th: Int,
    ) : FrameLayout(act) {
        private val d = act.density
        private val wide = size == 'w' || size == 'f'
        private val small = size == 's'
        private val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        private val rnd = java.util.Random()

        // face 1: the match
        private val matchFace = FrameLayout(act)
        private val league = TextView(act)
        private val state = TextView(act)
        private val dot = android.view.View(act)
        private val homeCrest = ImageView(act)
        private val awayCrest = ImageView(act)
        private val homeName = TextView(act)
        private val awayName = TextView(act)
        private val center = TextView(act)
        private val under = TextView(act)

        // face 2: where
        private val placeFace = LinearLayout(act)
        private val placeHead = TextView(act)
        private val stadium = TextView(act)
        private val city = TextView(act)
        private val countdown = TextView(act)

        /** (match, stadium page?) in the order they flip. */
        private var pages: List<Pair<Next, Boolean>> = emptyList()
        private var idx = 0

        /** What a tap searches on Google for the match or fight showing now. */
        fun currentQuery(): String? {
            val n = pages.getOrNull(idx)?.first ?: return null
            val q = "${n.homeName} vs ${n.awayName}"
            return if (n.sport == FIGHT) "$q ${n.league}" else q
        }

        /** The match showing now, as the sports page's match, for the match card. */
        fun currentMatch(): SportsPage.Match? {
            val n = pages.getOrNull(idx)?.first ?: return null
            if (n.eventId.isBlank()) return null
            val lg = SportsPage.LEAGUES.firstOrNull { it.slug == n.slug }
                ?: SportsPage.League(n.sport, n.slug, n.league)
            val hw = n.state == "post" && (n.homeScore?.toIntOrNull() ?: 0) > (n.awayScore?.toIntOrNull() ?: 0)
            val aw = n.state == "post" && (n.awayScore?.toIntOrNull() ?: 0) > (n.homeScore?.toIntOrNull() ?: 0)
            return SportsPage.Match(
                n.eventId, lg, n.start, n.state, n.detail, n.clock,
                SportsPage.Side(n.homeId, n.homeName, n.homeScore, n.homeLogo, hw),
                SportsPage.Side(n.awayId, n.awayName, n.awayScore, n.awayLogo, aw),
                n.link,
            )
        }
        private var pulse: android.animation.ObjectAnimator? = null
        private val again = Runnable { update(true) }
        /** Back on Start after a while away: fetch only what got old meanwhile. */
        private val catchUp = Runnable { update(false) }
        private val flip = Runnable { flipNow() }

        private fun dp(v: Int) = (v * d).toInt()

        private fun TextView.style(sizePx: Float, thin: Boolean, alpha: Int = 0xFF) {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sizePx)
            setTextColor((alpha shl 24) or 0xFFFFFF)
            if (thin) typeface = light
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

        // declared above init: init's rebuild() reads them, and Kotlin sets fields in order
        // (fightCache below init was still null there, so the tile broke for anyone with a favourite fighter)
        private var liveNow = false

        init {
            cameraDistance = 8000 * d
            val pad = dp(if (small) 6 else 10)
            val h = th.toFloat()
            val crestSize = when {
                small -> (minOf(tw, th) * 0.42f).toInt()
                wide -> (h * 0.40f).toInt()
                else -> (h * 0.30f).toInt()
            }

            // ---- match face
            league.style(if (wide) h * 0.075f else h * 0.065f, false, 0xDD)
            league.setPadding(pad, pad - dp(2), dp(70), 0)
            matchFace.addView(league, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

            val stateRow = LinearLayout(act)
            stateRow.gravity = Gravity.CENTER_VERTICAL
            val ds = dp(7)
            dot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            stateRow.addView(dot, LinearLayout.LayoutParams(ds, ds).apply { rightMargin = dp(5) })
            state.style(if (wide) h * 0.075f else h * 0.065f, false)
            state.typeface = Typeface.DEFAULT_BOLD
            stateRow.addView(state)
            matchFace.addView(stateRow, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                setMargins(0, pad - dp(1), pad, 0)
            })

            // crest  centre  crest, with the names under the crests
            val row = LinearLayout(act)
            row.gravity = Gravity.CENTER_VERTICAL
            fun side(crest: ImageView, name: TextView): LinearLayout {
                val c = LinearLayout(act)
                c.orientation = LinearLayout.VERTICAL
                c.gravity = Gravity.CENTER_HORIZONTAL
                crest.scaleType = ImageView.ScaleType.FIT_CENTER
                c.addView(crest, LinearLayout.LayoutParams(crestSize, crestSize))
                name.style(if (wide) h * 0.08f else h * 0.068f, true)
                name.gravity = Gravity.CENTER
                name.setPadding(0, dp(4), 0, 0)
                if (!small) c.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                return c
            }
            row.addView(side(homeCrest, homeName), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            center.style(if (small) h * 0.16f else if (wide) h * 0.2f else h * 0.14f, true)
            center.gravity = Gravity.CENTER
            row.addView(center, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(side(awayCrest, awayName), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            matchFace.addView(row, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                setMargins(pad, if (small) 0 else dp(6), pad, if (small) 0 else dp(10))
            })

            under.style(if (wide) h * 0.075f else h * 0.065f, true, 0xDD)
            under.gravity = Gravity.CENTER
            under.setPadding(pad, 0, pad, pad - dp(2))
            matchFace.addView(under, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            if (small) {
                league.visibility = GONE
                stateRow.visibility = GONE
                under.visibility = GONE
            }
            addView(matchFace, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            // ---- where face
            placeFace.orientation = LinearLayout.VERTICAL
            placeFace.setPadding(pad, pad - dp(2), pad, pad)
            placeHead.style(if (wide) h * 0.075f else h * 0.065f, false, 0xDD)
            placeFace.addView(placeHead)
            stadium.style(if (wide) h * 0.17f else h * 0.12f, true)
            stadium.setSingleLine(false)
            stadium.maxLines = 2
            stadium.setPadding(0, dp(6), 0, 0)
            placeFace.addView(stadium)
            city.style(if (wide) h * 0.09f else h * 0.075f, true, 0xEE)
            city.setPadding(0, dp(4), 0, 0)
            placeFace.addView(city)
            placeFace.addView(android.view.View(act), LinearLayout.LayoutParams(1, 0, 1f))
            countdown.style(if (wide) h * 0.085f else h * 0.07f, false)
            placeFace.addView(countdown)
            placeFace.visibility = GONE
            addView(placeFace, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

            // never let saved data break the tile: it still shows its frame and fills in on the next answer
            runCatching { rebuild() }.onFailure { CrashGuard.record("sport tile", it) }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            update(false)
            scheduleFlip()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            main.removeCallbacks(again)
            main.removeCallbacks(flip)
            main.removeCallbacks(catchUp)
            Wake.cancel(flip)
            Wake.cancel(catchUp)
            pulse?.cancel()
            pulse = null
        }

        private fun scheduleFlip() {
            main.removeCallbacks(flip)
            if (small && pages.size <= 1) return
            val ms = 5_000L + rnd.nextInt(5_000)
            if (act.resumed) main.postDelayed(flip, ms) else Wake.park(main, flip, ms)
        }

        /** The live tile flip: this face folds away on its horizontal axis and the next one unfolds. */
        private fun flipNow(to: Int = -1) {
            // never flip while the tile itself is moving (flying in, tilting, hopping): the two
            // turns on top of each other made the card look like it was shaking (Ludwig, Dec 17)
            val tile = parent as? View
            val moving = tile != null && (tile.rotationX != 0f || tile.rotationY != 0f ||
                tile.scaleX != 1f || tile.alpha < 1f)
            val calm = !act.resumed || act.page != 0 || act.editMode || !isShown || !act.motion || moving
            if (pages.size <= 1 || (calm && to < 0)) {
                scheduleFlip()
                return
            }
            if (to < 0 && !FlipGate.take()) {
                // another tile is turning right now: wait a moment so they never move together
                main.removeCallbacks(flip)
                val ms = FlipGate.retryMs()
                if (act.resumed) main.postDelayed(flip, ms) else Wake.park(main, flip, ms)
                return
            }
            if (to >= 0) FlipGate.mark()
            main.removeCallbacks(flip)
            val nextIdx = if (to >= 0) to else (idx + 1) % pages.size
            animate().cancel()
            animate().rotationX(90f).setDuration(170).setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
                .withEndAction {
                    idx = nextIdx
                    fill()
                    rotationX = -90f
                    animate().rotationX(0f).setDuration(300).setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                        .withEndAction { scheduleFlip() }.start()
                }.start()
        }

        /** Reads every followed team: the last saved answer at once, a fresh one when it is due. */
        private fun update(force: Boolean) {
            main.removeCallbacks(again)
            val st = store(act)
            val teams = followedTeams(act)
            rebuild()
            var anyLive = pages.any { it.first.state == "in" }
            var anySoon = false
            for ((slug, id, _) in teams) {
                val k = "$slug:$id"
                if (st.getBoolean("live_$k", false)) anyLive = true
                if (st.getLong("start_$k", 0L).let { it > 0 && it - System.currentTimeMillis() < 20 * 60_000L }) anySoon = true
            }
            // a game live on today's scoreboard counts too, so the minute keeps moving (Ludwig)
            if (liveNow) anyLive = true
            val wait = if (anyLive) 30_000L else if (anySoon) 60_000L else 20 * 60_000L
            for ((slug, id, _) in teams) {
                val k = "$slug:$id"
                val lg = league(slug) ?: continue
                val age = System.currentTimeMillis() - st.getLong("at_$k", 0L)
                if (!force && age <= wait) continue
                if (!act.resumed) continue // screen off or another app open: no network, it catches up on return
                io.execute {
                    val body = runCatching {
                        get("https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/$slug/teams/$id")
                    }.getOrNull()
                    main.post {
                        if (body != null) {
                            st.edit().putString("json_$k", body).putLong("at_$k", System.currentTimeMillis()).apply()
                            if (isAttachedToWindow) rebuild()
                        }
                    }
                }
            }
            // today's games of every followed league, so a game that just ended stays on the card today
            val today = LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            for (slug in boardSlugs()) {
                val lg = league(slug) ?: continue
                val age = System.currentTimeMillis() - st.getLong("sbat_$slug", 0L)
                val stale = st.getString("sbday_$slug", null) != today
                if (!force && !stale && age <= wait) continue
                if (!act.resumed) continue
                io.execute {
                    val body = runCatching {
                        get("https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/$slug/scoreboard")
                    }.getOrNull()
                    main.post {
                        if (body != null) {
                            st.edit().putString("sb_$slug", body).putString("sbday_$slug", today)
                                .putLong("sbat_$slug", System.currentTimeMillis()).apply()
                            if (isAttachedToWindow) rebuild()
                        }
                    }
                }
            }
            // favourite fighters: the UFC cards and boxing nights, kept like the teams' answers
            // fights: your fighters' bouts, or today's big night for everyone (boxing and UFC)
            if (act.resumed) {
                val fightLive = pages.any { it.first.sport == FIGHT && it.first.state == "in" }
                val fightWait = if (fightLive) 60_000L else 30 * 60_000L
                val age = System.currentTimeMillis() - fightAt
                if (force || age > fightWait || fightCache.isEmpty() && age > 60_000L) {
                    fightAt = System.currentTimeMillis()
                    io.execute {
                        val ufc = runCatching { Fights.fetchUfc { u -> get(u) } }.getOrNull()
                        val box = runCatching { Fights.fetchBoxing { u -> get(u) } }.getOrNull()
                        main.post {
                            if (ufc != null || box != null) {
                                fightCache = (ufc ?: fightCache.filter { it.kind == "UFC" }) + (box ?: fightCache.filter { it.kind == "BOXING" })
                                if (isAttachedToWindow) rebuild()
                            }
                        }
                    }
                }
            }
            // your teams' faces, ready before you open one of their matches (once a day per team)
            if (act.resumed) {
                PlayerPhotos.warmTeams(act, teams.filter { (slug, _, _) -> league(slug)?.sport == "soccer" }.map { it.first to it.second })
            }
            if (act.resumed) main.postDelayed(again, wait) else Wake.park(main, catchUp, 0L)
        }

        /**
         * All followed teams' next matches as pages. While any of them plays, only live games
         * are shown (and stay up); otherwise each match is followed by its stadium page.
         */

        private fun noFavorites() = followedTeams(act).isEmpty() && Favorites.fighters(act.sp).isEmpty()

        /** Leagues whose scoreboard the tile reads: your teams' leagues, or with no favourites your picked leagues. */
        private fun boardSlugs(): Set<String> {
            val teams = followedTeams(act)
            if (teams.isNotEmpty()) return teams.flatMap { listOf(it.first) + SportsPage.cupsFor(it.first) }.toSet()
            if (Favorites.fighters(act.sp).isNotEmpty()) return emptySet()
            return (act.sp.getString("sportLeagues", null) ?: "esp.1,eng.1,uefa.champions,fra.1,usa.1")
                .split(",").map { it.trim() }.filter { s -> s.isNotEmpty() && SportsPage.LEAGUES.any { it.slug == s } }.toSet()
        }

        /** Favourite fighters' bouts as tile pages: the bout they're in, both names and faces. */
        private fun fightPages(): List<Next> {
            val now = System.currentTimeMillis()
            val today = LocalDate.now()
            val zone = ZoneId.systemDefault()
            // a date-only boxing night is that calendar date wherever you are: show it at noon local
            fun startOf(e: Fights.Event): Long = if (e.timed) e.start else
                Instant.ofEpochMilli(e.start).atZone(java.time.ZoneOffset.UTC).toLocalDate().atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            fun liveNow(e: Fights.Event) = e.state == "in" || (e.state == "pre" && e.timed && e.start <= now && now - e.start < 6 * 3_600_000L)
            val mine = Favorites.fighters(act.sp).isNotEmpty()
            // your fighters' nights; with none picked, today's fight nights (main event) so boxing shows too
            val nights = if (mine) fightCache.filter { Favorites.hasFavorite(act.sp, it) }
            else fightCache.filter { liveNow(it) || Instant.ofEpochMilli(startOf(it)).atZone(zone).toLocalDate() == today }
            return nights.mapNotNull { e ->
                val b = Favorites.favoriteBout(act.sp, e)
                val names = if (b != null) listOf(b.a.name, b.b.name) else Favorites.fightersOf(e)
                if (names.size < 2) return@mapNotNull null
                // a card whose time came but still says "pre" counts as live
                val state = if (liveNow(e)) "in" else e.state
                // live UFC: the round and its clock from ESPN ("round 2 · 3:12"); boxing data has no rounds
                val round = if (state == "in" && b != null && b.round > 0) "round ${b.round}" + (b.clock.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") else ""
                Next(
                    state, startOf(e), b?.detail.orEmpty(), round,
                    names[0], names[1],
                    b?.a?.id?.takeIf { it.isNotBlank() }?.let { Fights.HEADSHOT + it + ".png" },
                    b?.b?.id?.takeIf { it.isNotBlank() }?.let { Fights.HEADSHOT + it + ".png" },
                    null, null,
                    e.venue, "", if (e.kind == "UFC") "ufc" else "boxing",
                    sport = FIGHT,
                ).also { it.at = now }
            }
        }

        private fun rebuild() {
            val st = store(act)
            val all = ArrayList<Next>()
            for ((slug, id, _) in followedTeams(act)) {
                val k = "$slug:$id"
                val body = st.getString("json_$k", null) ?: continue
                val team = runCatching { JSONObject(body).optJSONObject("team") }.getOrNull() ?: continue
                val n = next(team, league(slug)?.name.orEmpty(), slug) ?: continue
                n.at = st.getLong("at_$k", 0L)
                st.edit().putBoolean("live_$k", n.state == "in").putLong("start_$k", n.start).apply()
                all.add(n)
            }
            // today's games of your teams, finished or not, from the leagues' scoreboards
            val todayStr = LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            val ids = followedTeams(act).map { it.second }.toSet()
            val todays = ArrayList<Next>()
            val generic = noFavorites()
            for (slug in boardSlugs()) {
                if (st.getString("sbday_$slug", null) != todayStr) continue
                val evs = runCatching { JSONObject(st.getString("sb_$slug", null) ?: "{}").optJSONArray("events") }.getOrNull() ?: continue
                for (i in 0 until evs.length()) {
                    val ev = evs.optJSONObject(i) ?: continue
                    // no favourites yet: every game of your leagues today, so the tile is never empty
                    if (!generic && teamIds(ev).none { it in ids }) continue
                    event(ev, league(slug)?.name.orEmpty(), slug)?.let {
                        it.at = st.getLong("sbat_$slug", 0L)
                        todays.add(it)
                    }
                }
            }
            val today = LocalDate.now()
            fun dayOf(n: Next) = Instant.ofEpochMilli(n.start).atZone(ZoneId.systemDefault()).toLocalDate()
            fun key(n: Next) = "${n.homeName}|${n.awayName}|${dayOf(n)}"
            // a game in both answers: keep the most advanced state
            fun rank(n: Next) = when (n.state) { "post" -> 2; "in" -> 1; else -> 0 }
            // same state in both: the newer answer wins (the minute and score move on)
            val merged = (todays + all + fightPages()).groupBy { key(it) }.values
                .map { same -> same.maxWithOrNull(compareBy<Next>({ rank(it) }, { it.at })) ?: same.first() }
                .sortedBy { it.start }
            val live = merged.filter { it.state == "in" }
            liveNow = live.isNotEmpty()
            val ofToday = merged.filter { dayOf(it) == today }
            val upcoming = merged.filter { it.state == "pre" && !dayOf(it).isBefore(today) }
            val soon = upcoming.filter { !dayOf(it).isAfter(today.plusDays(2)) }
            // live games first; else today's games (done or not); else the next two days; else only the very next one
            val shown = when {
                generic -> (live + ofToday.filter { it.state != "in" }).take(8)
                // live first, then the rest of today's favourites of every sport, in time order
                live.isNotEmpty() -> live + ofToday.filter { it.state != "in" }
                ofToday.isNotEmpty() -> ofToday
                soon.isNotEmpty() -> soon
                else -> upcoming.take(1)
            }
            val newPages = ArrayList<Pair<Next, Boolean>>()
            for (m in shown) {
                newPages.add(m to false)
                if (!small && m.state != "in" && m.venue.isNotBlank()) newPages.add(m to true)
            }
            val oldScores = pages.filter { !it.second }.associate { "${it.first.homeName}|${it.first.awayName}" to "${it.first.homeScore}-${it.first.awayScore}" }
            val cur = pages.getOrNull(idx)
            pages = newPages
            // stay on the same match if it is still there
            idx = cur?.let { c -> pages.indexOfFirst { it.first.homeName == c.first.homeName && it.first.awayName == c.first.awayName && it.second == c.second } }
                ?.takeIf { it >= 0 } ?: 0
            fill()
            // a goal: flip to that game
            val goal = pages.indexOfFirst { p ->
                !p.second && p.first.state == "in" &&
                    oldScores["${p.first.homeName}|${p.first.awayName}"]?.let { it != "${p.first.homeScore}-${p.first.awayScore}" } == true
            }
            if (goal >= 0 && goal != idx && isAttachedToWindow) flipNow(goal)
            if (pages.size > 1 && isAttachedToWindow) scheduleFlip()
        }

        private fun fill() {
            val page = pages.getOrNull(idx)
            if (page == null) {
                matchFace.visibility = VISIBLE
                placeFace.visibility = GONE
                league.text = if (noFavorites()) "sports" else "favorites"
                state.text = ""
                dot.visibility = GONE
                stopPulse()
                homeCrest.setImageDrawable(null)
                awayCrest.setImageDrawable(null)
                homeName.text = ""
                awayName.text = ""
                val none = noFavorites()
                val fetched = boardSlugs().any { store(act).getLong("sbat_$it", 0L) > 0 } || pages.isNotEmpty()
                center.text = "…"
                under.text = when {
                    !fetched && act.resumed -> "loading games…"
                    none -> "no games today · pick favorites on the sports page"
                    else -> "no match planned"
                }
                return
            }
            val (n, place) = page
            matchFace.visibility = if (place) GONE else VISIBLE
            placeFace.visibility = if (place) VISIBLE else GONE
            if (place) {
                placeHead.text = (if (n.state == "post") "played at · " else "where · ") + "${n.homeName} vs ${n.awayName}"
                stadium.text = n.venue
                city.text = n.place
                countdown.text = countdownText(n)
                return
            }
            val lc = Locale.getDefault()
            league.text = n.league.lowercase(lc)
            homeName.text = n.homeName
            awayName.text = n.awayName
            homeCrest.setImageDrawable(null)
            awayCrest.setImageDrawable(null)
            n.homeLogo?.let { crest(it, homeCrest) }
            n.awayLogo?.let { crest(it, awayCrest) }
            when (n.state) {
                "in" -> {
                    val det = n.detail.lowercase(lc)
                    state.text = when {
                        n.sport == FIGHT -> n.clock.ifBlank { "live" }
                        det.contains("half") || det == "ht" -> "half time"
                        n.clock.isNotBlank() -> minuteNow(n)
                        else -> "live"
                    }
                    dot.visibility = VISIBLE
                    startPulse()
                    center.text = if (n.sport == FIGHT) "vs" else "${n.homeScore ?: "0"} – ${n.awayScore ?: "0"}"
                    center.typeface = Typeface.DEFAULT
                    under.text = n.venue
                }
                "post" -> {
                    state.text = "final"
                    dot.visibility = GONE
                    stopPulse()
                    center.text = if (n.sport == FIGHT) "vs" else "${n.homeScore ?: ""} – ${n.awayScore ?: ""}"
                    center.typeface = light
                    under.text = dayText(n.start)
                }
                else -> {
                    state.text = ""
                    dot.visibility = GONE
                    stopPulse()
                    center.text = if (small) "vs" else DateFormat.getTimeFormat(act).format(Date(n.start))
                    center.typeface = light
                    under.text = dayText(n.start)
                }
            }
        }

        /**
         * The minute as ESPN gave it, moved on by the time since that answer ("61'" fetched two
         * minutes ago shows 63'), so it keeps running between fetches. Stoppage time ("45'+2'")
         * and anything odd is shown as given.
         */
        private fun minuteNow(n: Next): String {
            val m = Regex("^(\\d+)'?$").find(n.clock.trim()) ?: return n.clock
            val base = m.groupValues[1].toIntOrNull() ?: return n.clock
            if (n.at <= 0) return n.clock
            val more = ((System.currentTimeMillis() - n.at) / 60_000L).toInt().coerceIn(0, 10)
            val cap = if (base <= 45) 45 else if (base <= 90) 90 else 120
            return "${minOf(base + more, cap)}'"
        }

        private fun startPulse() {
            if (pulse != null) return
            pulse = android.animation.ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.2f).apply {
                duration = 700
                repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.REVERSE
                start()
            }
        }

        private fun stopPulse() {
            pulse?.cancel()
            pulse = null
            dot.alpha = 1f
        }

        private fun dayText(at: Long): String {
            val lc = Locale.getDefault()
            val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
            val today = LocalDate.now()
            return when (day) {
                today -> "today"
                today.plusDays(1) -> "tomorrow"
                today.minusDays(1) -> "yesterday"
                else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, lc).lowercase(lc) + " " + day.dayOfMonth + " " +
                    day.month.getDisplayName(TextStyle.FULL, lc).lowercase(lc)
            }
        }

        private fun countdownText(n: Next): String {
            if (n.state == "post") return dayText(n.start)
            val mins = (n.start - System.currentTimeMillis()) / 60_000L
            return when {
                mins <= 0 -> "kick-off now"
                mins < 60 -> "kick-off in $mins min"
                mins < 24 * 60 -> "kick-off in ${mins / 60} h ${mins % 60} min"
                else -> "kick-off in ${mins / (24 * 60)} d ${(mins / 60) % 24} h"
            }
        }

        private fun crest(url: String, into: ImageView) {
            if (!url.startsWith("http")) return
            into.tag = url
            crests.get(url)?.let {
                into.setImageBitmap(it)
                return
            }
            io.execute {
                val bmp = runCatching {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 8_000
                    c.readTimeout = 10_000
                    try {
                        val bytes = c.inputStream.use { it.readBytes() }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 })
                    } finally {
                        c.disconnect()
                    }
                }.getOrNull() ?: return@execute
                main.post {
                    crests.put(url, bmp)
                    if (into.tag == url) into.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun next(team: JSONObject, ourLeague: String, slug: String): Next? {
        val ev = team.optJSONArray("nextEvent")?.optJSONObject(0) ?: return null
        return event(ev, ourLeague, slug)
    }

    /** Ids of both teams in a scoreboard event. */
    private fun teamIds(ev: JSONObject): Set<String> {
        val cs = ev.optJSONArray("competitions")?.optJSONObject(0)?.optJSONArray("competitors") ?: return emptySet()
        return (0 until cs.length()).mapNotNull { cs.optJSONObject(it)?.optJSONObject("team")?.optString("id") }.toSet()
    }

    private fun event(ev: JSONObject, ourLeague: String, slug: String): Next? {
        val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val cs = comp.optJSONArray("competitors") ?: return null
        var home: JSONObject? = null
        var away: JSONObject? = null
        for (i in 0 until cs.length()) {
            val c = cs.optJSONObject(i) ?: continue
            if (c.optString("homeAway") == "away") away = c else home = c
        }
        val h = home ?: return null
        val a = away ?: return null
        val st = comp.optJSONObject("status") ?: ev.optJSONObject("status")
        val type = st?.optJSONObject("type")
        val start = runCatching { Instant.parse(fixIso(ev.optString("date"))).toEpochMilli() }.getOrNull() ?: return null
        val venue = comp.optJSONObject("venue")
        val addr = venue?.optJSONObject("address")
        val place = listOfNotNull(
            addr?.optString("city")?.takeIf { it.isNotBlank() },
            addr?.optString("country")?.takeIf { it.isNotBlank() },
        ).joinToString(", ")
        val lgName = ourLeague.ifBlank {
            comp.optJSONObject("league")?.optString("name").orEmpty()
        }
        fun name(c: JSONObject): String {
            val t = c.optJSONObject("team")
            return t?.optString("shortDisplayName").orEmpty().ifBlank { t?.optString("displayName").orEmpty() }
        }
        fun logo(c: JSONObject): String? {
            val t = c.optJSONObject("team") ?: return null
            return t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
                ?: t.optString("logo").takeIf { it.startsWith("http") }
        }
        return Next(
            type?.optString("state").orEmpty().ifBlank { "pre" },
            start,
            type?.optString("shortDetail").orEmpty(),
            st?.optString("displayClock").orEmpty(),
            name(h), name(a), logo(h), logo(a), score(h), score(a),
            venue?.optString("fullName").orEmpty(),
            place,
            lgName,
            ev.optString("id"),
            // a team's next game can be in another competition (Champions League for a LaLiga team)
            (ev.optJSONObject("league") ?: comp.optJSONObject("league"))?.optString("slug")
                ?.takeIf { s -> SportsPage.LEAGUES.any { it.slug == s } } ?: slug,
            league(slug)?.sport ?: "soccer",
            h.optJSONObject("team")?.optString("id").orEmpty(),
            a.optJSONObject("team")?.optString("id").orEmpty(),
            ev.optJSONArray("links")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") },
        )
    }

    /** The score is a plain string on scoreboards and an object with displayValue on team pages. */
    private fun score(c: JSONObject): String? {
        c.optJSONObject("score")?.let { o -> return o.optString("displayValue").takeIf { it.isNotBlank() } }
        return c.optString("score").takeIf { it.isNotBlank() }
    }

    private fun fixIso(s: String): String =
        if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode != 200) throw IllegalStateException("http ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
