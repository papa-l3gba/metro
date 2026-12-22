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
    private fun wait(s: Int) = repeat(s * 5) { Thread.sleep(200); shadowOf(Looper.getMainLooper()).idle() }
    private fun shot(v: View, name: String, w: Int = 768) {
        views(v).forEach { if (it.alpha == 0f) { it.animate().cancel(); it.alpha = 1f; it.translationY = 0f } }
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, w, v.measuredHeight)
        val h = v.measuredHeight.coerceIn(1, 5200)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.BLACK); v.draw(this) }
        File(dir, "$name.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        File(dir, "log.txt").appendText("$name ${v.measuredHeight}\n")
    }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun tap(root: View, text: String) = views(root).filterIsInstance<TextView>().first { it.text.toString() == text }.performClick()
    private fun dialog(d: Dialog): View = (views(d.window!!.decorView).first { it is ScrollView } as ScrollView).getChildAt(0)

    @Test
    fun shots() {
        val log = File(dir, "log.txt")
        val me = Thread.currentThread()
        Thread {
            Thread.sleep(380_000)
            log.appendText("STUCK\n" + me.stackTrace.joinToString("\n") + "\n")
            Runtime.getRuntime().halt(3)
        }.apply { isDaemon = true }.start()
        CrashGuard::class.java.getDeclaredField("installed").apply { isAccessible = true }.setBoolean(null, true)
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        try {
            val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            act.sp.edit().putString("sportTeams", "esp.1|86|Real Madrid\neng.1|364|Liverpool").putString("sportTabKey", "football").commit()
            val page = SportsPage(act)
            val col = page.getChildAt(0).let { (it as ViewGroup).getChildAt(0) }
            act.sp.edit().putString("sportLeagues", "esp.1,eng.1").commit()
            page.refresh(); for (i in 0 until 200) { if (views(col).any { it is TextView && it.text.toString() == "table" }) break; wait(1) }; wait(6); shot(col, "1-football")
            tap(col, "table"); wait(8); shot(col, "2-table")
            tap(col, "top scorers"); wait(15); shot(col, "3-scorers")
            page.refresh()
            val lg = SportsPage.LEAGUES.first()
            TeamPage.show(act, page, lg, SportsPage.Side("86", "Real Madrid", null, "https://a.espncdn.com/i/teamlogos/soccer/500/86.png", false))
            wait(20); shot(dialog(ShadowDialog.getLatestDialog()), "4-team")
            tap(dialog(ShadowDialog.getLatestDialog()), "show more"); wait(3); shot(dialog(ShadowDialog.getLatestDialog()), "5-team-more")
            val m = page.parse(lg, Espn.get(act, "https://site.api.espn.com/apis/site/v2/sports/soccer/esp.1/scoreboard"))
            log.appendText("matches ${m.size} colour ${m.firstOrNull()?.home?.color}\n")
            m.firstOrNull()?.let { MatchCard.show(act, page, it); wait(8); shot(dialog(ShadowDialog.getLatestDialog()), "6-match") }
            for (slug in listOf("nba", "nhl", "nfl", "mlb")) {
                val l = SportsPage.LEAGUES.first { it.slug == slug }
                val u = "https://site.api.espn.com/apis/site/v3/sports/${l.sport}/$slug/leaders?limit=20"
                log.appendText(slug + runCatching { TeamData.boards(l.sport, org.json.JSONObject(Espn.get(act, u))).map { b -> b.title + b.leaders.size + b.leaders.first().let { it.name + it.value + it.team } } } + "\n")
            }
            TeamPage.show(act, page, SportsPage.LEAGUES.first { it.slug == "nba" }, SportsPage.Side("24", "Spurs", null, null, false))
            wait(15); shot(dialog(ShadowDialog.getLatestDialog()), "7-spurs")
            TeamPage.show(act, page, SportsPage.LEAGUES.first { it.slug == "nhl" }, SportsPage.Side("10", "Canadiens", null, null, false))
            wait(15); shot(dialog(ShadowDialog.getLatestDialog()), "8-habs")
            act.sp.edit().putString("sportTabKey", "nhl").commit()
            page.refresh(); tap(col, "top scorers"); wait(12); shot(col, "9-nhl")
        } catch (t: Throwable) {
            log.appendText(t.stackTraceToString())
        }
    }
}
