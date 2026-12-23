package com.ludwig.metrostart

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Standard Android widgets inside Metro tiles (best in wide 4x2 or large 4x4 tiles).
 * A widget tile's key is "widget:<appWidgetId>". Each widget's provider ComponentName is also
 * persisted in prefs so restoring a layout backup on a new phone or reinstall keeps the tile in
 * its exact spot and re-binds the widget instead of dropping it.
 */
object WidgetTiles {

    const val PREFIX = "widget:"
    const val REQ_BIND = 31
    const val REQ_CONFIG = 32
    private const val HOST_ID = 0x4D45
    private const val PREF_PROVIDER = "widgetProvider_"
    private const val PREF_TITLE = "widgetTitle_"

    private var host: AppWidgetHost? = null
    private var pendingId = -1
    private var pendingSize = 'w'
    private var rebindingOldKey: String? = null

    @JvmStatic
    fun isWidget(key: String): Boolean = key.startsWith(PREFIX)

    fun idOf(key: String): Int = key.removePrefix(PREFIX).toIntOrNull() ?: -1

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)

    private fun savedProvider(ctx: Context, key: String): ComponentName? =
        prefs(ctx).getString(PREF_PROVIDER + key, null)?.let { ComponentName.unflattenFromString(it) }

    private fun saveMeta(ctx: Context, key: String, info: AppWidgetProviderInfo) {
        val label = runCatching { info.loadLabel(ctx.packageManager)?.toString() }.getOrNull()
        val ed = prefs(ctx).edit().putString(PREF_PROVIDER + key, info.provider.flattenToString())
        if (!label.isNullOrBlank()) ed.putString(PREF_TITLE + key, label)
        ed.apply()
    }

    private fun installedProviderInfo(ctx: Context, cn: ComponentName): AppWidgetProviderInfo? = try {
        AppWidgetManager.getInstance(ctx).installedProviders.firstOrNull { it.provider == cn }
    } catch (e: Exception) {
        null
    }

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
        val live = try {
            AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)
        } catch (e: Exception) {
            null
        }
        val expected = savedProvider(ctx, key)
        if (live != null) {
            if (expected == null) {
                // Backfill metadata for widgets pinned by older builds so future backups carry their provider
                saveMeta(ctx, key, live)
                return live
            }
            if (live.provider == expected) return live
        }
        return null
    }

    fun exists(ctx: Context, key: String): Boolean {
        if (info(ctx, key) != null) return true
        val saved = savedProvider(ctx, key) ?: return false
        return installedProviderInfo(ctx, saved) != null
    }

    fun title(ctx: Context, key: String): String {
        info(ctx, key)?.loadLabel(ctx.packageManager)?.toString()?.let { return it }
        savedProvider(ctx, key)?.let { cn ->
            installedProviderInfo(ctx, cn)?.loadLabel(ctx.packageManager)?.toString()?.let { return it }
        }
        return prefs(ctx).getString(PREF_TITLE + key, null) ?: "widget"
    }

    /** Builds the widget view sized to the tile ([tw] x [th] pixels), or a restore prompt after backup restore. */
    fun view(a: Activity, key: String, tw: Int, th: Int): View? {
        var activeKey = key
        var inf = info(a, activeKey)
        if (inf == null && a is MainActivity) {
            val saved = savedProvider(a, key)
            val providerInfo = saved?.let { installedProviderInfo(a, it) }
            if (providerInfo != null) {
                // Try silent re-bind first (works when bind permission is already granted)
                val newId = host(a).allocateAppWidgetId()
                val bound = runCatching {
                    AppWidgetManager.getInstance(a).bindAppWidgetIdIfAllowed(newId, providerInfo.provider)
                }.getOrDefault(false)
                if (bound && providerInfo.configure == null) {
                    val newKey = PREFIX + newId
                    replaceWidgetKey(a, key, newKey, providerInfo)
                    activeKey = newKey
                    inf = info(a, activeKey)
                } else {
                    runCatching { host(a).deleteAppWidgetId(newId) }
                    return restorePlaceholder(a, key, providerInfo)
                }
            }
        }
        val validInfo = inf ?: return null
        val id = idOf(activeKey)
        return try {
            val v = host(a).createView(a, id, validInfo)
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

    private fun restorePlaceholder(a: MainActivity, oldKey: String, providerInfo: AppWidgetProviderInfo): View {
        val label = title(a, oldKey)
        return FrameLayout(a).apply {
            val tv = TextView(a).apply {
                text = "$label\ntap to restore widget"
                setTextColor(Color.WHITE)
                textSize = 15f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                setPadding(a.dp(12f), a.dp(12f), a.dp(12f), a.dp(12f))
            }
            addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            setOnClickListener {
                if (a.editMode) return@setOnClickListener
                rebind(a, oldKey, providerInfo)
            }
            setOnLongClickListener {
                (parent as? View)?.performLongClick() ?: false
            }
        }
    }

    private fun rebind(a: MainActivity, oldKey: String, p: AppWidgetProviderInfo) {
        val h = host(a)
        val id = h.allocateAppWidgetId()
        pendingId = id
        rebindingOldKey = oldKey
        val ok = runCatching {
            AppWidgetManager.getInstance(a).bindAppWidgetIdIfAllowed(id, p.provider)
        }.getOrDefault(false)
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
                rebindingOldKey = null
                Toast.makeText(a, "Android didn't let Fenêtres restore that widget", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun replaceWidgetKey(a: MainActivity, oldKey: String, newKey: String, info: AppWidgetProviderInfo) {
        saveMeta(a, newKey, info)
        for (pin in a.pins) {
            if (pin.key == oldKey) pin.key = newKey
        }
        a.customColors[oldKey]?.let { c ->
            a.customColors.remove(oldKey)
            a.customColors[newKey] = c
            a.saveCustomColors()
        }
        prefs(a).edit().remove(PREF_PROVIDER + oldKey).remove(PREF_TITLE + oldKey).apply()
        a.savePins()
    }

    /** The widget's tile is unpinned: kept until no undo step needs it, then freed (StartUndo.kt). */
    fun remove(ctx: Context, key: String) = StartUndo.trash(ctx, key)

    /** Gives the widget back to Android. */
    fun free(ctx: Context, key: String) {
        val id = idOf(key)
        if (id >= 0) try {
            host(ctx).deleteAppWidgetId(id)
        } catch (e: Exception) {
            // already gone
        }
        prefs(ctx).edit().remove(PREF_PROVIDER + key).remove(PREF_TITLE + key).apply()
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
        rebindingOldKey = null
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
        val newKey = PREFIX + id
        val inf = runCatching { AppWidgetManager.getInstance(a).getAppWidgetInfo(id) }.getOrNull()
        val oldKey = rebindingOldKey
        rebindingOldKey = null
        if (oldKey != null && inf != null) {
            replaceWidgetKey(a, oldKey, newKey, inf)
            a.rebuildStart()
            a.refreshSettings()
            return
        }
        if (inf != null) saveMeta(a, newKey, inf)
        a.pinSpecial(newKey, pendingSize)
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
            rebindingOldKey = null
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
