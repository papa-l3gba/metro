package com.ludwig.metrostart

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nothing style widgets as tiles, pinned from Settings > tiles (never auto-pinned):
 *  - "dotbattery": a dot-matrix battery that fills in the accent, the level in the dot font.
 *  - "steps": today's steps in the dot font with a row of dots towards 10,000.
 * Both draw themselves (no layout to break), only work while Start is visible, and if anything
 * fails they still show their name so the tile stays movable and removable.
 */
object DotWidgets {

    const val BATTERY = "dotbattery"
    const val STEPS = "steps"
    const val REQ_STEPS = 57
    private const val GOAL = 10_000

    @JvmStatic
    fun isDotWidget(key: String?): Boolean = key == BATTERY || key == STEPS

    @JvmStatic
    fun title(key: String?): String = if (key == STEPS) "steps" else "battery"

    @JvmStatic
    fun build(act: MainActivity, t: FrameLayout, key: String, size: Char) {
        val v: View = if (key == STEPS) StepsView(act, act.sp, size) else BatteryView(act, size)
        t.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /** A tap: battery opens Android's battery page, steps asks for access or opens a health app. */
    @JvmStatic
    fun tap(act: MainActivity, key: String) {
        if (key == STEPS) {
            if (!stepsAllowed(act)) {
                if (Build.VERSION.SDK_INT >= 29) act.askPermission(Manifest.permission.ACTIVITY_RECOGNITION, REQ_STEPS, "physical activity")
                return
            }
            for (pkg in HEALTH) {
                val i = runCatching { act.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
                if (runCatching { act.startActivity(i) }.isSuccess) return
            }
            return
        }
        runCatching { act.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { act.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) } }
    }

    private val HEALTH = listOf("com.sec.android.app.shealth", "com.google.android.apps.fitness", "com.google.android.apps.healthdata")

    @JvmStatic
    fun stepsAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun accent(): Int = if (NothingLook.enabled) NothingLook.RED else Color.WHITE

    private fun ink(): Int = if (NothingLook.enabled) NothingLook.ink() else Color.WHITE

    private fun dim(c: Int): Int = (c and 0x00FFFFFF) or 0x30000000

    private fun label(c: Int): Int = (c and 0x00FFFFFF) or 0x99000000.toInt()

    /** Shared drawing: big dot-font number, small mono label. */
    private abstract class DotTile(ctx: Context, val size: Char) : View(ctx) {
        val d = ctx.resources.displayMetrics.density
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        val dots: Typeface? = runCatching { ctx.resources.getFont(R.font.doto_black) }.getOrNull()
        val mono: Typeface? = runCatching { ctx.resources.getFont(R.font.space_mono) }.getOrNull()

        fun big(c: Canvas, s: String, x: Float, base: Float, px: Float, color: Int) {
            tp.typeface = dots ?: Typeface.DEFAULT_BOLD
            tp.textSize = px
            tp.color = color
            tp.textAlign = Paint.Align.LEFT
            c.drawText(s, x, base, tp)
        }

        fun small(c: Canvas, s: String, x: Float, base: Float, color: Int) {
            tp.typeface = mono ?: Typeface.MONOSPACE
            tp.textSize = 10f * d
            tp.color = color
            tp.textAlign = Paint.Align.LEFT
            c.drawText(s.uppercase(Locale.getDefault()), x, base, tp)
        }

        fun fitBig(s: String, want: Float, maxW: Float): Float {
            tp.typeface = dots ?: Typeface.DEFAULT_BOLD
            tp.textSize = want
            val w = tp.measureText(s)
            return if (w > maxW && w > 0f) want * maxW / w else want
        }
    }

    private class BatteryView(ctx: Context, size: Char) : DotTile(ctx, size) {
        var pct = -1
        var charging = false
        var registered = false

        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                read(i)
            }
        }

        fun read(i: Intent?) {
            val b = i ?: return
            val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val status = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val np = if (level < 0) -1 else (level * 100f / scale).toInt().coerceIn(0, 100)
            val nc = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            if (np != pct || nc != charging) {
                pct = np
                charging = nc
                invalidate()
            }
        }

