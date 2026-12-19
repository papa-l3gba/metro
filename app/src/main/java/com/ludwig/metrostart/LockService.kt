package com.ludwig.metrostart

import android.accessibilityservice.AccessibilityService
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Turns the screen off when you double-tap empty space on Start, like One UI's own home screen.
 * Android only lets an app lock the screen through an accessibility service; this one reads
 * nothing (no window content, no events used).
 */
class LockService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (running?.get() === this) running = null
        super.onDestroy()
    }

    companion object {
        private var running: WeakReference<LockService>? = null

        // the double tap on empty space
        private var downX = 0f
        private var downY = 0f
        private var downAt = 0L
        private var lastTapAt = 0L
        private var lastX = 0f
        private var lastY = 0f

        /** Watches Start's touches; never takes them. */
        @JvmStatic
        fun onStartTouch(act: MainActivity, ev: MotionEvent) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    downAt = SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_UP -> {
                    val now = SystemClock.uptimeMillis()
                    val slop = ViewConfiguration.get(act).scaledTouchSlop
                    val still = abs(ev.rawX - downX) < slop && abs(ev.rawY - downY) < slop
                    if (!still || now - downAt > ViewConfiguration.getTapTimeout() * 2L || act.editMode || onTile(act, ev.rawX, ev.rawY)) {
                        lastTapAt = 0L
                        return
                    }
                    val near = hypot(ev.rawX - lastX, ev.rawY - lastY) < 48f * act.density
                    if (lastTapAt != 0L && now - lastTapAt < ViewConfiguration.getDoubleTapTimeout() && near) {
                        lastTapAt = 0L
                        lock(act)
                    } else {
                        lastTapAt = now
                        lastX = ev.rawX
                        lastY = ev.rawY
                    }
                }
                MotionEvent.ACTION_CANCEL -> lastTapAt = 0L
            }
        }

        private fun onTile(act: MainActivity, x: Float, y: Float): Boolean {
            val r = Rect()
            for (v in act.tileViews.values) {
                if (v.isShown && v.getGlobalVisibleRect(r) && r.contains(x.toInt(), y.toInt())) return true
            }
            return false
        }

        private fun lock(act: MainActivity) {
            val s = running?.get()
            if (s != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                return
            }
            AlertDialog.Builder(act)
                .setTitle("double-tap to lock")
                .setMessage(
                    "To turn the screen off with a double-tap, Android needs you to switch on " +
                        "\"Fenêtres double-tap to lock\" under Accessibility > Installed apps. It reads nothing.\n\n" +
                        "If Android says it's a restricted setting: open Fenêtres' app info, tap ⋮ and " +
                        "\"Allow restricted settings\", then try again."
                )
                .setPositiveButton("open settings") { _, _ ->
                    runCatching {
                        act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                .setNegativeButton("not now", null)
                .show()
            .also { CardMotion.rise(it.window?.decorView) }
        }
    }
}
