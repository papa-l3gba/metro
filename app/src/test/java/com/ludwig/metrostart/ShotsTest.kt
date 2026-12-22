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
        step("page") {
            val dl = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            dl.setContentView(page); dl.show()
            page.refresh()
            for (i in 0 until 90) { if (views(col).any { it is TextView && it.text.toString() == "table" }) break; wait(1) }
            wait(5); shot(col, "1-football")
            val row = views(col).first { r -> r.isClickable && r is android.widget.LinearLayout && views(r).any { it is TextView && it.text.toString() == "Hull" } } as ViewGroup
            val mid = row.getChildAt(2)
            fun press(x: Float, y: Float) {
                val now = android.os.SystemClock.uptimeMillis()
                for (a in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val e = android.view.MotionEvent.obtain(now, now + 50, a, x, y, 0); row.dispatchTouchEvent(e)
                }
                wait(4)
                log.appendText("at $x,$y: " + views(top()).filterIsInstance<TextView>().take(4).map { it.text } + "\n")
            }
            press(mid.left + 20f, mid.top + 20f); press(mid.left + 20f, mid.top + 90f); press(mid.left + 200f, mid.top + 20f); press(20f, 50f)
        }
    }
}
