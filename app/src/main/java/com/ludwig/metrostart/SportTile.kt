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
        /** ESPN's own name for the state, "STATUS_HALFTIME", "STATUS_POSTPONED"… */
        val type: String = "",
        val homeShort: String = "",
        val awayShort: String = "",
        val homeColor: Int? = null,
        val awayColor: Int? = null,
        val awayAlt: Int? = null,
        val goals: List<SportFacts.Goal> = emptyList(),
        /** Penalty shoot-out, "4–3", or empty. */
        val pens: String = "",
        /** False when the day is set but the kick-off time isn't yet. */
        val timed: Boolean = true,
        /** From a league's scoreboard (goals, colours), not from a team's own page. */
        val board: Boolean = false,
    ) {
        /** When ESPN gave this answer: the live minute moves on from there between fetches. */
        var at = 0L

        /** "postponed", "cancelled"… or null. */
        val off: String? get() = SportFacts.calledOff(type, detail)

        /** Its time has come but ESPN still says "not started". */
        fun starting(now: Long): Boolean =
            state == "pre" && timed && off == null && !SportFacts.delayed(type) && start <= now && now - start < 3 * 3_600_000L

        /** Being played or about to: worth asking ESPN about often. */
        fun hot(now: Long): Boolean = state == "in" || starting(now)

        fun soon(now: Long): Boolean = state == "pre" && start > now && start - now < 20 * 60_000L

        /** One game, whichever answer it came from. */
        val gameKey: String
            get() = if (eventId.isNotBlank()) "$sport:$eventId"
            else "$homeName|$awayName|${Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).toLocalDate()}"
    }

    /** Scoreboards already read, by league: (time of the answer, its games). Main thread only. */
    private val boards = HashMap<String, Pair<Long, List<Next>>>()

    /** When each address was last asked, so a refusal or a second tile never asks twice in a row. */
    private val asked = HashMap<String, Long>()

    /** Team colours seen so far, "sport:team id" to (first, second). */
    private val kits = java.util.concurrent.ConcurrentHashMap<String, Pair<Int?, Int?>>()

    /** Colours taken from a crest, for a team ESPN gave no colour for. */
    private val crestColors = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private const val LIVE_MS = 30_000L
    private const val SOON_MS = 60_000L
    private const val IDLE_MS = 20 * 60_000L


    /** The sport of a favourite fighter's bout on the tile (no score, "vs" in the middle). */
    private const val FIGHT = "fight"

    /**
     * The fight nights last fetched, shared by every sports tile and kept while Fenêtres runs
     * (a time saved on disk with the nights only in memory left a rebuilt tile with none for 30 minutes).
     */
    private var fightCache: List<Fights.Event> = emptyList()
    private var fightAt = 0L

    private val io = Executors.newFixedThreadPool(3)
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
        launchLook(act, i, tile)
        val ok = try {
            act.startFrom(i, tile, "no browser found")
        } finally {
            act.launchGlyph = null
            act.launchColor = null
        }
        if (!ok) act.pager.setPage(-2, true)
    }

    /**
     * Opens like an app tile does: a card in the browser's own tile colour with its icon in the
     * middle, never a stretched picture of the match text (Ludwig, Dec 23).
     */
    private fun launchLook(act: MainActivity, i: android.content.Intent, tile: View?) {
        if (tile == null) return
        val pkg = runCatching {
            act.packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        if (pkg != null && Browsers.isBrowser(act, pkg)) act.musicLaunchLook(pkg, tile)
        // no default browser picked (Android asks which one): a plain card in the tiles' colour
        if (act.launchGlyph == null) {
            act.launchGlyph = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            act.launchColor = act.accent
        }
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
        // the team colours stay still behind the faces while those flip
        val back = View(act)
        t.addView(back, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val v = TeamView(act, key, size, tw, th, back)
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
        private val back: View,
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
        /** Who scored, each side under its own team. */
        private val goalRow = LinearLayout(act)
        private val homeGoals = TextView(act)
        private val awayGoals = TextView(act)
        private var backColors: Pair<Int, Int>? = null
        /** Everything the tile knows about, shown or not: decides what to ask ESPN and how often. */
        private var known: List<Next> = emptyList()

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
        private val again = Runnable { update() }
        /** Back on Start after a while away: fetch only what got old meanwhile. */
        private val catchUp = Runnable { update() }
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
        private val middle = LinearLayout(act)
        private val tiny = TextView(act)
        /** Lines for the scorers: wide 3, large 4. On a medium tile only the last goal fits. */
        private val goalLines = if (wide) 3 else 4
        private val medium = size == 'm'
        private var centerFace: Typeface? = null

        init {
            cameraDistance = 8000 * d
            val pad = dp(if (small) 6 else 10)
            val h = th.toFloat()
            val crestSize = when {
                small -> (minOf(tw, th) * 0.36f).toInt()
                wide -> (h * 0.36f).toInt()
                else -> (h * 0.30f).toInt()
            }

            // ---- match face
            league.style(if (wide) h * 0.075f else h * 0.065f, false, 0xDD)
            // league left, minute right: a long league name makes room for the minute
            val stateRow = LinearLayout(act)
            stateRow.addView(league, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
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
            matchFace.addView(stateRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                setMargins(pad, pad - dp(2), pad, 0)
            })

            // crest  centre  crest, with the names under the crests
            val row = LinearLayout(act)
            row.gravity = Gravity.CENTER_VERTICAL
            fun side(crest: ImageView, name: TextView): LinearLayout {
                val c = LinearLayout(act)
                c.orientation = LinearLayout.VERTICAL
                c.gravity = Gravity.CENTER_HORIZONTAL
                crest.scaleType = ImageView.ScaleType.FIT_CENTER
                // as wide as its column: a long score makes the crest smaller, never cuts it
                c.addView(crest, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, crestSize))
                name.style(if (wide) h * 0.08f else h * 0.068f, true)
                name.gravity = Gravity.CENTER
                name.setPadding(0, dp(4), 0, 0)
                if (!small) c.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                return c
            }
            center.style(h * 0.2f, true)
            center.gravity = Gravity.CENTER
            row.addView(side(homeCrest, homeName), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (!small) row.addView(center, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(side(awayCrest, awayName), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            // the crests, then (small tile only) the score and the minute under them
            middle.orientation = LinearLayout.VERTICAL
            middle.gravity = Gravity.CENTER_HORIZONTAL
            middle.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (small) {
                middle.addView(center, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
                tiny.style(h * 0.125f, false, 0xEE)
                tiny.gravity = Gravity.CENTER
                middle.addView(tiny, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            matchFace.addView(middle, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                setMargins(pad, 0, pad, 0)
            })

            under.style(if (wide) h * 0.075f else h * 0.065f, true, 0xDD)
            under.gravity = Gravity.CENTER
            under.setPadding(pad, 0, pad, pad - dp(2))
            matchFace.addView(under, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            for (g in listOf(homeGoals, awayGoals)) {
                g.style(if (wide) h * 0.07f else h * 0.045f, false, 0xEE)
                g.setSingleLine(false)
                g.maxLines = goalLines
                g.gravity = Gravity.CENTER_HORIZONTAL
                goalRow.addView(g, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            goalRow.setPadding(pad, 0, pad, pad - dp(2))
            goalRow.visibility = GONE
            matchFace.addView(goalRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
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
            update()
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

        /**
         * Shows the saved answers at once, then asks ESPN for what is due. Only a league with a game
         * on (or about to start) is asked every half minute; everything else every 20 minutes.
         * Asking for all leagues and cups each time made ESPN refuse the phone, and the score stood still.
         */
        private fun update() {
            main.removeCallbacks(again)
            val st = store(act)
            Espn.init(act)
            val teams = followedTeams(act)
            rebuild()
            val now = System.currentTimeMillis()
            val today = LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            val slugs = boardSlugs()
            var planned = IDLE_MS
            /** Looks again in [ms] when that is earlier than planned (an answer brought a live game). */
            fun sooner(ms: Long) {
                if (ms >= planned || !isAttachedToWindow || !act.resumed) return
                planned = ms
                main.removeCallbacks(again)
                main.postDelayed(again, ms)
            }
            /** Old enough, and not asked a moment ago. */
            fun due(name: String, at: Long, wait: Long): Boolean {
                val since = minOf(now - at, now - (asked[name] ?: 0L))
                return since < 0L || since >= wait * 9 / 10
            }
            fun ask(name: String, url: String, wait: Long, save: (String, Long) -> Unit) {
                asked[name] = now
                io.execute {
                    val body = runCatching { get(url) }.getOrNull()
                    // when ESPN refuses, this is an older saved answer: keep its own time, not now
                    val at = if (body == null) 0L else Espn.answeredAt(url)
                    main.post {
                        if (body != null) {
                            save(body, at)
                            if (isAttachedToWindow) rebuild()
                            sooner(waitFor(known))
                        }
                        if (System.currentTimeMillis() - at > SOON_MS) {
                            // no connection, or only the saved copy: try again in a minute, not in twenty
                            asked[name] = System.currentTimeMillis() - wait + minOf(wait, SOON_MS)
                            sooner(minOf(wait, SOON_MS))
                        }
                    }
                }
            }
            if (act.resumed) { // screen off or another app open: no network, it catches up on return
                // the games of your teams on every league's scoreboard: score, minute, goals, colours
                for (slug in slugs) {
                    val lg = league(slug) ?: continue
                    val games = known.filter { it.slug == slug }
                    val wait = waitFor(games)
                    val at = if (st.getString("sbday_$slug", null) == today) st.getLong("sbat_$slug", 0L) else 0L
                    val name = "sb_$slug"
                    if (!due(name, at, wait)) continue
                    // ESPN's plain scoreboard can still be on another day: then ask for the game's own day
                    val on = boards[slug]?.second.orEmpty().map { it.eventId }.toSet()
                    val missing = games.firstOrNull { (it.hot(now) || it.soon(now)) && it.eventId !in on }
                    val day = missing?.let {
                        "?dates=" + Instant.ofEpochMilli(it.start).atZone(ZoneId.of("America/New_York")).toLocalDate()
                            .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                    }.orEmpty()
                    ask(name, "https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/$slug/scoreboard$day", wait) { body, t ->
                        st.edit().putString("sb_$slug", body).putString("sbday_$slug", today).putLong("sbat_$slug", t).apply()
                    }
                }
                // each team's own next game (days away, or in a competition with no scoreboard here)
                for ((slug, id, _) in teams) {
                    val lg = league(slug) ?: continue
                    val k = "$slug:$id"
                    // a game a scoreboard already follows doesn't need the team page as well
                    val alone = known.filter { !it.board && it.sport == lg.sport && (it.homeId == id || it.awayId == id) }
                    val wait = waitFor(alone)
                    if (!due("json_$k", st.getLong("at_$k", 0L), wait)) continue
                    ask("json_$k", "https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/$slug/teams/$id", wait) { body, t ->
                        st.edit().putString("json_$k", body).putLong("at_$k", t).apply()
                    }
                }
            }
            val wait = waitFor(known).let { if (liveNow) minOf(it, LIVE_MS) else it }
            planned = wait
            // favourite fighters: the UFC cards and boxing nights, kept like the teams' answers
            // fights: your fighters' bouts, or today's big night for everyone (boxing and UFC)
            if (act.resumed) {
                val fightLive = pages.any { it.first.sport == FIGHT && it.first.state == "in" }
                val fightWait = if (fightLive) 60_000L else 30 * 60_000L
                val age = System.currentTimeMillis() - fightAt
                if (age > fightWait || fightCache.isEmpty() && age > 60_000L) {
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

        /** How long an answer with these games stays good. */
        private fun waitFor(games: List<Next>): Long {
            val now = System.currentTimeMillis()
            return when {
                games.any { it.hot(now) } -> LIVE_MS
                games.any { it.soon(now) } -> SOON_MS
                else -> IDLE_MS
            }
        }

        /** A league's saved scoreboard, read once per answer (reading them all again and again was slow). */
        private fun board(slug: String): List<Next> {
            val st = store(act)
            val at = st.getLong("sbat_$slug", 0L)
            boards[slug]?.let { if (it.first == at) return it.second }
            val evs = runCatching { JSONObject(st.getString("sb_$slug", null) ?: "{}").optJSONArray("events") }.getOrNull()
            val out = ArrayList<Next>()
            for (i in 0 until (evs?.length() ?: 0)) {
                val ev = evs?.optJSONObject(i) ?: continue
                runCatching { event(ev, league(slug)?.name.orEmpty(), slug, true) }.getOrNull()?.let {
                    it.at = at
                    out.add(it)
                }
            }
            boards[slug] = at to out
            return out
        }

        private fun rebuild() {
            val st = store(act)
            val now = System.currentTimeMillis()
            val all = ArrayList<Next>()
            for ((slug, id, _) in followedTeams(act)) {
                val k = "$slug:$id"
                val body = st.getString("json_$k", null) ?: continue
                val team = runCatching { JSONObject(body).optJSONObject("team") }.getOrNull() ?: continue
                league(slug)?.let { learn(it.sport, id, team) }
                val n = runCatching { next(team, league(slug)?.name.orEmpty(), slug) }.getOrNull() ?: continue
                n.at = st.getLong("at_$k", 0L)
                all.add(n)
            }
            // today's games of your teams, finished or not, from the leagues' scoreboards
            val todayStr = LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            // a team's number is only unique inside its sport (10 is a hockey club and a basketball club)
            val ids = followedTeams(act).map { (league(it.first)?.sport ?: "soccer") + ":" + it.second }.toSet()
            val todays = ArrayList<Next>()
            val generic = noFavorites()
            for (slug in boardSlugs()) {
                if (st.getString("sbday_$slug", null) != todayStr) continue
                // no favourites yet: every game of your leagues today, so the tile is never empty
                todays += board(slug).filter { generic || "${it.sport}:${it.homeId}" in ids || "${it.sport}:${it.awayId}" in ids }
            }
            val today = LocalDate.now()
            fun dayOf(n: Next) = Instant.ofEpochMilli(n.start).atZone(ZoneId.systemDefault()).toLocalDate()
            // a game in both answers: keep the most advanced state
            fun rank(n: Next) = when (n.state) { "post" -> 2; "in" -> 1; else -> 0 }
            // same state in both: the newer answer wins (the minute and score move on), but the
            // scoreboard, which has the goals, wins over a team page only a moment newer
            fun age(n: Next) = n.at + if (n.board) 2 * 60_000L else 0L
            known = (todays + all).groupBy { it.gameKey }.values
                .map { same -> same.maxWithOrNull(compareBy<Next>({ rank(it) }, { age(it) })) ?: same.first() }
                // an old saved "live" game that ended long ago, never updated since
                .filterNot { it.state == "in" && now - it.start > 8 * 3_600_000L && now - it.at > SportFacts.OLD_MS }
            val merged = (known + fightPages()).sortedBy { it.start }
            val live = merged.filter { it.state == "in" }
            liveNow = live.isNotEmpty()
            // a late game that ended after midnight still counts as today's for a few hours
            val ofToday = merged.filter { dayOf(it) == today || (it.state == "post" && it.start <= now && now - it.start < 6 * 3_600_000L) }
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
            val oldScores = pages.filter { !it.second }.associate { it.first.gameKey to "${it.first.homeScore}-${it.first.awayScore}" }
            val cur = pages.getOrNull(idx)
            pages = newPages
            // stay on the same match if it is still there
            idx = cur?.let { c -> pages.indexOfFirst { it.first.gameKey == c.first.gameKey && it.second == c.second } }
                ?.takeIf { it >= 0 } ?: 0
            fill()
            // a goal: flip to that game
            val goal = pages.indexOfFirst { p ->
                !p.second && p.first.state == "in" &&
                    oldScores[p.first.gameKey]?.let { it != "${p.first.homeScore}-${p.first.awayScore}" } == true
            }
            if (goal >= 0 && goal != idx && isAttachedToWindow) flipNow(goal)
            else if (goal >= 0 && act.resumed && act.motion) {
                // a goal in the game on the tile: the score gives one small jump
                center.animate().cancel()
                center.scaleX = 1.35f
                center.scaleY = 1.35f
                center.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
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
                homeCrest.tag = null
                awayCrest.tag = null
                homeName.text = ""
                awayName.text = ""
                tiny.text = ""
                goalRow.visibility = GONE
                under.visibility = if (small) GONE else VISIBLE
                paintBack(null)
                val none = noFavorites()
                val fetched = boardSlugs().any { store(act).getLong("sbat_$it", 0L) > 0 } || pages.isNotEmpty()
                centerText("…", 1f, light)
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
            paintBack(n)
            if (place) {
                placeHead.text = (if (n.state == "post") "played at · " else "where · ") + "${n.homeName} vs ${n.awayName}"
                stadium.text = n.venue
                city.text = n.place
                countdown.text = countdownText(n)
                return
            }
            val lc = Locale.getDefault()
            league.text = n.league.lowercase(lc)
            homeName.text = if (medium) n.homeShort.ifBlank { n.homeName } else n.homeName
            awayName.text = if (medium) n.awayShort.ifBlank { n.awayName } else n.awayName
            showCrest(n.homeLogo, homeCrest)
            showCrest(n.awayLogo, awayCrest)
            val now = System.currentTimeMillis()
            val fight = n.sport == FIGHT
            val off = if (fight) null else n.off
            // no number from ESPN is no number here, never a made-up 0
            val score = if (n.homeScore != null && n.awayScore != null) "${n.homeScore} – ${n.awayScore}" else "vs"
            val kickOff = when {
                fight && small -> "vs"
                n.timed -> DateFormat.getTimeFormat(act).format(Date(n.start))
                else -> "vs"
            }
            var pulsing = false
            when {
                off != null -> {
                    state.text = off
                    // a game stopped halfway keeps its score, one never played has none
                    centerText(if (off == "suspended" || off == "abandoned") score else "vs", 1f, light)
                    under.text = dayText(n.start)
                }
                n.state == "in" -> {
                    val old = !fight && n.at > 0L && now - n.at > SportFacts.OLD_MS
                    state.text = when {
                        fight -> n.clock.ifBlank { "live" }
                        old -> "as of " + DateFormat.getTimeFormat(act).format(Date(n.at))
                        else -> SportFacts.live(n.sport, n.type, n.detail, n.clock, n.at, now)
                    }
                    pulsing = !old
                    centerText(if (fight) "vs" else score, 1.4f, Typeface.DEFAULT)
                    under.text = n.venue
                }
                n.state == "post" -> {
                    state.text = if (n.pens.isNotBlank()) "final · ${n.pens} pens" else SportFacts.finished(n.detail)
                    centerText(if (fight) "vs" else score, 1.4f, light)
                    under.text = dayText(n.start)
                }
                n.starting(now) -> {
                    state.text = "starting"
                    pulsing = true
                    centerText(kickOff, 1f, light)
                    under.text = n.venue
                }
                else -> {
                    state.text = if (SportFacts.delayed(n.type)) "delayed" else if (!n.timed) "time not set" else ""
                    centerText(kickOff, 1f, light)
                    under.text = dayText(n.start)
                }
            }
            dot.visibility = if (pulsing) VISIBLE else GONE
            if (pulsing && !small) startPulse() else stopPulse()
            tiny.text = if (n.state == "pre" && off == null && !pulsing) shortDay(n.start) else state.text
            showGoals(n)
        }

        /** The middle text: [k] times the normal size, smaller when it is long ("112 – 108"). */
        private fun centerText(s: String, k: Float, face: Typeface) {
            val base = if (small) 0.17f else if (wide) 0.2f else 0.105f
            val long = when {
                s.length <= 5 -> 1f
                s.length <= 7 -> 0.8f
                else -> 0.6f
            }
            // a wide tile has the room for a kick-off time at full size
            val fit = if (wide && k == 1f) 1f else long
            if (centerFace !== face) {
                // only on a change: the tile styles swap in their own font after this
                centerFace = face
                center.typeface = face
            }
            center.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, th * base * k * fit)
            center.text = s
        }

        /** The scorers at the bottom, home left and away right; they take the place of the stadium line. */
        private fun showGoals(n: Next) {
            val (h, a) = if (n.goals.isEmpty() || n.off != null) emptyList<SportFacts.Goal>() to emptyList()
            else SportFacts.sides(n.goals, n.homeId, n.awayId, n.homeScore?.toIntOrNull())
            val any = !small && (h.isNotEmpty() || a.isNotEmpty())
            if (any && medium) {
                n.goals.lastOrNull()?.let { under.text = SportFacts.scorers(listOf(it), 1) }
            } else if (any) {
                homeGoals.text = SportFacts.scorers(h, goalLines)
                awayGoals.text = SportFacts.scorers(a, goalLines)
            }
            val rows = any && !medium
            goalRow.visibility = if (rows) VISIBLE else GONE
            under.visibility = if (small || rows) GONE else VISIBLE
            // the crests and score sit in the middle of what the bottom lines leave free
            val lp = middle.layoutParams as? LayoutParams ?: return
            val lines = if (rows) maxOf(homeGoals.text.count { it == '\n' }, awayGoals.text.count { it == '\n' }) + 1 else 1
            val bottom = if (small || lines < 2) 0 else ((lines - 1) * homeGoals.textSize * 1.2f).toInt()
            if (lp.bottomMargin != bottom) {
                lp.bottomMargin = bottom
                middle.layoutParams = lp
            }
        }

        private fun shortDay(at: Long): String {
            val lc = Locale.getDefault()
            val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
            return if (day == LocalDate.now()) "today"
            else day.dayOfWeek.getDisplayName(TextStyle.SHORT, lc).lowercase(lc).trimEnd('.') + " " + day.dayOfMonth
        }

        /**
         * Both teams' colours behind the match, home left and away right, meeting in a dark middle.
         * A fight, or a game with no known colour, keeps the tile's own colour.
         */
        private fun paintBack(n: Next?) {
            val pair = if (n == null || n.sport == FIGHT) null else {
                val hk = kits["${n.sport}:${n.homeId}"]
                val ak = kits["${n.sport}:${n.awayId}"]
                TeamTint.pair(
                    n.homeColor ?: hk?.first ?: n.homeLogo?.let { crestColors[it] },
                    n.awayColor ?: ak?.first ?: n.awayLogo?.let { crestColors[it] },
                    n.awayAlt ?: ak?.second,
                )
            }
            if (pair == backColors && (pair == null) == (back.background == null)) return
            backColors = pair
            // white writing on the team colours, also in the light nothing style
            setTag(R.id.metro_tint, if (pair == null) null else NothingColors.INK_LIGHT)
            if (pair == null) {
                back.background = null
                return
            }
            // frosted glass still shows through
            val alpha = if (act.glass && !NothingLook.enabled) 0xB0 else 0xFF
            back.background = TeamTint.drawable(pair, alpha = alpha)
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
            n.off?.let { return it }
            if (n.state == "post" || !n.timed) return dayText(n.start)
            val mins = (n.start - System.currentTimeMillis()) / 60_000L
            return when {
                mins <= 0 -> "kick-off now"
                mins < 60 -> "kick-off in $mins min"
                mins < 24 * 60 -> "kick-off in ${mins / 60} h ${mins % 60} min"
                else -> "kick-off in ${mins / (24 * 60)} d ${(mins / 60) % 24} h"
            }
        }

        /** Clears the crest only when another one comes in, so a refresh never blinks. */
        private fun showCrest(url: String?, into: ImageView) {
            if (url != null && into.tag == url && into.drawable != null) return
            into.setImageDrawable(null)
            into.tag = null
            if (url != null) crest(url, into)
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
                val tone = runCatching { TileColors.fromIcon(android.graphics.drawable.BitmapDrawable(act.resources, bmp)) }.getOrNull()
                main.post {
                    crests.put(url, bmp)
                    if (tone != null) crestColors[url] = tone
                    if (into.tag == url) {
                        into.setImageBitmap(bmp)
                        paintBack(pages.getOrNull(idx)?.first)
                    }
                }
            }
        }
    }

    private fun next(team: JSONObject, ourLeague: String, slug: String): Next? {
        val ev = team.optJSONArray("nextEvent")?.optJSONObject(0) ?: return null
        return event(ev, ourLeague, slug)
    }

    /** Remembers a team's colours from any answer that has them. */
    private fun learn(sport: String, id: String, team: JSONObject) {
        val first = TeamTint.hex(team.optString("color")) ?: return
        kits["$sport:$id"] = first to TeamTint.hex(team.optString("alternateColor"))
    }

    private fun event(ev: JSONObject, ourLeague: String, slug: String, board: Boolean = false): Next? {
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
        val sport = league(slug)?.sport ?: "soccer"
        for (c in listOf(h, a)) c.optJSONObject("team")?.let { learn(sport, it.optString("id"), it) }
        fun short(c: JSONObject) = c.optJSONObject("team")?.optString("abbreviation").orEmpty()
        fun color(c: JSONObject, k: String) = TeamTint.hex(c.optJSONObject("team")?.optString(k))
        fun pens(c: JSONObject) = c.optString("shootoutScore").takeIf { it.isNotBlank() }
        val hp = pens(h)
        val ap = pens(a)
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
            sport,
            h.optJSONObject("team")?.optString("id").orEmpty(),
            a.optJSONObject("team")?.optString("id").orEmpty(),
            ev.optJSONArray("links")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") },
            type = type?.optString("name").orEmpty(),
            homeShort = short(h),
            awayShort = short(a),
            homeColor = color(h, "color"),
            awayColor = color(a, "color"),
            awayAlt = color(a, "alternateColor"),
            goals = if (sport == "soccer") SportFacts.goals(comp) else emptyList(),
            // only a real shoot-out: some answers carry 0 and 0 on every game
            pens = if (hp != null && ap != null && hp != ap) "$hp–$ap" else "",
            timed = comp.optBoolean("timeValid", ev.optBoolean("timeValid", true)),
            board = board,
        )
    }

    /** The score is a plain string on scoreboards and an object with displayValue on team pages. */
    private fun score(c: JSONObject): String? {
        c.optJSONObject("score")?.let { o -> return o.optString("displayValue").takeIf { it.isNotBlank() } }
        return c.optString("score").takeIf { it.isNotBlank() }
    }

    private fun fixIso(s: String): String =
        if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s

    private fun get(url: String): String = Espn.get(null, url)
}
