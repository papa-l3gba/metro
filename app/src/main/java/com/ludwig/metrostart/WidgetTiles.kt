package com.ludwig.metrostart

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import kotlin.math.abs

/**
 * Standard Android widgets inside Metro tiles (best in wide 4x2 or large 4x4 tiles).
 * A widget tile's key is "widget:<appWidgetId>". Long-press a widget to edit its tile like any
 * other tile.
 */
object WidgetTiles {

    const val PREFIX = "widget:"
    const val REQ_BIND = 31
    const val REQ_CONFIG = 32
    private const val HOST_ID = 0x4D45

    private var host: AppWidgetHost? = null
    private var pendingId = -1
    private var pendingSize = 'w'

    @JvmStatic
    fun isWidget(key: String): Boolean = key.startsWith(PREFIX)

    fun idOf(key: String): Int = key.removePrefix(PREFIX).toIntOrNull() ?: -1

    fun host(ctx: Context): AppWidgetHost =
        host ?: object : AppWidgetHost(ctx.applicationContext, HOST_ID) {
            override fun onCreateView(c: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView =
                TileHostView(c)
        }.also { host = it }

    fun startListening(ctx: Context) {
        try {
            host(ctx).startListening()
        } catch (e: Exception) {
            // a widget provider crashed while we registered: widgets just stay as they are
        }
    }

    fun stopListening(ctx: Context) {
        try {
            host(ctx).stopListening()
        } catch (e: Exception) {
            // nothing to stop
        }
    }

    fun info(ctx: Context, key: String): AppWidgetProviderInfo? {
        val id = idOf(key)
        if (id < 0) return null
        return try {
            AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)
        } catch (e: Exception) {
            null
        }
    }

    fun exists(ctx: Context, key: String): Boolean = info(ctx, key) != null

    fun title(ctx: Context, key: String): String =
        info(ctx, key)?.loadLabel(ctx.packageManager)?.toString() ?: "widget"

    /** Builds the widget view sized to the tile ([tw] x [th] pixels). */
    fun view(a: Activity, key: String, tw: Int, th: Int): View? {
        val inf = info(a, key) ?: return null
        val id = idOf(key)
        return try {
            val v = host(a).createView(a, id, inf)
            val d = a.resources.displayMetrics.density
            val wdp = (tw / d).toInt()
            val hdp = (th / d).toInt()
            @Suppress("DEPRECATION")
            v.updateAppWidgetSize(null, wdp, hdp, wdp, hdp)
            v
        } catch (e: Exception) {
            null
        }
    }

    /** Frees the widget when its tile is unpinned. */
    fun remove(ctx: Context, key: String) {
        val id = idOf(key)
        if (id >= 0) try {
            host(ctx).deleteAppWidgetId(id)
        } catch (e: Exception) {
            // already gone
        }
    }

    /** Lists every widget on the phone; picking one binds it, configures it and pins it. */
    fun pick(a: MainActivity) {
        val awm = AppWidgetManager.getInstance(a)
        val list = try {
            awm.installedProviders.sortedWith(
                compareBy(
                    { it.loadLabel(a.packageManager)?.toString()?.lowercase() ?: "" }
                )
            )
        } catch (e: Exception) {
            emptyList()
        }
        if (list.isEmpty()) {
            Toast.makeText(a, "no widgets found on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = ArrayList<String>()
        val acts = ArrayList<Runnable>()
        for (p in list) {
            val app = try {
                a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(p.provider.packageName, 0)).toString()
            } catch (e: Exception) {
                p.provider.packageName
            }
            val name = p.loadLabel(a.packageManager)?.toString() ?: "widget"
            labels.add(if (name.equals(app, true)) app else "$app: $name")
            acts.add(Runnable { add(a, p) })
        }
        a.showMenu("add a widget tile", labels, acts, -1)
    }

    private fun add(a: MainActivity, p: AppWidgetProviderInfo) {
        val h = host(a)
        val id = h.allocateAppWidgetId()
        pendingId = id
        // big widgets go in a large tile, the rest in a wide one
        val d = a.resources.displayMetrics.density
        pendingSize = if (p.minHeight / d > 160f) 'l' else 'w'
        val ok = try {
            AppWidgetManager.getInstance(a).bindAppWidgetIdIfAllowed(id, p.provider)
        } catch (e: Exception) {
            false
        }
        if (ok) {
            configureOrPin(a, id)
        } else {
            val i = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider)
            try {
                a.startActivityForResult(i, REQ_BIND)
            } catch (e: Exception) {
                h.deleteAppWidgetId(id)
                Toast.makeText(a, "Android didn't let Fenêtres add that widget", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun configureOrPin(a: MainActivity, id: Int) {
        val inf = AppWidgetManager.getInstance(a).getAppWidgetInfo(id)
        if (inf?.configure != null) {
            try {
                host(a).startAppWidgetConfigureActivityForResult(a, id, 0, REQ_CONFIG, null)
                return
            } catch (e: Exception) {
                // no settings screen after all: pin it as it is
            }
        }
        pin(a, id)
    }

    private fun pin(a: MainActivity, id: Int) {
        pendingId = -1
        a.pinSpecial(PREFIX + id, pendingSize)
        a.refreshSettings()
    }

    /** Handles the bind and configure results. Returns true when the result was a widget's. */
    fun onResult(a: MainActivity, req: Int, res: Int, data: Intent?): Boolean {
        if (req != REQ_BIND && req != REQ_CONFIG) return false
        val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId) ?: pendingId
        if (id < 0) return true
        if (res != Activity.RESULT_OK) {
            try {
                host(a).deleteAppWidgetId(id)
            } catch (e: Exception) {
                // already gone
            }
            pendingId = -1
            return true
        }
        if (req == REQ_BIND) configureOrPin(a, id) else pin(a, id)
        return true
    }

    /**
     * A widget inside a tile. The widget gets taps and scrolls as usual; holding it starts tile
     * editing, and while Start is in edit mode the tile gets every touch (to drag it).
     */
    class TileHostView(c: Context) : AppWidgetHostView(c) {
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var longFired = false
        private val longPress = Runnable {
            val tile = parent as? View ?: return@Runnable
            longFired = true
            cancelWidgetPress()
            tile.performLongClick()
        }

        /** Tells the widget its press is over, so it doesn't also act on the hold. */
        private fun cancelWidgetPress() {
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
        }

        private fun editing(): Boolean = (context as? MainActivity)?.editMode == true

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (editing()) return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longFired = false
                    downX = ev.x
                    downY = ev.y
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop) removeCallbacks(longPress)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
            }
            if (longFired) return true
            return super.dispatchTouchEvent(ev)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(longPress)
            super.onDetachedFromWindow()
        }
    }
}
