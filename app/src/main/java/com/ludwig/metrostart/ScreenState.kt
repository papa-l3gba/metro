package com.ludwig.metrostart

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager

/**
 * Knows whether the screen is on. Start listens while it exists: the moment the screen goes
 * off, every live tile stops (battery), even on phones that keep Start resumed a moment longer
 * behind the lock screen. Main thread only; any failure leaves the screen counted as on.
 */
object ScreenState {

    /** The screen is on (true until told otherwise, so nothing ever stays asleep by mistake). */
    @JvmStatic
    var on = true
        private set

    private var receiver: BroadcastReceiver? = null
    private var owner: Any? = null

    /** Starts listening; [changed] gets true when the screen comes on, false when it goes off. */
    @JvmStatic
    fun watch(ctx: Context, changed: (Boolean) -> Unit) {
        receiver?.let { old -> runCatching { ctx.applicationContext.unregisterReceiver(old) } }
        receiver = null
        on = runCatching {
            (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        }.getOrDefault(true)
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val now = when (i?.action) {
                    Intent.ACTION_SCREEN_OFF -> false
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> true
                    else -> return
                }
                if (now == on) return
                on = now
                CrashGuard.safe("screen state") { changed(now) }
            }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.applicationContext.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.applicationContext.registerReceiver(r, f)
            }
            receiver = r
            owner = ctx
        }.onFailure {
            on = true
            CrashGuard.record("screen state", it)
        }
    }

    /** Stops listening, unless a newer Start (a recreated one) took over meanwhile. */
    @JvmStatic
    fun stop(ctx: Context) {
        if (owner !== ctx) return
        val r = receiver ?: return
        receiver = null
        owner = null
        runCatching { ctx.applicationContext.unregisterReceiver(r) }
    }
}
