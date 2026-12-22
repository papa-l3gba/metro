package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The "fights" pivot of the sports page: UFC and boxing. UFC is ESPN's public MMA scoreboard
 * (every bout of each card, records, results and how they ended). Boxing is TheSportsDB's boxing
 * league, gathered every few hours by CI into fights.json on the fights-data branch (ESPN has no
 * boxing feed, and TheSportsDB's free key is too slow to ask day by day on the phone).
 * Live first, then what's coming, then the last month's results. Tap an event for its card.
 */
class Fights(private val act: MainActivity, private val page: SportsPage) {

    class Fighter(
        val id: String,
        val name: String,
        val record: String,
        val flag: String?,
        val winner: Boolean,
        val belt: Boolean,
    )

    class Bout(
        val weight: String,
        val a: Fighter,
        val b: Fighter,
        val state: String,
        val detail: String,
        val method: String,
        val round: Int,
        val clock: String,
        val rounds: Int,
    )

    class Event(
        val id: String,
        /** "UFC" or "BOXING" */
        val kind: String,
        val name: String,
        val start: Long,
        /** Boxing times are sometimes only a date. */
        val timed: Boolean,
        val state: String,
        val venue: String,
        /** Main event first. */
        val bouts: List<Bout>,
        val link: String?,
        val result: String,
        val desc: String,
        val poster: String?,
    )

    companion object {
        private const val UFC = "https://site.api.espn.com/apis/site/v2/sports/mma/ufc/scoreboard"
        private const val BOXING = "https://raw.githubusercontent.com/papa-l3gba/metro/fights-data/fights.json"
        private const val DAYS_BACK = 30L
        private const val DAYS_AHEAD = 90L
        private const val LIVE_MS = 60_000L
        private const val IDLE_MS = 15 * 60_000L
        const val HEADSHOT = "https://a.espncdn.com/i/headshots/mma/players/full/"

        /** Every UFC card from 30 days back to 90 ahead; [get] fetches a URL's body. */
        fun fetchUfc(get: (String) -> String): List<Event> {
            val fmt = DateTimeFormatter.BASIC_ISO_DATE
            val today = LocalDate.now()
            val range = "${today.minusDays(DAYS_BACK).format(fmt)}-${today.plusDays(DAYS_AHEAD).format(fmt)}"
            val out = LinkedHashMap<String, Event>()
            var ok = false
            for (url in listOf(UFC, "$UFC?dates=$range")) {
                runCatching { parseUfc(JSONObject(get(url))) }.onSuccess { list ->
                    ok = true
                    for (e in list) {
                        val had = out[e.id]
                        if (had == null || had.bouts.size < e.bouts.size || e.state == "in") out[e.id] = e
                    }
                }
            }
            if (!ok) throw IllegalStateException("ufc")
            return out.values.toList()
        }

        private fun parseUfc(root: JSONObject): List<Event> {
            val evs = root.optJSONArray("events") ?: return emptyList()
            val out = ArrayList<Event>()
            for (i in 0 until evs.length()) {
                val e = evs.optJSONObject(i) ?: continue
                val comps = e.optJSONArray("competitions") ?: continue
                val bouts = ArrayList<Pair<Boolean, Bout>>()
                var venue = ""
                for (k in 0 until comps.length()) {
                    val c = comps.optJSONObject(k) ?: continue
                    if (venue.isEmpty()) venue = c.optJSONObject("venue")?.let { v ->
                        val city = v.optJSONObject("address")?.optString("city").orEmpty()
                        listOf(v.optString("fullName"), city).filter { it.isNotBlank() }.joinToString(", ")
                    }.orEmpty()
                    val cs = c.optJSONArray("competitors") ?: continue
                    val fs = ArrayList<Fighter>()
                    for (j in 0 until cs.length()) {
                        val f = cs.optJSONObject(j) ?: continue
                        val ath = f.optJSONObject("athlete") ?: continue
                        val rec = f.optJSONArray("records")?.optJSONObject(0)?.optString("summary").orEmpty()
                        val belts = ath.optJSONArray("accolades")
                        var belt = false
                        if (belts != null) for (b in 0 until belts.length()) {
                            if (belts.optJSONObject(b)?.optString("type") == "Belt") belt = true
                        }
                        fs.add(
                            Fighter(
                                f.optString("id"),
                                ath.optString("displayName").ifBlank { ath.optString("fullName") },
                                rec,
                                ath.optJSONObject("flag")?.optString("href")?.takeIf { it.startsWith("http") },
                                f.optBoolean("winner"),
                                belt,
                            )
                        )
                    }
                    if (fs.size < 2) continue
                    val st = c.optJSONObject("status")
                    val type = st?.optJSONObject("type")
                    var method = ""
                    val det = c.optJSONArray("details")
                    if (det != null) for (j in 0 until det.length()) {
                        val t = det.optJSONObject(j)?.optJSONObject("type")?.optString("text").orEmpty()
                        if (t.startsWith("Unofficial Winner")) method = t.removePrefix("Unofficial Winner").trim()
                    }
                    val rounds = c.optJSONObject("format")?.optJSONObject("regulation")?.optInt("periods") ?: 0
                    bouts.add(
                        c.optBoolean("featured") to Bout(
                            c.optJSONObject("type")?.optString("abbreviation").orEmpty(),
                            fs[0], fs[1],
                            type?.optString("state").orEmpty().ifBlank { "pre" },
                            type?.optString("shortDetail").orEmpty(),
                            method,
                            st?.optInt("period") ?: 0,
                            st?.optString("displayClock").orEmpty(),
                            rounds,
                        )
                    )
                }
                if (bouts.isEmpty()) continue
                // ESPN lists the main event last
                val ordered = bouts.reversed().sortedByDescending { it.first }.map { it.second }
                val states = ordered.map { it.state }
                val state = when {
                    "in" in states -> "in"
                    states.all { it == "post" } -> "post"
                    ordered.first().state == "post" -> "post"
                    else -> e.optJSONObject("status")?.optJSONObject("type")?.optString("state")?.ifBlank { null } ?: "pre"
                }
                val start = parseIso(e.optString("date")) ?: continue
                val link = e.optJSONArray("links")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
                out.add(
                    Event(
                        e.optString("id"), "UFC", e.optString("name"), start, true, state, venue,
                        ordered, link, "", "", null,
                    )
                )
            }
            return out
        }

        /** The boxing nights gathered by CI. */
        fun fetchBoxing(get: (String) -> String): List<Event> {
            val root = JSONObject(get(BOXING))
            val arr = root.optJSONArray("events") ?: return emptyList()
            val out = ArrayList<Event>()
            val now = System.currentTimeMillis()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val start = e.optLong("ts", 0L).takeIf { it > 0 } ?: continue
                val status = e.optString("status").uppercase(Locale.ROOT)
                val result = e.optString("result")
                val timed = e.optBoolean("timed", true)
                val state = when {
                    status == "FT" || status == "AET" || result.isNotBlank() -> "post"
                    status.isNotBlank() && status != "NS" && status != "TBD" -> "in"
                    // no status from TheSportsDB: past the day means it's over
                    now - start > if (timed) 8 * 3_600_000L else 36 * 3_600_000L -> "post"
                    else -> "pre"
                }
                val venue = listOf(e.optString("venue"), e.optString("city"), e.optString("country"))
                    .filter { it.isNotBlank() }.distinct().joinToString(", ")
                out.add(
                    Event(
                        "b" + e.optString("id"), "BOXING", e.optString("name"), start, timed, state, venue,
                        emptyList(), null, result, e.optString("desc"),
                        e.optString("poster").takeIf { it.startsWith("http") } ?: e.optString("thumb").takeIf { it.startsWith("http") },
                    )
                )
            }
            return out
        }

        private fun parseIso(s: String): Long? = runCatching {
            val fixed = if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s
            Instant.parse(fixed).toEpochMilli()
        }.getOrNull()
    }

    private val d = act.density
    private fun dp(v: Int) = (v * d).toInt()
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    private var events: List<Event> = emptyList()
    private var loadedAt = 0L
    private var loading = false
    private var failed = false
    private var gen = 0

    val isLoading get() = loading

    /** Past fights stay hidden until "earlier fights" is tapped, like "earlier games" on matches. */
    var showPast = false

    /** Fetches both sources again; the page redraws when they are in. */
    fun load(onDone: (() -> Unit)? = null) {
        if (onDone != null) waiting.add(onDone)
        if (loading) return
        loading = true
        failed = false
        val g = ++gen
        io.execute {
            val ufc = runCatching { fetchUfc(page::fetch) }.getOrNull()
            val boxing = runCatching { fetchBoxing(page::fetch) }.getOrNull()
            main.post {
                if (g != gen) return@post
                loading = false
                if (ufc == null && boxing == null) {
                    failed = true
                } else {
                    val keep = events.filter { (ufc == null && it.kind == "UFC") || (boxing == null && it.kind == "BOXING") }
                    events = (keep + (ufc ?: emptyList()) + (boxing ?: emptyList())).sortedBy { it.start }
                    loadedAt = SystemClock.elapsedRealtime()
                }
                page.redraw()
                val done = waiting.toList()
                waiting.clear()
                done.forEach { it() }
            }
        }
    }

    private val waiting = ArrayList<() -> Unit>()

    /** Whether the fights have loaded at least once. */
    val hasData get() = loadedAt > 0L

    /** Every fighter on the cards we know (coming up and the last month), A to Z, for the chooser. */
    fun fighters(kind: String): List<String> =
        events.filter { it.kind == kind }.flatMap { Favorites.fightersOf(it) }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .sortedBy { it.lowercase(Locale.getDefault()) }

    /** Every night (past, live, coming) with a favourite fighter, for the favorites list. */
    fun favoriteEvents(): List<Event> {
        if (Favorites.fighters(act.sp).isEmpty()) return emptyList()
        if (stale() && !loading) load()
        return events.filter { Favorites.hasFavorite(act.sp, it) }
    }

    fun isLive(e: Event) = e.state == "in" || soon(e)

    fun dayOf(e: Event): LocalDate = day(e)

    fun rowOf(e: Event): View = row(e)

    private fun stale(): Boolean {
        val age = SystemClock.elapsedRealtime() - loadedAt
        val live = events.any { it.state == "in" || soon(it) }
        return loadedAt == 0L || age > if (live) LIVE_MS else IDLE_MS
    }

    /** Their time has come but the data still says not started. */
    private fun soon(e: Event): Boolean {
        val now = System.currentTimeMillis()
        return e.state == "pre" && e.timed && e.start <= now && now - e.start < 6 * 3_600_000L
    }

    // ------------------------------------------------------------------ data

    // ------------------------------------------------------------------ the list

    /** Fills the page's list. Returns the status line to show above it ("" for none). */
    fun render(list: LinearLayout, kind: String): String {
        if (stale() && !loading) load()
        val events = this.events.filter { it.kind == kind }
        if (events.isEmpty()) {
            return when {
                loading || loadedAt == 0L && !failed -> "loading fights…"
                failed -> "couldn't load fights, tap ↻ to try again"
                else -> "no fights coming up"
            }
        }
        val today = LocalDate.now()
        // past fights hidden behind a button on top; tapped, they show above, oldest first
        list.addView(earlierButton())
        if (showPast) {
            val from = today.minusDays(DAYS_BACK)
            val done = events.filter { it.state == "post" && !day(it).isBefore(from) }.sortedBy { it.start }
            if (done.isNotEmpty()) {
                list.addView(header("results"))
                for (e in done) list.addView(row(e))
            } else {
                list.addView(small("no fights in the last month", 16f).also { it.setPadding(0, dp(10), 0, dp(4)) })
            }
        }
        val fav: (Event) -> Boolean = { Favorites.hasFavorite(act.sp, it) }
        val live = events.filter { it.state == "in" || soon(it) }.sortedWith(compareBy<Event>({ !fav(it) }, { it.start }))
        if (live.isNotEmpty()) {
            list.addView(header("live now"))
            for (e in live) list.addView(row(e))
        }
        val until = today.plusDays(DAYS_AHEAD)
        // favourite fighters' nights first (Ludwig: favourites on top)
        val ahead = events.filter { it.state == "pre" && !soon(it) && !day(it).isAfter(until) }
            .sortedWith(compareBy<Event>({ !fav(it) }, { it.start }))
        if (ahead.isNotEmpty()) {
            list.addView(header("coming up"))
            for (e in ahead) list.addView(row(e))
        }
        if (live.isEmpty() && ahead.isEmpty()) {
            list.addView(small("no fights coming up", 16f).also { it.setPadding(0, dp(10), 0, dp(4)) })
        }
        return if (failed) "couldn't update, tap ↻ to try again" else ""
    }

    /** A date-only boxing night is that calendar date wherever you are. */
    private fun earlierButton() = TextView(act).apply {
        text = if (showPast) "hide earlier fights" else "earlier fights"
        setTextColor(MainActivity.DIM_TEXT)
        textSize = 18f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(20), 0, dp(20))
        setOnClickListener {
            showPast = !showPast
            page.redraw()
        }
    }

    private fun day(e: Event): LocalDate =
        Instant.ofEpochMilli(e.start).atZone(if (e.timed) zone else java.time.ZoneOffset.UTC).toLocalDate()

    private fun dayText(e: Event): String {
        val dd = day(e)
        val lc = Locale.getDefault()
        val today = LocalDate.now()
        return when (dd) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            today.minusDays(1) -> "yesterday"
            else -> dd.dayOfWeek.getDisplayName(TextStyle.SHORT, lc).lowercase(lc).trimEnd('.') + " " +
                dd.dayOfMonth + " " + dd.month.getDisplayName(TextStyle.SHORT, lc).lowercase(lc).trimEnd('.')
        }
    }

    private fun timeText(e: Event) = if (e.timed) DateFormat.getTimeFormat(act).format(Date(e.start)) else ""

    /** "Oliveira vs Lopes": the main event, from the bouts or the event's own name. */
    private fun headline(e: Event): String {
        val m = e.bouts.firstOrNull()
        if (m != null) return "${m.a.name} vs ${m.b.name}"
        return e.name.replace(" vs. ", " vs ")
    }

    private fun title(e: Event): String = when (e.kind) {
        "UFC" -> e.name.substringBefore(":").trim().ifBlank { "UFC" }
        else -> "boxing"
    }

    /** "Gane won · Decision" for a finished UFC main event. */
    private fun outcome(b: Bout): String {
        val w = when {
            b.a.winner -> b.a
            b.b.winner -> b.b
            else -> null
        }
        val how = listOfNotNull(
            b.method.takeIf { it.isNotBlank() },
            if (b.method.isNotBlank() && !b.method.contains("Decision", true) && b.round > 0) "R${b.round} ${b.clock}".trim() else null,
        ).joinToString(" ")
        return when {
            w != null -> "${w.name.substringAfterLast(' ')} won" + if (how.isNotBlank()) " · $how" else ""
            b.state == "post" -> b.detail.lowercase(Locale.getDefault()).ifBlank { "final" }
            else -> ""
        }
    }

    private fun header(s: String) = TextView(act).apply {
        text = s
        setTextColor(Color.WHITE)
        textSize = 24f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setPadding(0, dp(22), 0, dp(8))
    }

    private fun row(e: Event): View {
        val row = LinearLayout(act)
        row.setPadding(0, dp(7), 0, dp(7))
        val bar = View(act)
        bar.setBackgroundColor(if (e.state == "in" || soon(e) || Favorites.hasFavorite(act.sp, e)) NothingLook.accentOr(act.accent) else 0xFF2A2A2A.toInt())
        row.addView(bar, LinearLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT))

        val left = LinearLayout(act)
        left.orientation = LinearLayout.VERTICAL
        left.setPadding(dp(12), dp(2), 0, 0)
        val l1 = small(if (e.state == "in" || soon(e)) "live" else dayText(e), 15f)
        val l2 = small(if (e.state == "pre") timeText(e) else "", 14f)
        if (e.state == "in" || soon(e)) {
            l1.setTextColor(NothingLook.textAccentOr(act.accent))
            l1.typeface = Typeface.DEFAULT_BOLD
        } else if (e.state == "pre") {
            l1.setTextColor(Color.WHITE)
        }
        left.addView(l1)
        if (l2.text.isNotEmpty()) left.addView(l2)
        row.addView(left, LinearLayout.LayoutParams(dp(96), ViewGroup.LayoutParams.WRAP_CONTENT))

        val mid = LinearLayout(act)
        mid.orientation = LinearLayout.VERTICAL
        val tag = small(title(e).lowercase(Locale.getDefault()), 13f)
        tag.setTextColor(NothingLook.textAccentOr(act.accent))
        mid.addView(tag)
        val name = TextView(act)
        name.text = headline(e)
        name.textSize = 19f
        name.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        name.setTextColor(Color.WHITE)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        mid.addView(name)
        val main = e.bouts.firstOrNull()
        val sub = when {
            e.state == "post" && main != null -> outcome(main)
            e.state == "post" && e.result.isNotBlank() -> e.result.lineSequence().firstOrNull().orEmpty()
            main != null -> listOf(main.weight.lowercase(Locale.getDefault()), "${e.bouts.size} fights").filter { it.isNotBlank() }.joinToString(" · ")
            else -> e.venue
        }
        if (sub.isNotBlank()) {
            val s = small(sub, 13f)
            s.maxLines = 2
            s.isSingleLine = false
            mid.addView(s)
        }
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { card(e) }
        row.setOnLongClickListener { menu(e); true }
        return row
    }

    private fun small(s: String, size: Float) = TextView(act).apply {
        text = s
        textSize = size
        setTextColor(MainActivity.DIM_TEXT)
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun google(e: Event) = "https://www.google.com/search?q=" + Uri.encode(
        if (e.kind == "UFC") e.name else headline(e) + " boxing"
    )

    private fun menu(e: Event) {
        val labels = ArrayList<String>()
        val acts = ArrayList<Runnable>()
        // follow the main event's fighters (or the boxers in the night's name)
        val names = e.bouts.firstOrNull()?.let { listOf(it.a.name, it.b.name) } ?: Favorites.fightersOf(e)
        for (n in names.filter { it.isNotBlank() }.take(2)) {
            labels.add(if (Favorites.isFighter(act.sp, n)) "remove $n from favorites" else "add $n to favorites")
            acts.add(Runnable { Favorites.toggleFighter(act.sp, e.kind, n); page.redraw() })
        }
        labels.add("search on google")
        acts.add(Runnable { page.browse(google(e), null) })
        e.link?.let { link ->
            labels.add("open on espn")
            acts.add(Runnable { page.browse(link, null) })
        }
        act.showMenu(headline(e), labels, acts, -1)
    }

    // ------------------------------------------------------------------ the card

    /** Full-screen card: the main event big, then every bout (UFC), or the poster and result (boxing). */
    private fun card(e: Event) {
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        val scroll = ScrollView(act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val id = act.resources.getIdentifier("status_bar_height", "dimen", "android")
        scroll.setPadding(0, if (id > 0) act.resources.getDimensionPixelSize(id) else dp(24), 0, 0)
        scroll.clipToPadding = true
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(16), dp(22), dp(28))
        scroll.addView(col)

        col.addView(small(if (e.kind == "UFC") "UFC" else "BOXING", 14f).also { it.setTextColor(Color.WHITE); it.alpha = 0.7f })
        val big = TextView(act)
        big.text = if (e.kind == "UFC") e.name.substringAfter(":", e.name).trim().replace(" vs. ", " vs ") else headline(e)
        big.textSize = 30f
        big.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        big.setTextColor(Color.WHITE)
        col.addView(big)
        val whenText = when (e.state) {
            "in" -> "live now"
            else -> listOf(dayText(e), timeText(e)).filter { it.isNotBlank() }.joinToString(", ")
        }
        val w = small(whenText, 18f)
        w.setTextColor(if (e.state == "in") NothingLook.textAccentOr(act.accent) else MainActivity.DIM_TEXT)
        w.setPadding(0, dp(4), 0, 0)
        col.addView(w)
        if (e.venue.isNotBlank()) {
            val v = small(e.venue, 15f)
            v.isSingleLine = false
            col.addView(v)
        }

        if (e.kind == "UFC") {
            e.bouts.firstOrNull()?.let { col.addView(faceOff(it)) }
            e.bouts.forEachIndexed { i, b ->
                if (i == 1) col.addView(header("the rest of the card"))
                col.addView(bout(b, i == 0))
            }
        } else {
            e.poster?.let { url ->
                val img = ImageView(act)
                img.adjustViewBounds = true
                img.scaleType = ImageView.ScaleType.FIT_CENTER
                col.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
                page.loadCrest(url, img, 2)
            }
            if (e.result.isNotBlank()) {
                col.addView(header("result"))
                col.addView(para(e.result))
            }
            if (e.desc.isNotBlank()) {
                col.addView(header(if (e.state == "post") "about the fight" else "the fight"))
                col.addView(para(e.desc))
            }
        }

        e.link?.let { link ->
            val espn = small("open on espn", 18f)
            espn.setTextColor(NothingLook.textAccentOr(act.accent))
            espn.setPadding(0, dp(26), 0, dp(6))
            espn.setOnClickListener { page.browse(link, null) }
            col.addView(espn)
        }
        val g = small("search on google", 18f)
        g.setTextColor(NothingLook.textAccentOr(act.accent))
        g.setPadding(0, dp(if (e.link == null) 26 else 6), 0, dp(10))
        g.setOnClickListener { page.browse(google(e), null) }
        col.addView(g)

        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.show()
        CardMotion.rise(scroll)
    }

    private fun para(s: String) = TextView(act).apply {
        text = s.trim()
        textSize = 16f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        setLineSpacing(0f, 1.15f)
        setPadding(0, dp(4), 0, 0)
    }

    /** The main event's two fighters side by side with their ESPN pictures. */
    private fun faceOff(b: Bout): View {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(18), 0, dp(4))
        for ((i, f) in listOf(b.a, b.b).withIndex()) {
            if (i == 1) {
                val vs = small("vs", 16f)
                vs.gravity = Gravity.CENTER
                row.addView(vs, LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.gravity = Gravity.CENTER_HORIZONTAL
            val img = ImageView(act)
            img.scaleType = ImageView.ScaleType.FIT_CENTER
            box.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(110)))
            if (f.id.isNotBlank()) page.loadCrest(HEADSHOT + f.id + ".png", img, 1)
            val n = small(f.name, 16f)
            n.setTextColor(if (b.state == "post" && !f.winner) 0xFF9A9A9A.toInt() else Color.WHITE)
            n.gravity = Gravity.CENTER
            box.addView(n)
            if (f.record.isNotBlank()) box.addView(small(f.record, 13f).also { it.gravity = Gravity.CENTER })
            row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    /** One bout: weight class, both fighters (flag, name, record), how it ended. */
    private fun bout(b: Bout, mainEvent: Boolean): View {
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(10), 0, dp(6))
        val title = b.a.belt || b.b.belt
        val top = listOfNotNull(
            if (mainEvent) "main event" else null,
            b.weight.lowercase(Locale.getDefault()).takeIf { it.isNotBlank() },
            if (b.rounds > 0) "${b.rounds} rounds" else null,
            if (title) "★ champion" else null,
        ).joinToString(" · ")
        if (top.isNotBlank()) box.addView(small(top, 13f).also { if (mainEvent) it.setTextColor(NothingLook.textAccentOr(act.accent)) })
        for (f in listOf(b.a, b.b)) {
            val line = LinearLayout(act)
            line.gravity = Gravity.CENTER_VERTICAL
            line.setPadding(0, dp(2), 0, dp(2))
            val flag = ImageView(act)
            flag.scaleType = ImageView.ScaleType.FIT_CENTER
            line.addView(flag, LinearLayout.LayoutParams(dp(22), dp(16)).apply { rightMargin = dp(10) })
            f.flag?.let { page.loadCrest(it, flag) }
            val lost = b.state == "post" && !f.winner && (b.a.winner || b.b.winner)
            val n = TextView(act)
            n.text = f.name
            n.textSize = 19f
            n.typeface = if (f.winner) Typeface.DEFAULT else Typeface.create("sans-serif-light", Typeface.NORMAL)
            n.setTextColor(if (lost) 0xFF9A9A9A.toInt() else Color.WHITE)
            n.setSingleLine(true)
            n.ellipsize = TextUtils.TruncateAt.END
            line.addView(n, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (f.winner) {
                val wtag = small("W", 14f)
                wtag.setTextColor(NothingLook.textAccentOr(act.accent))
                wtag.typeface = Typeface.DEFAULT_BOLD
                wtag.setPadding(dp(6), 0, dp(8), 0)
                line.addView(wtag)
            }
            val rec = small(f.record, 14f)
            rec.gravity = Gravity.END
            line.addView(rec)
            box.addView(line)
        }
        val out = when (b.state) {
            "post" -> outcome(b)
            "in" -> "live" + if (b.round > 0) " · round ${b.round} ${b.clock}" else ""
            else -> ""
        }
        if (out.isNotBlank()) {
            val o = small(out, 14f)
            if (b.state == "in") o.setTextColor(NothingLook.textAccentOr(act.accent))
            o.setPadding(dp(32), dp(2), 0, 0)
            box.addView(o)
        }
        return box
    }
}
