package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import java.util.Locale

/**
 * Live folders (Ludwig, Dec 23), like Windows Phone 8.1: a folder opens right on Start. The tiles
 * under it slide down and its apps show as tiles in between; tap the folder, an empty spot or back
 * to close it. The folder's tile shows how many notifications wait inside, each app in it its own.
 */
object FolderStrip {

    private const val MOVE_MS = 260L
    private val EASE = DecelerateInterpolator(1.8f)

    private class Open(val pin: MainActivity.Pin, val view: FrameLayout, val push: Int, val moved: List<MainActivity.Pin>, val apps: List<MainActivity.Pin>)

    private var open: Open? = null

    // ---------------------------------------------------------------- counts

    /** Waiting notifications of all apps in a folder; an app that is in it twice counts once. */
    @JvmStatic
    fun count(act: MainActivity, folderKey: String): Int = runCatching {
        FolderController.folderApps(act, folderKey).mapNotNull { act.byKey[it]?.pkg }.distinct()
            .sumOf { MediaListener.count(it) }
    }.getOrDefault(0)

    /** The count in a tile's bottom right corner, kept up to date by MainActivity.updateBadges. */
    @JvmStatic
    fun addCount(act: MainActivity, t: FrameLayout, pin: MainActivity.Pin) {
        val small = pin.size == 's'
        val v = TextView(act).apply {
            setTextColor(Color.WHITE)
            textSize = if (small) 11f else 14f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            includeFontPadding = false
            setPadding(act.dp(4f), act.dp(2f), act.dp(if (small) 4f else 8f), act.dp(if (small) 3f else 6f))
            visibility = View.GONE
        }
        TileGrid.keepSize(v)
        NothingLook.badge(v)
        t.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
        act.badgeViews[pin] = v
    }

    // ---------------------------------------------------------------- open and close

    @JvmStatic
    fun toggle(act: MainActivity, pin: MainActivity.Pin) {
        val was = open?.pin
        close(act, was !== pin)
        if (was !== pin) CrashGuard.safe("open folder") { show(act, pin) }
    }

    @JvmStatic
    fun isOpen(): Boolean = open != null

    /**
     * Where the apps go: right under the folder, or a bit lower when a bigger tile next to it
     * reaches further down, so no tile is ever cut through.
     */
    fun lineUnder(folder: Rect, tiles: Collection<Rect>): Int {
        var y = folder.bottom
        while (true) {
            y = tiles.filter { it.top < y && it.bottom > y }.maxOfOrNull { it.bottom } ?: return y
        }
    }

