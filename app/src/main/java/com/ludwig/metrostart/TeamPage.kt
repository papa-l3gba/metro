package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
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
import org.json.JSONObject
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Tap a club's logo on the sports page: its next games, last results, place in the table and
 * players, full screen like the match card. Everything is ESPN's public data, each part loads on
 * its own, so one that fails only leaves its own "tap to try again".
 */
object TeamPage {

    private const val SHORT = 5
    private const val MINUTE = 60_000L

    private val io = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    fun show(act: MainActivity, page: SportsPage, league: SportsPage.League, side: SportsPage.Side) {
        if (side.id.isBlank()) return
        fun dp(v: Int) = (v * act.density).toInt()
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        val scroll = ScrollView(act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        MatchCard.underStatusBar(act, scroll)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(16), dp(22), dp(40))
        scroll.addView(col)

        val top = MatchCard.text(act, league.name.uppercase(Locale.getDefault()), 14f, false)
        top.alpha = 0.7f
        col.addView(top)

        // crest, name, place in the table
        val head = LinearLayout(act)
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(14), dp(12), dp(14), dp(12))
        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        head.addView(crest, LinearLayout.LayoutParams(dp(64), dp(64)).apply { rightMargin = dp(16) })
        side.logo?.let { page.loadCrest(it, crest, 2) }
        val names = LinearLayout(act)
        names.orientation = LinearLayout.VERTICAL
        names.addView(MatchCard.text(act, side.name, 32f, true))
        val place = MatchCard.text(act, "", 15f, false)
        place.setTextColor(MainActivity.DIM_TEXT)
        names.addView(place)
        head.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        /** The club's own league, known once its team answer is here (a cup game opens the page too). */
        var home = league
        val follow = MatchCard.text(act, "", 18f, false)
        follow.setTextColor(NothingLook.textAccentOr(act.accent))
        follow.setPadding(0, dp(8), dp(24), dp(8))
        fun followText() {
            follow.text = if (page.isFollowed(league, side.id)) "★ in your favorites" else "+ add to favorites"
        }
        followText()
        follow.setOnClickListener {
            // favorites only know the leagues of the sports page
            val known = SportsPage.LEAGUES.firstOrNull { it.slug == home.slug } ?: league
            page.toggleFollow(known, side)
            followText()
        }
        col.addView(follow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun part(title: String): LinearLayout {
            col.addView(MatchCard.section(act, title))
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.addView(note(act, "loading…"))
            col.addView(box)
            return box
        }
        val nextBox = part("next games")
        val lastBox = part("last results")
        val tableBox = part("table")
        val squadBox = part("players")

        /** Runs [work] in the background and [draw]s it in [box]; a failure offers another try there. */
        fun <T : Any> fill(box: LinearLayout, work: () -> T, draw: (T) -> Unit) {
            io.execute {
                val got = runCatching(work).getOrNull()
                main.post {
                    if (!dlg.isShowing) return@post
                    box.removeAllViews()
                    val drawn = got != null && runCatching { draw(got) }.isSuccess
                    if (!drawn) {
                        box.removeAllViews()
                        box.addView(note(act, "couldn't load this, tap to try again").apply {
                            setOnClickListener {
                                text = "loading…"
                                setOnClickListener(null)
                                fill(box, work, draw)
                            }
                        })
                    }
                }
            }
        }

        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.show()
        CardMotion.rise(scroll)

        val soccer = league.sport == "soccer"
        // "all" answers for every competition the club plays in, not only the league
        val base = "https://site.api.espn.com/apis/site/v2/sports/${league.sport}/${if (soccer) "all" else league.slug}/teams/${side.id}"

        val gameLeague = { ev: JSONObject ->
            val l = ev.optJSONObject("league")
            val slug = l?.optString("slug").orEmpty()
            SportsPage.LEAGUES.firstOrNull { it.slug == slug }
                ?: if (!soccer || slug.isBlank()) league else SportsPage.League("soccer", slug, l?.optString("name").orEmpty().ifBlank { league.name })
        }
        fun games(url: String, fresh: Long) = page.parse(league, Espn.get(act, url, fresh), gameLeague)
        fun called(m: SportsPage.Match) = m.detail.contains("postp", true) || m.detail.contains("canc", true)

        fill(nextBox, { games(if (soccer) "$base/schedule?fixture=true" else "$base/schedule", 10 * MINUTE) }) { all ->
            val now = System.currentTimeMillis()
            val list = all.filter { it.state != "post" && !called(it) && (it.state == "in" || it.start > now - 3 * 60 * MINUTE) }.sortedBy { it.start }
            folded(act, nextBox, list, "no games planned") { game(act, page, it, side.id) }
        }
        fill(lastBox, { games("$base/schedule", 10 * MINUTE) }) { all ->
            val list = all.filter { it.state == "post" && !called(it) }.sortedByDescending { it.start }
            folded(act, lastBox, list, "no results yet this season") { game(act, page, it, side.id) }
        }

        // the team itself first: it says which league the club belongs to, for the table and the squad
        io.execute {
            val team = runCatching { JSONObject(Espn.get(act, base, 6 * 60 * MINUTE)).optJSONObject("team") }.getOrNull()
            val slug = team?.optJSONObject("defaultLeague")?.optString("slug").orEmpty()
            val own = if (!soccer || slug.isBlank() || slug == league.slug) league else {
                SportsPage.LEAGUES.firstOrNull { it.slug == slug }
                    ?: SportsPage.League("soccer", slug, team?.optJSONObject("defaultLeague")?.optString("name").orEmpty().ifBlank { league.name })
            }
            val color = MatchCard.hexColor(team?.optString("color")) ?: MatchCard.hexColor(team?.optString("alternateColor"))
            val club = team?.optString("displayName").orEmpty().ifBlank { side.name }
            val logo = team?.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
            main.post {
                if (!dlg.isShowing) return@post
                home = own
                top.text = own.name.uppercase(Locale.getDefault())
                // the club's colour behind its name, like behind its matches
                head.background = GradientDrawable().apply {
                    setColor(page.flat(TeamTint.pair(color, null, null)?.first))
                    cornerRadius = Corners.inner(act)
                }
                place.setTextColor(0xCCFFFFFF.toInt())
                (side.logo ?: logo)?.let { page.loadLogo(it, crest) }

                fill(tableBox, {
                    page.standings.parse(own, JSONObject(Espn.get(act, "https://site.api.espn.com/apis/v2/sports/${own.sport}/${own.slug}/standings", 10 * MINUTE)))
                }) { groups ->
                    val g = groups.firstOrNull { x -> x.rows.any { it.id == side.id } }
                    if (g == null) {
                        tableBox.addView(note(act, "no table for this team"))
                    } else {
                        val at = g.rows.indexOfFirst { it.id == side.id }
                        val me = g.rows[at]
                        val pts = me.values.lastOrNull()?.takeIf { g.heads.lastOrNull() == "Pts" }?.let { " · $it pts" }.orEmpty()
                        val where = if (groups.size > 1 && g.name.isNotBlank()) g.name else own.name
                        place.text = "${TeamData.ordinal(me.rank)} in ${where.lowercase(Locale.getDefault())}$pts"
                        tableBox.addView(page.standings.line(null, "#", null, "team", g.heads, null, head = true))
                        for (r in TeamData.around(g.rows, at)) {
                            val mine = r.id == side.id
                            val v = page.standings.line(r.noteColor, r.rank.toString(), r.logo, r.name, r.values, if (mine) NothingLook.textAccentOr(act.accent) else null, head = false)
                            if (!mine) v.setOnClickListener { show(act, page, own, SportsPage.Side(r.id, r.name, null, r.logo, false)) }
                            tableBox.addView(v)
                        }
                    }
                }
                fill(squadBox, {
                    TeamData.squad(JSONObject(Espn.get(act, "https://site.api.espn.com/apis/site/v2/sports/${own.sport}/${own.slug}/teams/${side.id}/roster", 6 * 60 * MINUTE)))
                }) { groups ->
                    if (groups.isEmpty()) squadBox.addView(note(act, "no player list for this team"))
                    for ((name, players) in groups) {
                        squadBox.addView(MatchCard.text(act, name, 15f, false).apply {
                            setTextColor(MainActivity.DIM_TEXT)
                            setPadding(0, dp(10), 0, dp(4))
                        })
                        for (p in players) squadBox.addView(player(act, page, own, club, color, p))
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ drawing

    private fun note(act: MainActivity, s: String) = MatchCard.text(act, s, 16f, true).apply {
        setTextColor(MainActivity.DIM_TEXT)
        setPadding(0, (4 * act.density).toInt(), 0, (8 * act.density).toInt())
    }

    /** The first five, and "show more" for the rest (up to twenty). */
    private fun <T> folded(act: MainActivity, box: LinearLayout, list: List<T>, none: String, view: (T) -> View) {
        if (list.isEmpty()) {
            box.addView(note(act, none))
            return
        }
        for (x in list.take(SHORT)) box.addView(view(x))
        val rest = list.drop(SHORT).take(15)
        if (rest.isEmpty()) return
        box.addView(note(act, "show more").apply {
            setPadding(0, (10 * act.density).toInt(), (24 * act.density).toInt(), (10 * act.density).toInt())
            setOnClickListener {
                box.removeView(this)
                for (x in rest) box.addView(view(x))
            }
        })
    }

    /** One game from this club's side: the day, the opponent, then the time or the score with W, D or L. */
    private fun game(act: MainActivity, page: SportsPage, m: SportsPage.Match, teamId: String): View {
        fun dp(v: Int) = (v * act.density).toInt()
        val lc = Locale.getDefault()
        val atHome = m.home.id == teamId
        val us = if (atHome) m.home else m.away
        val opp = if (atHome) m.away else m.home
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(6), 0, dp(6))

        val day = MatchCard.text(act, DateFormat.format(DateFormat.getBestDateTimePattern(lc, "dMMM"), m.start).toString().lowercase(lc), 14f, false)
        day.setTextColor(MainActivity.DIM_TEXT)
        row.addView(day, LinearLayout.LayoutParams(dp(62), ViewGroup.LayoutParams.WRAP_CONTENT))

        val crest = ImageView(act)
        crest.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(crest, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(12) })
        opp.logo?.let { page.loadCrest(it, crest) }
        if (opp.id.isNotBlank()) crest.setOnClickListener { show(act, page, m.league, opp) }

        val mid = LinearLayout(act)
        mid.orientation = LinearLayout.VERTICAL
        mid.addView(MatchCard.text(act, (if (atHome) "vs " else "at ") + opp.name, 18f, true))
        mid.addView(MatchCard.text(act, m.league.name.lowercase(lc), 12f, false).apply { setTextColor(MainActivity.DIM_TEXT) })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val right = MatchCard.text(act, "", 17f, false)
        right.setPadding(dp(8), 0, 0, 0)
        when (m.state) {
            "pre" -> {
                right.text = if (m.timeSet) DateFormat.getTimeFormat(act).format(Date(m.start)) else "time tbd"
                right.textSize = 15f
                right.setTextColor(if (m.timeSet) Color.WHITE else MainActivity.DIM_TEXT)
            }
            "in" -> {
                right.text = "live ${us.score ?: "0"}–${opp.score ?: "0"}"
                right.setTextColor(NothingLook.textAccentOr(act.accent))
            }
            else -> right.text = "${us.score.orEmpty()}–${opp.score.orEmpty()}"
        }
        row.addView(right)
        if (m.state == "post") {
            val r = result(us, opp)
            row.addView(TextView(act).apply {
                text = r
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = 3 * act.density
                    // the same three colours as the form row of the match card
                    setColor(if (r == "W") 0xFF2E7D32.toInt() else if (r == "L") 0xFFC62828.toInt() else 0xFF616161.toInt())
                }
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { leftMargin = dp(10) })
        }
        row.setOnClickListener { MatchCard.show(act, page, m) }
        return row
    }

    /** ESPN's winner flag also knows shoot-outs; without one the score decides. */
    internal fun result(us: SportsPage.Side, opp: SportsPage.Side): String {
        val a = us.score?.toIntOrNull()
        val b = opp.score?.toIntOrNull()
        return when {
            us.winner -> "W"
            opp.winner -> "L"
            a == null || b == null || a == b -> "D"
            else -> if (a > b) "W" else "L"
        }
    }

    private fun player(act: MainActivity, page: SportsPage, lg: SportsPage.League, club: String, color: Int?, p: TeamData.Player): View {
        fun dp(v: Int) = (v * act.density).toInt()
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(5), 0, dp(5))
        row.addView(
            face(act, page, lg, p.id, p.name, club, p.jersey, p.photo, color),
            LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) },
        )
        val mid = LinearLayout(act)
        mid.orientation = LinearLayout.VERTICAL
        mid.addView(MatchCard.text(act, p.name, 18f, true))
        if (p.line.isNotBlank()) mid.addView(MatchCard.text(act, p.line, 13f, false).apply { setTextColor(MainActivity.DIM_TEXT) })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (p.jersey.isNotBlank()) {
            row.addView(MatchCard.text(act, p.jersey, 18f, true).apply {
                setTextColor(MainActivity.DIM_TEXT)
                setPadding(dp(8), 0, 0, 0)
            })
        }
        return row
    }

    /** A round face, with the shirt number on the club's colour until (or unless) a picture is found. */
    internal fun face(
        act: MainActivity, page: SportsPage, lg: SportsPage.League,
        id: String, name: String, club: String, jersey: String, photo: String?, color: Int?,
    ): View {
        val box = FrameLayout(act)
        val fill = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val num = TextView(act)
        num.text = jersey
        num.gravity = Gravity.CENTER
        num.textSize = 15f
        MatchCard.paintNumber(num, color ?: 0xFF3A3A3A.toInt())
        box.addView(num, fill)
        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFDADADA.toInt()) }
        img.clipToOutline = true
        img.visibility = View.INVISIBLE
        box.addView(img, FrameLayout.LayoutParams(fill))
        if (lg.sport == "soccer") {
            // the same faces as the match card: current club shirt only
            PlayerPhotos.load(act, id, name, club) { bmp ->
                if (bmp != null) {
                    img.setImageBitmap(bmp)
                    img.visibility = View.VISIBLE
                }
            }
        } else if (photo != null) {
            page.loadCrest(photo, img, 2) { img.visibility = View.VISIBLE }
        }
        return box
    }
}
