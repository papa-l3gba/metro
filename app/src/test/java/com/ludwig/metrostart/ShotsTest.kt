package com.ludwig.metrostart

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h832dp-xhdpi")
class ShotsTest {
    private val dir = File("/tmp/shots").apply { mkdirs() }
    private fun wait(s: Int) = repeat(s * 5) { Thread.sleep(200); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)) }
    private fun shot(v: View, name: String, w: Int = 768) {
        views(v).forEach { if (it.alpha == 0f) { it.animate().cancel(); it.alpha = 1f; it.translationY = 0f } }
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, w, v.measuredHeight)
        val h = v.measuredHeight.coerceIn(1, 3600)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.BLACK); v.draw(this) }
        File(dir, "$name.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        File(dir, "log.txt").appendText("$name ${v.measuredHeight}\n")
    }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun tap(root: View, text: String) = views(root).filterIsInstance<TextView>().first { it.text.toString() == text }.performClick()
    private fun dialog(d: Dialog): View = (views(d.window!!.decorView).first { it is ScrollView } as ScrollView).getChildAt(0)

    private val log get() = File(dir, "log.txt")
    private fun step(name: String, f: () -> Unit) {
        val t = System.currentTimeMillis()
        runCatching(f).onFailure { log.appendText(name + " FAILED " + it.stackTraceToString().take(700) + "\n") }
        log.appendText("$name took ${System.currentTimeMillis() - t}\n")
    }

    @Test
    fun shots() {
        fun stacks(n: Int) = log.appendText(Thread.getAllStackTraces().filter { (_, st) -> st.any { it.className.contains("ludwig") } }
            .map { (t, st) -> t.name + "\n  " + st.take(n).joinToString("\n  ") }.joinToString("\n") + "\n")
        Thread {
            Thread.sleep(300_000)
            log.appendText("STUCK\n"); stacks(40)
            Runtime.getRuntime().halt(3)
        }.apply { isDaemon = true }.start()
        CrashGuard::class.java.getDeclaredField("installed").apply { isAccessible = true }.setBoolean(null, true)
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        step("raw") {
            val c = java.net.URL("https://site.api.espn.com/apis/site/v2/sports/soccer/esp.1/scoreboard").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 10000
            log.appendText("raw ${c.responseCode} ${c.javaClass}\n")
        }
        act.sp.edit().putString("sportTeams", "esp.1|86|Real Madrid\neng.1|364|Liverpool").putString("sportTabKey", "football").putString("sportLeagues", "esp.1,eng.1").commit()
        val page = SportsPage(act)
        val col = (page.getChildAt(0) as ViewGroup).getChildAt(0)
        val lg = SportsPage.LEAGUES.first()
        fun top() = dialog(ShadowDialog.getLatestDialog())
        step("team") {
            TeamPage.show(act, page, lg, SportsPage.Side("86", "Real Madrid", null, "https://a.espncdn.com/i/teamlogos/soccer/500/86.png", false))
            wait(18); shot(top(), "4-team"); tap(top(), "show more"); wait(3); shot(top(), "5-team-more")
        }
        step("match") {
            val ms = page.parse(lg, Espn.get(act, "https://site.api.espn.com/apis/site/v2/sports/soccer/esp.1/scoreboard"))
            log.appendText("matches ${ms.size} colour ${ms.firstOrNull()?.home?.color}\n")
            ms.firstOrNull()?.let { MatchCard.show(act, page, it); wait(8); shot(top(), "6-match") }
        }
        for (slug in listOf("nba", "nhl", "nfl", "mlb")) step(slug) {
            val l = SportsPage.LEAGUES.first { it.slug == slug }
            for (q in listOf("", "?limit=20", "?limit=10", "?limit=5")) {
                val u = "https://site.api.espn.com/apis/site/v3/sports/${l.sport}/$slug/leaders$q"
                log.appendText(slug + q + runCatching { TeamData.boards(l.sport, org.json.JSONObject(Espn.get(act, u))).map { b -> b.title + b.leaders.size + b.leaders.first().let { it.name + it.value + it.team } } } + "\n")
            }
        }
        step("spurs") {
            TeamPage.show(act, page, SportsPage.LEAGUES.first { it.slug == "nba" }, SportsPage.Side("24", "Spurs", null, null, false))
            wait(10); shot(top(), "7-spurs")
        }
        step("habs") {
            TeamPage.show(act, page, SportsPage.LEAGUES.first { it.slug == "nhl" }, SportsPage.Side("10", "Canadiens", null, null, false))
            wait(10); shot(top(), "8-habs")
        }
        step("scorers") {
            val box = android.widget.LinearLayout(act).apply { orientation = android.widget.LinearLayout.VERTICAL }
            val t = TopScorers(act, page)
            val ls = listOf("esp.1", "nhl", "nba").map { s -> SportsPage.LEAGUES.first { it.slug == s } }
            t.render(box, ls); wait(12); t.render(box, ls); wait(8); shot(box, "3-scorers")
        }
        step("page") {
            page.refresh()
            for (i in 0 until 90) { if (views(col).any { it is TextView && it.text.toString() == "table" }) break; wait(1) }
            stacks(14)
            wait(5); shot(col, "1-football")
            tap(col, "table"); wait(6); shot(col, "2-table")
        }
    }
}
