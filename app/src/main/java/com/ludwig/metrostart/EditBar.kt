package com.ludwig.metrostart

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout

/**
 * Windows Phone style tile edit buttons (Ludwig, Dec 11): when a tile is long-pressed, round white
 * buttons sit on its corners, half outside the tile like on WP 8.1: unpin at the top right, resize
 * at the bottom right (the arrow points the way the tile will grow or shrink). The bottom left one
 * keeps the tile's options (shortcuts, colour, size, icon). They follow the tile while it moves.
 */
object EditBar {

    private const val TAG = "wpEditBar"
    private const val UNPIN = 0
    private const val GROW = 1
    private const val SHRINK = 2
    private const val OPTIONS = 3

    /** Touch size and drawn circle, in dp. */
    private const val TOUCH_DP = 44f
    private const val CIRCLE_DP = 31f

    /** The listener that keeps the buttons on the tile's corners, while they show. */
    private var following: ViewTreeObserver.OnPreDrawListener? = null
    private var followOn: FrameLayout? = null
    private var followTile: View? = null

    @JvmStatic
    fun show(
        canvas: FrameLayout,
        tile: View,
        shrinks: Boolean,
        onUnpin: Runnable,
        onResize: Runnable,
        onOptions: Runnable,
    ) {
        hide(canvas)
        val ctx = canvas.context
        val d = ctx.resources.displayMetrics.density
        val size = (TOUCH_DP * d).toInt()
        val unpin = button(ctx, UNPIN, "unpin", onUnpin)
        val resize = button(ctx, if (shrinks) SHRINK else GROW, "resize", onResize)
        val options = button(ctx, OPTIONS, "shortcuts, colour, size, icon", onOptions)
        val all = listOf(unpin, resize, options)
        for (b in all) {
            canvas.addView(b, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.START))
            b.alpha = 0f
            b.scaleX = 0.6f
            b.scaleY = 0.6f
            b.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150)
                .setInterpolator(MainActivity.SNAPPY).start()
        }
        // the buttons ride on the tile's corners, wherever it is drawn (scaled, dragged, scrolled)
        val follow = ViewTreeObserver.OnPreDrawListener {
            if (unpin.parent == null || tile.parent == null) {
                canvas.post { hide(canvas) }
                return@OnPreDrawListener true
            }
            place(canvas, tile, unpin, resize, options, size, d)
            true
        }
        following = follow
        followOn = canvas
        followTile = tile
        canvas.viewTreeObserver.addOnPreDrawListener(follow)
        place(canvas, tile, unpin, resize, options, size, d)
    }

    /** Takes the buttons away if they sit on [tile] (or on a tile that is gone). */
    @JvmStatic
    fun hideFor(canvas: FrameLayout?, tile: View?) {
        val on = followTile
        if (on == null || on === tile || on.parent == null) hide(canvas)
    }

    @JvmStatic
    fun hide(canvas: FrameLayout?) {
        val c = canvas ?: return
        val l = following
        val on = followOn
        if (l != null && on != null) runCatching { on.viewTreeObserver.removeOnPreDrawListener(l) }
        following = null
        followOn = null
        followTile = null
        for (i in c.childCount - 1 downTo 0) {
            val v = c.getChildAt(i)
            if (TAG == v.tag) c.removeViewAt(i)
        }
    }

    private fun place(canvas: FrameLayout, tile: View, unpin: View, resize: View, options: View, size: Int, d: Float) {
        val w = tile.width.toFloat()
        val h = tile.height.toFloat()
        if (w <= 0f || h <= 0f) return
        // the tile as drawn: its spot plus its scale around the pivot
        val l = tile.x + tile.pivotX * (1f - tile.scaleX)
        val t = tile.y + tile.pivotY * (1f - tile.scaleY)
        val r = l + w * tile.scaleX
        val b = t + h * tile.scaleY
        val inset = 3f * d
        val half = size / 2f
        // hidden while the tile is being dragged, back when it lands
        val vis = if (tile.scaleX > 1.06f) View.INVISIBLE else View.VISIBLE
        put(canvas, unpin, r - inset, t + inset, half, vis)
        put(canvas, resize, r - inset, b - inset, half, vis)
        put(canvas, options, l + inset, b - inset, half, vis)
    }

    private fun put(canvas: FrameLayout, v: View, cx: Float, cy: Float, half: Float, vis: Int) {
        // never pushed off the page: kept inside the Start area at the sides and the top
        val maxX = (canvas.width - half).coerceAtLeast(half)
        val x = cx.coerceIn(half, maxX) - half
        val y = cy.coerceAtLeast(half) - half
        if (v.translationX != x) v.translationX = x
        if (v.translationY != y) v.translationY = y
        if (v.visibility != vis) v.visibility = vis
    }

    private fun button(ctx: Context, kind: Int, desc: String, action: Runnable): View {
        val v = RoundButton(ctx, kind)
        v.tag = TAG
        v.contentDescription = desc
        v.isClickable = true
        v.elevation = 14f * ctx.resources.displayMetrics.density // always above the lifted tile
        v.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            runCatching { action.run() }.onFailure { e -> CrashGuard.record("edit button $desc", e) }
        }
        return v
    }

    /** A white circle with a black glyph, like the Windows Phone 8.1 tile edit buttons. */
    private class RoundButton(ctx: Context, private val kind: Int) : View(ctx) {
        private val circle = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val d = ctx.resources.displayMetrics.density

        init {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    val r = CIRCLE_DP * d / 2f
                    val cx = view.width / 2f
                    val cy = view.height / 2f
                    outline.setOval((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
                }
            }
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = CIRCLE_DP * d / 2f
            val invert = NothingLook.enabled && NothingLook.light
            val fill = when {
                invert && isPressed -> 0xFF333333.toInt()
                invert -> 0xFF141414.toInt()
                isPressed -> 0xFFCCCCCC.toInt()
                else -> Color.WHITE
            }
            val fg = if (invert) Color.WHITE else Color.BLACK
            circle.style = Paint.Style.FILL
            circle.color = fill
            c.drawCircle(cx, cy, r, circle)
            if (!invert) {
                circle.style = Paint.Style.STROKE
                circle.strokeWidth = maxOf(1f, 0.8f * d)
                circle.color = 0x26000000
                c.drawCircle(cx, cy, r - circle.strokeWidth / 2f, circle)
            }
            // glyph on a 24 unit grid inside the circle
            val g = r * 1.15f
            c.save()
            c.translate(cx - g / 2f, cy - g / 2f)
            c.scale(g / 24f, g / 24f)
            ink.color = fg
            when (kind) {
                UNPIN -> drawUnpin(c, fill, fg)
                GROW -> drawArrow(c, grow = true)
                SHRINK -> drawArrow(c, grow = false)
                else -> drawOptions(c)
            }
            c.restore()
        }

        /** A push pin with a slash through it. */
        private fun drawUnpin(c: Canvas, bg: Int, fg: Int) {
            ink.style = Paint.Style.FILL
            c.save()
            c.rotate(45f, 12f, 12f)
            path.reset()
            path.addRect(9f, 2.5f, 15f, 4.5f, Path.Direction.CW)
            path.moveTo(10f, 4.5f)
            path.lineTo(14f, 4.5f)
            path.lineTo(14.8f, 11f)
            path.lineTo(9.2f, 11f)
            path.close()
            path.addRect(6.5f, 11f, 17.5f, 13f, Path.Direction.CW)
            c.drawPath(path, ink)
            ink.style = Paint.Style.STROKE
            ink.strokeCap = Paint.Cap.ROUND
            ink.strokeWidth = 1.6f
            c.drawLine(12f, 13f, 12f, 21.5f, ink)
            c.restore()
            // the slash, with a matching background edge so it reads over the pin
            ink.strokeWidth = 4.2f
            ink.color = bg
            c.drawLine(4.5f, 4.5f, 19.5f, 19.5f, ink)
            ink.color = fg
            ink.strokeWidth = 1.8f
            c.drawLine(4.5f, 4.5f, 19.5f, 19.5f, ink)
        }

        /** A diagonal arrow: down right when the tile grows, up left when it goes back to small. */
        private fun drawArrow(c: Canvas, grow: Boolean) {
            c.save()
            if (!grow) c.rotate(180f, 12f, 12f)
            ink.style = Paint.Style.STROKE
            ink.strokeCap = Paint.Cap.ROUND
            ink.strokeJoin = Paint.Join.ROUND
            ink.strokeWidth = 2.2f
            c.drawLine(5.5f, 5.5f, 17.5f, 17.5f, ink)
            path.reset()
            path.moveTo(9.5f, 18.5f)
            path.lineTo(18.5f, 18.5f)
            path.lineTo(18.5f, 9.5f)
            c.drawPath(path, ink)
            c.restore()
        }

        /** Four little squares: the tile's options. */
        private fun drawOptions(c: Canvas) {
            ink.style = Paint.Style.FILL
            c.drawRect(5f, 5f, 11f, 11f, ink)
            c.drawRect(13f, 5f, 19f, 11f, ink)
            c.drawRect(5f, 13f, 11f, 19f, ink)
            c.drawRect(13f, 13f, 19f, 19f, ink)
        }
    }
}