    private fun show(act: MainActivity, pin: MainActivity.Pin) {
        val at = act.pinRects[pin] ?: return
        val entries = FolderController.folderApps(act, pin.key).mapNotNull { act.byKey[it] }
        if (entries.isEmpty()) return
        val unit = act.unit
        val gap = act.gap
        val side = 2 * unit + gap
        val per = (act.cols / 2).coerceAtLeast(1)
        val head = act.dp(34f)
        val rows = (entries.size + per - 1) / per
        val height = head + rows * (side + gap)
        val y = lineUnder(at, act.pinRects.values)

        val strip = FrameLayout(act).apply {
            clipChildren = false
            isClickable = true
            setOnClickListener { close(act, true) }
        }
        val name = TextView(act).apply {
            text = FolderController.folderName(act, pin.key).lowercase(Locale.getDefault())
            setTextColor(Color.WHITE)
            textSize = 18f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            typeface = TileFont.light(this) ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(act.margin + act.dp(2f), 0, act.margin, 0)
        }
        strip.addView(name, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, head, Gravity.TOP))
        val pins = ArrayList<MainActivity.Pin>()
        entries.forEachIndexed { i, e ->
            val p = MainActivity.Pin(e.key, 'm')
            val t = appTile(act, pin, p, e, side)
            val lp = FrameLayout.LayoutParams(side, side, Gravity.TOP or Gravity.START)
            lp.leftMargin = act.margin + (i % per) * (side + gap)
            lp.topMargin = head + (i / per) * (side + gap)
            strip.addView(t, lp)
            pins.add(p)
            // the apps drop into place one after another
            t.alpha = 0f
            t.translationY = -act.dp(26f).toFloat()
            t.animate().alpha(1f).translationY(0f).setStartDelay(60L + 25L * i.coerceAtMost(8)).setDuration(MOVE_MS)
                .setInterpolator(EASE).start()
        }
        // under the tiles, so the ones sliding away uncover it
        act.canvas.addView(strip, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.TOP or Gravity.START))
        strip.translationY = y.toFloat() + gap

        val moved = act.pinRects.filter { it.value.top >= y }.keys.toList()
        open = Open(pin, strip, height, moved, pins)
        move(act, moved, height, true)
        act.canvas.minimumHeight = act.canvasBase + height
        act.updateBadges()
        // scroll just enough to see the apps, never so far that the folder itself leaves
        act.startScroll.post {
            if (open?.view !== strip) return@post
            val end = y + height + act.dockSpace() - act.startScroll.height
            val to = minOf(end, at.top - gap)
            if (to > act.startScroll.scrollY) act.startScroll.smoothScrollTo(0, to)
        }
    }

    /** Slides the tiles and remembers their new spots, so every other animation lands there too. */
    private fun move(act: MainActivity, pins: List<MainActivity.Pin>, by: Int, animate: Boolean) {
        for (p in pins) {
            val r = act.pinRects[p] ?: continue
            r.offset(0, by)
            val v = act.tileViews[p] ?: continue
            v.animate().cancel()
            WpMotion.rest(v)
            if (animate) {
                v.animate().translationY(r.top.toFloat()).setStartDelay(0L).setDuration(MOVE_MS).setInterpolator(EASE).start()
            } else {
                v.translationY = r.top.toFloat()
            }
        }
    }

    @JvmStatic
    fun close(act: MainActivity, animate: Boolean) {
        val o = open ?: return
        open = null
        CrashGuard.safe("close folder") {
            move(act, o.moved, -o.push, animate)
            act.canvas.minimumHeight = act.canvasBase
            if (animate) {
                o.view.animate().alpha(0f).setDuration(120L).withEndAction { drop(act, o) }.start()
            } else {
                drop(act, o)
            }
        }
    }

    /** Start is being laid out again, which puts every tile on its own spot: only the apps go. */
    @JvmStatic
    fun forget(act: MainActivity) {
        val o = open ?: return
        open = null
        drop(act, o)
    }

    private fun drop(act: MainActivity, o: Open) {
        for (p in o.apps) act.badgeViews.remove(p)
        for (i in 0 until o.view.childCount) act.frosted.remove(o.view.getChildAt(i))
        (o.view.parent as? ViewGroup)?.removeView(o.view)
    }

    // ---------------------------------------------------------------- one app

    private fun appTile(act: MainActivity, folder: MainActivity.Pin, p: MainActivity.Pin, e: MainActivity.AppEntry, side: Int): View {
        val t = FrameLayout(act)
        act.paintTile(t, act.colorFor(e.key), e.key)
        t.outlineProvider = if (act.glass || act.modern || NothingLook.enabled) act.rounded() else ViewOutlineProvider.BOUNDS
        t.clipToOutline = true
        t.contentDescription = e.label
        act.addGlyph(t, e, (side * 0.42f).toInt(), Gravity.CENTER, true)
        val label = act.label(TileNames.of(act.sp, e.key, e.label), 12f).apply {
            setPadding(act.dp(8f), 0, act.dp(28f), act.dp(6f))
        }
        NothingLook.label(label)
        TextFit.oneLine(label, 0.75f)
        t.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
        addCount(act, t, p)
        Tilt.attachRow(t)
        t.setOnClickListener { act.launch(e, t) }
        t.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val labels = ArrayList<String>()
            val acts = ArrayList<Runnable>()
            if (!StartLock.on(act)) {
                labels.add("take out of folder")
                acts.add(Runnable { FolderController.takeOutOfFolder(act, folder, e.key) })
            }
            labels.add("app info")
            acts.add(Runnable { AppCatalog.openAppDetails(act, e) })
            act.showMenu(e.label.lowercase(Locale.getDefault()), labels, acts)
            true
        }
        return t
    }
}
