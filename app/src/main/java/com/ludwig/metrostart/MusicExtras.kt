package com.ludwig.metrostart

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * Music page extras (Ludwig, Dec 17): a volume slider for the music volume, and a sleep timer
 * that pauses the music after 15, 30, 45 or 60 minutes. Tap the timer to step through the times
 * and back to off. One delayed task while a timer is set; nothing else runs.
 */
object MusicExtras {

    private val STEPS = intArrayOf(0, 15, 30, 45, 60)
    private val main = Handler(Looper.getMainLooper())
    private var endsAt = 0L // uptime ms, 0 = off
    private var minutes = 0
    private var actRef: WeakReference<MainActivity>? = null
    private var label: WeakReference<TextView>? = null

    private val fire = Runnable {
        endsAt = 0L
        minutes = 0
        runCatching {
            val np = actRef?.get()?.np
            if (np != null && np.isPlaying()) np.playPause()
        }
        label?.get()?.let { show(it) }
    }

    /** Adds the volume slider and the sleep timer to the music page column [col]. */
    @JvmStatic
    fun addTo(act: MainActivity, col: LinearLayout, indent: Int, width: Int) {
        runCatching { build(act, col, indent, width) } // the page still works without them
    }

    private fun build(act: MainActivity, col: LinearLayout, indent: Int, width: Int) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = NothingLook.accentOr(act.accent)
        val am = act.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        if (am != null) {
            val row = LinearLayout(act)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(indent, dp(14), 0, 0)
            val name = TextView(act)
            name.text = "volume"
            name.textSize = 15f
            name.setTextColor(Color.WHITE)
            row.addView(name, LinearLayout.LayoutParams(dp(70), LinearLayout.LayoutParams.WRAP_CONTENT))
            val bar = SeekBar(act)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            bar.max = max
            bar.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            bar.progressTintList = ColorStateList.valueOf(accent)
            bar.thumbTintList = ColorStateList.valueOf(Color.WHITE)
            bar.progressBackgroundTintList = ColorStateList.valueOf(0xFF555555.toInt())
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0) }
                }

                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
            row.addView(bar, LinearLayout.LayoutParams((width - indent - dp(70)).coerceAtLeast(dp(120)), dp(36)))
            col.addView(row)
        }

        val timer = TextView(act)
        timer.textSize = 15f
        timer.setPadding(indent, dp(16), 0, dp(4))
        timer.setTextColor(Color.WHITE)
        label = WeakReference(timer)
        actRef = WeakReference(act)
        show(timer)
        timer.setOnClickListener {
            val i = STEPS.indexOf(minutes)
            minutes = STEPS[(i + 1) % STEPS.size]
            main.removeCallbacks(fire)
            if (minutes > 0) {
                endsAt = SystemClock.uptimeMillis() + minutes * 60_000L
                main.postAtTime(fire, endsAt)
            } else {
                endsAt = 0L
            }
            show(timer)
        }
        col.addView(timer)
    }

    private fun show(t: TextView) {
        val left = if (endsAt > 0L) ((endsAt - SystemClock.uptimeMillis()) / 60_000L + 1).coerceAtLeast(1) else 0
        t.text = if (left > 0) "sleep timer: stops in $left min" else "sleep timer: off"
        t.alpha = if (left > 0) 1f else 0.7f
        t.visibility = View.VISIBLE
    }
}
