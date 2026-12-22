package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/**
 * "choose your team": a full-screen Windows Phone style page. Your teams sit on top (tap one to
 * stop following it), then a pivot of leagues and that league's clubs with their crests; tap a
 * club to follow it (star in the accent). Clubs come from ESPN's public teams list, kept while
 * Fenêtres runs.
 */
object TeamPicker {

    private const val UFC = "ufc"
    private const val BOXING = "boxing"

    private class Club(val id: String, val name: String, val logo: String?)

    private val clubs = HashMap<String, List<Club>>()
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun show(act: MainActivity, page: SportsPage, onClose: () -> Unit) {
        val d = act.density
        fun dp(v: Int) = (v * d).toInt()
        val light = Typeface.create("sans-serif-light", Typeface.NORMAL)

        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        val scroll = ScrollView(act)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val sbId = act.resources.getIdentifier("status_bar_height", "dimen", "android")
        scroll.setPadding(0, if (sbId > 0) act.resources.getDimensionPixelSize(sbId) else dp(24), 0, 0)
        scroll.clipToPadding = true
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(16), dp(22), dp(40))
        scroll.addView(col)

        col.addView(TextView(act).apply {
            text = "SPORTS"
            setTextColor(MainActivity.DIM_TEXT)
            textSize = 14f
        })
        col.addView(TextView(act).apply {
            text = "favorites"
            setTextColor(Color.WHITE)
            textSize = 38f
            typeface = light
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, dp(8))
        })

        val mineBox = LinearLayout(act)
        mineBox.orientation = LinearLayout.VERTICAL
        col.addView(mineBox)

        // the league pivot
        val pivot = LinearLayout(act)
        pivot.gravity = Gravity.BOTTOM
        val pivotScroll = TabScroll(act)
        pivotScroll.addView(pivot)
        col.addView(pivotScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(18) })

        val listBox = LinearLayout(act)
        listBox.orientation = LinearLayout.VERTICAL
        col.addView(listBox)

        val leagues = SportsPage.LEAGUES
        // the pivot: every league, then the fighters of UFC and boxing
        val keys = leagues.map { it.slug } + listOf(UFC, BOXING)
        val startSlug = page.followed().firstOrNull()?.first
        var current = keys.firstOrNull { it == startSlug } ?: keys.first()
        val pivotViews = LinkedHashMap<String, TextView>()
        val feed = page.fightFeed

        fun crest(url: String?, size: Int): ImageView {
            val iv = ImageView(act)
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            iv.layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { rightMargin = dp(14) }
            url?.let { page.loadCrest(it, iv, 2) }
            return iv
        }

        lateinit var drawMine: () -> Unit
        lateinit var drawList: () -> Unit

        drawMine = {
            mineBox.removeAllViews()
            val mine = page.followed()
            val fighters = Favorites.fighters(act.sp)
            val none = mine.isEmpty() && fighters.isEmpty()
            mineBox.addView(TextView(act).apply {
                text = if (none) "pick teams of any sport, or fighters, below" else "your favorites · tap to remove"
                setTextColor(if (none) MainActivity.DIM_TEXT else NothingLook.textAccentOr(act.accent))
                textSize = 15f
                setPadding(0, dp(10), 0, dp(4))
            })
            for ((slug, id, name) in mine) {
                val lg = leagues.firstOrNull { it.slug == slug } ?: continue
                val known = clubs[slug]?.firstOrNull { it.id == id }?.logo
                val logo = known ?: if (lg.sport == "soccer") "https://a.espncdn.com/i/teamlogos/soccer/500/$id.png" else null
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(0, dp(8), 0, dp(8))
                val bar = View(act)
                bar.setBackgroundColor(NothingLook.accentOr(act.accent))
                row.addView(bar, LinearLayout.LayoutParams(dp(4), dp(40)).apply { rightMargin = dp(12) })
                row.addView(crest(logo, 40))
                val texts = LinearLayout(act)
                texts.orientation = LinearLayout.VERTICAL
                texts.addView(TextView(act).apply {
                    text = name.lowercase(Locale.getDefault())
                    setTextColor(Color.WHITE)
                    textSize = 24f
                    typeface = light
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                })
                texts.addView(TextView(act).apply {
                    text = lg.name.lowercase(Locale.getDefault())
                    setTextColor(MainActivity.DIM_TEXT)
                    textSize = 13f
                })
                row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.setOnClickListener {
                    page.toggleFollow(lg, SportsPage.Side(id, name, null, null, false))
                    drawMine()
                    drawList()
                }
                mineBox.addView(row)
            }
            for ((kind, name) in fighters) {
                val row = LinearLayout(act)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(0, dp(8), 0, dp(8))
                val bar = View(act)
                bar.setBackgroundColor(NothingLook.accentOr(act.accent))
                row.addView(bar, LinearLayout.LayoutParams(dp(4), dp(40)).apply { rightMargin = dp(12) })
                val texts = LinearLayout(act)
                texts.orientation = LinearLayout.VERTICAL
                texts.addView(TextView(act).apply {
                    text = name.lowercase(Locale.getDefault())
                    setTextColor(Color.WHITE)
                    textSize = 24f
                    typeface = light
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                })
                texts.addView(TextView(act).apply {
                    text = kind.lowercase(Locale.ROOT)
                    setTextColor(MainActivity.DIM_TEXT)
                    textSize = 13f
                })
                row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.setOnClickListener {
                    Favorites.toggleFighter(act.sp, kind, name)
                    page.redraw()
                    drawMine()
                    drawList()
                }
                mineBox.addView(row)
            }
        }

        drawList = draw@{
            listBox.removeAllViews()
            val key = current
            if (key == UFC || key == BOXING) {
                val kind = if (key == UFC) "UFC" else "BOXING"
                val names = feed.fighters(kind)
                if (names.isEmpty()) {
                    listBox.addView(TextView(act).apply {
                        text = if (feed.hasData) "no ${key} fights to pick from right now" else "loading fighters…"
                        setTextColor(MainActivity.DIM_TEXT)
                        textSize = 16f
                        typeface = light
                        setPadding(0, dp(14), 0, 0)
                    })
                    return@draw
                }
                for (n in names) {
                    val on = Favorites.isFighter(act.sp, n)
                    val row = LinearLayout(act)
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(0, dp(9), 0, dp(9))
                    row.addView(TextView(act).apply {
                        text = n.lowercase(Locale.getDefault())
                        setTextColor(if (on) NothingLook.textAccentOr(act.accent) else Color.WHITE)
                        textSize = 21f
                        typeface = light
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (on) {
                        row.addView(TextView(act).apply {
                            text = "★"
                            setTextColor(NothingLook.textAccentOr(act.accent))
                            textSize = 18f
                            setPadding(dp(8), 0, 0, 0)
                        })
                    }
                    row.setOnClickListener {
                        Favorites.toggleFighter(act.sp, kind, n)
                        page.redraw()
                        drawMine()
                        drawList()
                    }
                    listBox.addView(row)
                }
                return@draw
            }
            val lg = leagues.firstOrNull { it.slug == key } ?: return@draw
            val have = clubs[lg.slug]
            if (have == null) {
                listBox.addView(TextView(act).apply {
                    text = "loading ${lg.name.lowercase(Locale.getDefault())} clubs…"
                    setTextColor(MainActivity.DIM_TEXT)
                    textSize = 16f
                    typeface = light
                    setPadding(0, dp(14), 0, 0)
                })
            } else if (have.isEmpty()) {
                listBox.addView(TextView(act).apply {
                    text = "couldn't load the clubs, tap to try again"
                    setTextColor(MainActivity.DIM_TEXT)
                    textSize = 16f
                    typeface = light
                    setPadding(0, dp(14), 0, 0)
                    setOnClickListener { clubs.remove(lg.slug); fetch(page, lg) { if (dlg.isShowing && current == lg.slug) drawList() }; drawList() }
                })
            } else {
                for (c in have) {
                    val on = page.isFollowed(lg, c.id)
                    val row = LinearLayout(act)
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(0, dp(9), 0, dp(9))
                    row.addView(crest(c.logo, 30))
                    row.addView(TextView(act).apply {
                        text = c.name.lowercase(Locale.getDefault())
                        setTextColor(if (on) NothingLook.textAccentOr(act.accent) else Color.WHITE)
                        textSize = 21f
                        typeface = light
                        setSingleLine(true)
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (on) {
                        row.addView(TextView(act).apply {
                            text = "★"
                            setTextColor(NothingLook.textAccentOr(act.accent))
                            textSize = 18f
                            setPadding(dp(8), 0, 0, 0)
                        })
                    }
                    row.setOnClickListener {
                        page.toggleFollow(lg, SportsPage.Side(c.id, c.name, null, c.logo, false))
                        drawMine()
                        drawList()
                    }
                    listBox.addView(row)
                }
            }
        }

        fun select(key: String) {
            current = key
            for ((k, v) in pivotViews) v.setTextColor(if (k == key) Color.WHITE else 0xFF5A5A5A.toInt())
            pivotScroll.reveal(pivotViews[key])
            val lg = leagues.firstOrNull { it.slug == key }
            if (lg != null && clubs[lg.slug] == null) fetch(page, lg) { if (dlg.isShowing && current == key) drawList() }
            if (lg == null && !feed.hasData) feed.load { if (dlg.isShowing && current == key) drawList() }
            drawList()
        }

        for (key in keys) {
            val t = TextView(act)
            t.text = leagues.firstOrNull { it.slug == key }?.name?.lowercase(Locale.getDefault()) ?: key
            t.textSize = 26f
            t.typeface = light
            t.setSingleLine(true)
            t.setPadding(0, 0, dp(18), 0)
            t.setOnClickListener {
                select(key)
                CardMotion.rise(listBox)
            }
            pivot.addView(t)
            pivotViews[key] = t
        }

        drawMine()
        select(current)

        dlg.setOnDismissListener { onClose() }
        dlg.setContentView(scroll, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dlg.show()
        CardMotion.rise(scroll)
    }

    /** Loads a league's clubs (an empty list means it failed), then calls [done] on the main thread. */
    private fun fetch(page: SportsPage, lg: SportsPage.League, done: () -> Unit) {
        io.execute {
            val got = runCatching {
                val root = JSONObject(page.fetch("https://site.api.espn.com/apis/site/v2/sports/${lg.sport}/${lg.slug}/teams?limit=200"))
                val arr = root.optJSONArray("sports")?.optJSONObject(0)
                    ?.optJSONArray("leagues")?.optJSONObject(0)?.optJSONArray("teams")
                val out = ArrayList<Club>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i)?.optJSONObject("team") ?: continue
                        val id = t.optString("id")
                        val name = t.optString("displayName").ifBlank { t.optString("shortDisplayName") }
                        val logo = t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
                        if (id.isNotEmpty() && name.isNotEmpty()) out.add(Club(id, name, logo))
                    }
                }
                out.sortedBy { it.name.lowercase(Locale.getDefault()) }
            }.getOrNull()
            main.post {
                clubs[lg.slug] = got.orEmpty()
                done()
            }
        }
    }
}
