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
        val home: Boolean,
        val opponent: String,
        val myScore: String?,
        val theirScore: String?,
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

    @SuppressLint("ViewConstructor")
    private class TeamView(
        val act: MainActivity,
        val key: String,
        val size: Char,
        val tw: Int,
        val th: Int,
    ) : FrameLayout(act) {
        private val d = act.density
        private val crest = ImageView(act)
        private val top = TextView(act)
        private val big = TextView(act)
        private val mid = TextView(act)
        private val bottom = TextView(act)
        private val name = TextView(act)
        private val again = Runnable { update(true) }

        private fun dp(v: Int) = (v * d).toInt()

        init {
            val small = size == 's'
            val pad = dp(if (small) 6 else 10)
            crest.scaleType = ImageView.ScaleType.FIT_CENTER
            val cs = if (small) (minOf(tw, th) * 0.5f).toInt() else (th * if (size == 'm' || size == 'l') 0.2f else 0.3f).toInt()
            addView(crest, LayoutParams(cs, cs, if (small) Gravity.CENTER else Gravity.TOP or Gravity.END).apply {
                if (!small) setMargins(0, pad, pad, 0)
            })
            if (!small) {
                val col = LinearLayout(act)
                col.orientation = LinearLayout.VERTICAL
                col.setPadding(pad, pad - dp(2), pad + if (size == 'w' || size == 'f') cs + pad else 0, 0)
                top.textSize = 12f
                top.setTextColor(0xDDFFFFFF.toInt())
                top.setSingleLine(true)
                top.ellipsize = TextUtils.TruncateAt.END
                col.addView(top)
                big.setTextColor(Color.WHITE)
                big.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                big.maxLines = 2
                big.ellipsize = TextUtils.TruncateAt.END
                big.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, th * if (size == 'm' || size == 'l') 0.13f else 0.2f)
                big.includeFontPadding = false
                col.addView(big)
                mid.setTextColor(Color.WHITE)
                mid.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                mid.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, th * if (size == 'm' || size == 'l') 0.09f else 0.13f)
                mid.maxLines = 2
                mid.ellipsize = TextUtils.TruncateAt.END
                col.addView(mid)
                bottom.textSize = 13f
                bottom.setTextColor(0xDDFFFFFF.toInt())
                bottom.setSingleLine(true)
                bottom.ellipsize = TextUtils.TruncateAt.END
                col.addView(bottom)
                addView(col, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                name.textSize = 12f
                name.setTextColor(Color.WHITE)
                name.setSingleLine(true)
                name.ellipsize = TextUtils.TruncateAt.END
                name.setPadding(dp(8), 0, dp(8), dp(6))
                addView(name, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
                name.text = title(act, key)
            }
            // what we knew last time, right away
            store(act).getString("json_${key.removePrefix(PREFIX)}", null)?.let { show(it) }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            update(false)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            main.removeCallbacks(again)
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
            val myId = team.optString("id")
            val myName = team.optString("shortDisplayName").ifBlank { team.optString("displayName") }
            val logo = team.optJSONArray("logos")?.optJSONObject(0)?.optString("href")
            if (myName.isNotBlank()) {
                store(act).edit().putString("name_$k", myName).apply()
                name.text = myName
            }
            logo?.takeIf { it.startsWith("http") }?.let { loadCrest(it) }
            val n = next(team, myId, parts(key)?.first?.let { league(it)?.name }.orEmpty())
            store(act).edit().putBoolean("live_$k", n?.state == "in").putLong("start_$k", n?.start ?: 0L).apply()
            if (size == 's') return
            if (n == null) {
                top.text = "no match planned"
                big.text = myName
                mid.text = ""
                bottom.text = ""
                return
            }
            val lc = Locale.getDefault()
            val vs = if (n.home) "vs ${n.opponent}" else "@ ${n.opponent}"
            when (n.state) {
                "in" -> {
                    val det = n.detail.lowercase(lc)
                    top.text = "live · " + when {
                        det.contains("half") || det == "ht" -> "half time"
                        n.clock.isNotBlank() -> n.clock
                        else -> det
                    }
                    big.text = "${n.myScore ?: "0"} – ${n.theirScore ?: "0"}"
                    mid.text = vs
                    bottom.text = n.league
                }
                "post" -> {
                    top.text = "final"
                    big.text = "${n.myScore ?: ""} – ${n.theirScore ?: ""}"
                    mid.text = vs
                    bottom.text = whenText(n.start)
                }
                else -> {
                    top.text = n.league.lowercase(lc)
                    big.text = vs
                    mid.text = whenText(n.start)
                    bottom.text = ""
                }
            }
        }

        private fun whenText(at: Long): String {
            val lc = Locale.getDefault()
            val zone = ZoneId.systemDefault()
            val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            val today = LocalDate.now()
            val dayTxt = when (day) {
                today -> "today"
                today.plusDays(1) -> "tomorrow"
                today.minusDays(1) -> "yesterday"
                else -> day.dayOfWeek.getDisplayName(TextStyle.SHORT, lc).lowercase(lc) + " " + day.dayOfMonth + " " +
                    day.month.getDisplayName(TextStyle.SHORT, lc).lowercase(lc).trimEnd('.')
            }
            return dayTxt + " · " + DateFormat.getTimeFormat(act).format(Date(at))
        }

        private fun loadCrest(url: String) {
            crests.get(url)?.let {
                crest.setImageBitmap(it)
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
                    crest.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun next(team: JSONObject, myId: String, league: String): Next? {
        val ev = team.optJSONArray("nextEvent")?.optJSONObject(0) ?: return null
        val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val cs = comp.optJSONArray("competitors") ?: return null
        var me: JSONObject? = null
        var them: JSONObject? = null
        for (i in 0 until cs.length()) {
            val c = cs.optJSONObject(i) ?: continue
            if (c.optJSONObject("team")?.optString("id") == myId) me = c else them = c
        }
        val mine = me ?: return null
        val other = them ?: return null
        val st = comp.optJSONObject("status") ?: ev.optJSONObject("status")
        val type = st?.optJSONObject("type")
        val start = runCatching { Instant.parse(fixIso(ev.optString("date"))).toEpochMilli() }.getOrNull() ?: return null
        val ot = other.optJSONObject("team")
        return Next(
            type?.optString("state").orEmpty().ifBlank { "pre" },
            start,
            type?.optString("shortDetail").orEmpty(),
            st?.optString("displayClock").orEmpty(),
            mine.optString("homeAway") == "home",
            ot?.optString("shortDisplayName").orEmpty().ifBlank { ot?.optString("displayName").orEmpty() },
            score(mine),
            score(other),
            league,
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
