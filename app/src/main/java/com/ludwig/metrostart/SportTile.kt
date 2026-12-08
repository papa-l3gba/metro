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

    /** The followed team's name, saved by the sports page ("slug|id|name" lines). */
    fun title(act: MainActivity, key: String): String {
        val (slug, id) = parts(key) ?: return "team"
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
    )


    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val crests = LruCache<String, Bitmap>(20)

    private fun store(ctx: Context) = ctx.getSharedPreferences("sport_tiles", Context.MODE_PRIVATE)

    /** Pins a followed team to Start as a wide tile; with no team followed, says where to add one. */
    fun pinMenu(act: MainActivity) {
        val teams = (act.sp.getString("sportTeams", "") ?: "").split("\n").mapNotNull { line ->
            val p = line.split("|")
            if (p.size >= 3 && p[1].isNotEmpty()) Triple(p[0], p[1], p.drop(2).joinToString("|")) else null
        }
        if (teams.isEmpty()) {
            android.widget.Toast.makeText(act, "follow a team on the sports page first (my teams, + add team)", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val labels = teams.map { (slug, id, name) -> if (act.isPinned(key(slug, id))) "✓ $name" else name }
        val acts = teams.map { (slug, id, _) -> Runnable { act.pinSpecial(key(slug, id), 'w') } }
        act.showMenu("team tile", labels, acts, -1)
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

        private var data: Next? = null
        private var onPlace = false
        private var pulse: android.animation.ObjectAnimator? = null
        private val again = Runnable { update(true) }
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

            // what we knew last time, right away
            store(act).getString("json_${key.removePrefix(PREFIX)}", null)?.let { show(it) }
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
            pulse?.cancel()
            pulse = null
        }

        private fun scheduleFlip() {
            main.removeCallbacks(flip)
            if (small) return
            main.postDelayed(flip, 6_000L + rnd.nextInt(6_000))
        }

        /** The live tile flip: the face folds away on its horizontal axis and the other unfolds. */
        private fun flipNow() {
            val n = data
            val calm = !act.resumed || act.page != 0 || act.editMode || !isShown || !act.motion
            val canPlace = n != null && n.venue.isNotBlank() && n.state != "in"
            if (calm || (!canPlace && !onPlace)) {
                scheduleFlip()
                return
            }
            val toPlace = !onPlace && canPlace
            animate().cancel()
            animate().rotationX(90f).setDuration(170).setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
                .withEndAction {
                    onPlace = toPlace
                    matchFace.visibility = if (toPlace) GONE else VISIBLE
                    placeFace.visibility = if (toPlace) VISIBLE else GONE
                    rotationX = -90f
                    animate().rotationX(0f).setDuration(280).setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                        .withEndAction { scheduleFlip() }.start()
                }.start()
        }

        private fun update(force: Boolean) {
            main.removeCallbacks(again)
            val (slug, id) = parts(key) ?: return
            val lg = league(slug) ?: return
            val st = store(act)
            val k = "$slug:$id"
            val age = System.currentTimeMillis() - st.getLong("at_$k", 0L)
            val live = st.getBoolean("live_$k", false)
            val soon = st.getLong("start_$k", 0L).let { it > 0 && it - System.currentTimeMillis() < 20 * 60_000L }
            val wait = if (live || soon) 60_000L else 20 * 60_000L
            if (force || age > wait) {
                io.execute {
                    val body = runCatching {
                        get("https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/$slug/teams/$id")
                    }.getOrNull()
                    main.post {
                        if (body != null) {
                            st.edit().putString("json_$k", body).putLong("at_$k", System.currentTimeMillis()).apply()
                            if (isAttachedToWindow) show(body)
                        }
                    }
                }
            }
            main.postDelayed(again, wait)
        }

        private fun show(body: String) {
            val k = key.removePrefix(PREFIX)
            val root = runCatching { JSONObject(body) }.getOrNull() ?: return
            val team = root.optJSONObject("team") ?: return
            val myName = team.optString("shortDisplayName").ifBlank { team.optString("displayName") }
            if (myName.isNotBlank()) store(act).edit().putString("name_$k", myName).apply()
            val ours = parts(key)?.first?.let { league(it)?.name }.orEmpty()
            val n = next(team, ours)
            val wasScore = data?.let { "${it.homeScore}-${it.awayScore}" }
            data = n
            store(act).edit().putBoolean("live_$k", n?.state == "in").putLong("start_$k", n?.start ?: 0L).apply()

            if (n == null) {
                league.text = ""
                state.text = ""
                dot.visibility = GONE
                homeName.text = myName
                awayName.text = ""
                center.text = ""
                under.text = "no match planned"
                team.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.let { crest(it, homeCrest) }
                return
            }
            val lc = Locale.getDefault()
            league.text = n.league.lowercase(lc)
            homeName.text = n.homeName
            awayName.text = n.awayName
            n.homeLogo?.let { crest(it, homeCrest) }
            n.awayLogo?.let { crest(it, awayCrest) }
            when (n.state) {
                "in" -> {
                    val det = n.detail.lowercase(lc)
                    state.text = when {
                        det.contains("half") || det == "ht" -> "half time"
                        n.clock.isNotBlank() -> n.clock
                        else -> "live"
                    }
                    dot.visibility = VISIBLE
                    startPulse()
                    center.text = "${n.homeScore ?: "0"} – ${n.awayScore ?: "0"}"
                    center.typeface = Typeface.DEFAULT
                    under.text = n.venue
                    // a goal: back to the score right away, with a flip
                    if (onPlace || (wasScore != null && wasScore != "${n.homeScore}-${n.awayScore}")) {
                        onPlace = true
                        flipNow()
                    }
                }
                "post" -> {
                    state.text = "final"
                    dot.visibility = GONE
                    stopPulse()
                    center.text = "${n.homeScore ?: ""} – ${n.awayScore ?: ""}"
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
            placeHead.text = if (n.state == "post") "played at" else "where"
            stadium.text = n.venue
            city.text = n.place
            countdown.text = countdownText(n)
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
                    into.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun next(team: JSONObject, ourLeague: String): Next? {
        val ev = team.optJSONArray("nextEvent")?.optJSONObject(0) ?: return null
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