        fun listen(on: Boolean) {
            if (on == registered) return
            runCatching {
                if (on) {
                    val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                    val sticky = if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(rx, f, Context.RECEIVER_EXPORTED)
                    else context.registerReceiver(rx, f)
                    read(sticky)
                } else context.unregisterReceiver(rx)
                registered = on
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            listen(windowVisibility == VISIBLE)
        }

        override fun onDetachedFromWindow() {
            listen(false)
            super.onDetachedFromWindow()
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (isAttachedToWindow) listen(visibility == VISIBLE)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val pad = (if (size == 's') 6f else 10f) * d
            val acc = accent()
            val ink = ink()
            val low = pct in 0..20 && !charging
            // the battery: a grid of dots, the body fills from the left, a small cap on the right
            val cols = if (size == 's') 8 else 12
            val rows = if (size == 's') 3 else 4
            val bodyW = w - 2 * pad
            val pitch = minOf(bodyW / (cols + 1.2f), (h * if (size == 's') 0.42f else 0.36f) / rows)
            val r = pitch * 0.36f
            val x0 = pad + pitch / 2f
            val y0 = pad + pitch / 2f
            val lit = if (pct < 0) 0 else Math.round(pct / 100f * cols)
            for (i in 0 until cols) for (j in 0 until rows) {
                p.color = if (i < lit) (if (low) NothingLook.RED else acc) else dim(ink)
                c.drawCircle(x0 + i * pitch, y0 + j * pitch, r, p)
            }
            p.color = dim(ink)
            for (j in 1 until rows - 1) c.drawCircle(x0 + cols * pitch, y0 + j * pitch, r, p)
            val text = if (pct < 0) "--" else "$pct%"
            val bottom = h - pad
            if (size == 's') {
                big(c, text, pad, bottom, fitBig(text, 20f * d, w - 2 * pad), ink)
            } else {
                small(c, if (charging) (if (pct >= 100) "charged" else "charging") else "battery", pad, bottom, label(ink))
                big(c, text, pad, bottom - 16f * d, fitBig(text, if (size == 'm') 36f * d else 48f * d, w - 2 * pad), ink)
            }
        }
    }

    private class StepsView(ctx: Context, val sp: SharedPreferences?, size: Char) : DotTile(ctx, size), SensorEventListener {
        var steps = -1
        var listening = false
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor: Sensor? = runCatching { sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) }.getOrNull()

        init {
            steps = runCatching { if (sameDay()) sp?.getInt("stepsToday", -1) ?: -1 else -1 }.getOrDefault(-1)
        }

        fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

        fun sameDay(): Boolean = runCatching { sp?.getString("stepsDay", null) == today() }.getOrDefault(false)

        fun listen(on: Boolean) {
            val m = sm ?: return
            val s = sensor ?: return
            if (on == listening) return
            if (on && !stepsAllowed(context)) return
            runCatching {
                // batched: the step chip collects steps itself, so a report every few seconds is plenty
                if (on) m.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL, 5_000_000) else m.unregisterListener(this)
                listening = on
            }
        }

        override fun onSensorChanged(e: SensorEvent?) {
            val total = e?.values?.firstOrNull()?.toLong() ?: return
            runCatching {
                val p = sp ?: return@runCatching
                val day = today()
                var base = p.getLong("stepsBase", -1L)
                var carry = p.getLong("stepsCarry", 0L)
                val last = p.getLong("stepsLast", -1L)
                if (p.getString("stepsDay", null) != day) {
                    // a new day starts from the counter as it is now
                    base = total
                    carry = 0L
                } else if (base < 0L) {
                    base = total
                } else if (last >= 0L && total < last) {
                    // the phone restarted: the counter began again at 0, keep what we had
                    carry += last - base
                    base = 0L
                }
                val n = (carry + total - base).coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                p.edit().putString("stepsDay", day).putLong("stepsBase", base).putLong("stepsCarry", carry)
                    .putLong("stepsLast", total).putInt("stepsToday", n).apply()
                if (n != steps) {
                    steps = n
                    invalidate()
                }
            }
        }

        override fun onAccuracyChanged(s: Sensor?, a: Int) {}

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            listen(windowVisibility == VISIBLE)
        }

        override fun onDetachedFromWindow() {
            listen(false)
            super.onDetachedFromWindow()
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (isAttachedToWindow) listen(visibility == VISIBLE)
            if (visibility == VISIBLE && !sameDay() && steps != 0) {
                steps = if (sensor == null || !stepsAllowed(context)) -1 else 0
                invalidate()
            }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val pad = (if (size == 's') 6f else 10f) * d
            val acc = accent()
            val ink = ink()
            val bottom = h - pad
            val note = when {
                sensor == null -> "no step sensor"
                !stepsAllowed(context) -> "tap to allow"
                else -> "steps"
            }
            val shown = if (steps < 0) (if (sensor != null && stepsAllowed(context)) "0" else "--") else steps.toString()
            if (size == 's') {
                big(c, shown, pad, bottom, fitBig(shown, 20f * d, w - 2 * pad), ink)
                return
            }
            // progress to 10,000 as a row of dots at the top, lit in the accent
            val n = if (size == 'm') 10 else 20
            val pitch = (w - 2 * pad) / n
            val r = minOf(pitch * 0.34f, 4f * d)
            val lit = if (steps <= 0) 0 else ((steps.toFloat() / GOAL) * n).toInt().coerceIn(0, n)
            for (i in 0 until n) {
                p.color = if (i < lit) acc else dim(ink)
                c.drawCircle(pad + pitch * (i + 0.5f), pad + r, r, p)
            }
            small(c, note, pad, bottom, label(ink))
            big(c, shown, pad, bottom - 16f * d, fitBig(shown, if (size == 'm') 36f * d else 48f * d, w - 2 * pad), ink)
        }
    }
}
