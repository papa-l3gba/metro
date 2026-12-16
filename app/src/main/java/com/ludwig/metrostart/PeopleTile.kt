package com.ludwig.metrostart

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * The Windows Phone People hub tile: a mini grid of round contact photos where one photo at a
 * time flips over to show someone else. Needs contacts access; without it the tile shows a
 * person glyph and asks when tapped.
 */
object PeopleTile {

    const val KEY = "people"

    /** Only animates while Start is on screen. */
    @JvmStatic
    var active = false

    private val loader = Executors.newSingleThreadExecutor()
    private var photos: List<Bitmap> = emptyList()
    private var loadedAt = 0L

    fun allowed(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Rows of photos for each tile size; columns follow the tile's shape. */
    fun rowsFor(size: Char): Int = when (size) {
        's' -> 2
        'l' -> 5
        else -> 3
    }

    /** Loads (or reuses) round contact photos, favourites and most contacted first. */
    fun load(ctx: Context, done: (List<Bitmap>) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (photos.isNotEmpty() && SystemClock.uptimeMillis() - loadedAt < 10 * 60_000L) {
            done(photos)
            return
        }
        if (!allowed(ctx)) {
            done(emptyList())
            return
        }
        val app = ctx.applicationContext
        loader.execute {
            val out = ArrayList<Bitmap>()
            try {
                app.contentResolver.query(
                    ContactsContract.Contacts.CONTENT_URI,
                    arrayOf(ContactsContract.Contacts.PHOTO_THUMBNAIL_URI),
                    ContactsContract.Contacts.PHOTO_THUMBNAIL_URI + " IS NOT NULL",
                    null,
                    ContactsContract.Contacts.STARRED + " DESC, " + ContactsContract.Contacts.LAST_TIME_CONTACTED + " DESC"
                )?.use { c ->
                    while (c.moveToNext() && out.size < 48) {
                        val uri = c.getString(0) ?: continue
                        val b = try {
                            app.contentResolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it) }
                        } catch (e: Exception) {
                            null
                        }
                        if (b != null) out.add(round(b))
                    }
                }
            } catch (e: Exception) {
                // no contacts provider or no access: the tile shows its glyph
            }
            main.post {
                photos = out
                loadedAt = SystemClock.uptimeMillis()
                done(out)
            }
        }
    }

    private fun round(src: Bitmap): Bitmap {
        val s = min(src.width, src.height).coerceAtLeast(1)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val sh = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val m = Matrix()
        m.setTranslate(-(src.width - s) / 2f, -(src.height - s) / 2f)
        sh.setLocalMatrix(m)
        p.shader = sh
        Canvas(out).drawCircle(s / 2f, s / 2f, s / 2f, p)
        if (src != out) src.recycle()
        return out
    }

    /** The grid itself. Photos flip one at a time, each on its own random timing. */
    class GridView(ctx: Context, private val rows: Int, private val density: Float) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val glyph = Paint(Paint.ANTI_ALIAS_FLAG)
        private var pool: List<Bitmap> = emptyList()
        private var cells = IntArray(0)
        private var flipping = -1
        private var flipTo = -1
        private var flipStart = 0L
        private val rf = RectF()
        private val rnd = Random(SystemClock.uptimeMillis())
        private var running = false

        private val tick = object : Runnable {
            override fun run() {
                if (!running) return
                if (Wake.sleeping()) {
                    // Start hidden or screen off: the faces wait (battery)
                    val hd = handler
                    if (hd != null) Wake.park(hd, this, 1200L)
                    return
                }
                if (active && isShown && pool.size > cells.size && flipping < 0) startFlip()
                postDelayed(this, 1800L + rnd.nextLong(2400L))
            }
        }

        private val frame = object : Runnable {
            override fun run() {
                if (flipping < 0) return
                invalidate()
                if (SystemClock.uptimeMillis() - flipStart >= FLIP_MS) {
                    cells[flipping] = flipTo
                    flipping = -1
                    invalidate()
                } else {
                    postOnAnimation(this)
                }
            }
        }

        fun setPhotos(list: List<Bitmap>) {
            pool = list
            layoutCells()
            invalidate()
        }

        private fun cols(): Int = max(1, Math.round(rows * width / max(1f, height.toFloat() - labelSpace())))

        private fun labelSpace(): Float = 24f * density

        private fun layoutCells() {
            if (width == 0 || pool.isEmpty()) {
                cells = IntArray(0)
                return
            }
            val n = min(rows * cols(), pool.size)
            val order = pool.indices.shuffled(rnd)
            cells = IntArray(n) { order[it] }
        }

        private fun startFlip() {
            if (cells.isEmpty()) return
            val i = rnd.nextInt(cells.size)
            val shown = cells.toSet()
            val free = pool.indices.filter { it !in shown }
            if (free.isEmpty()) return
            flipping = i
            flipTo = free[rnd.nextInt(free.size)]
            flipStart = SystemClock.uptimeMillis()
            postOnAnimation(frame)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            layoutCells()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            running = true
            postDelayed(tick, 1200L + rnd.nextLong(2000L))
        }

        override fun onDetachedFromWindow() {
            running = false
            removeCallbacks(tick)
            Wake.cancel(tick)
            removeCallbacks(frame)
            super.onDetachedFromWindow()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height - labelSpace()
            if (cells.isEmpty()) {
                drawPerson(c, w / 2f, h / 2f + 4f * density, min(w, h) * 0.32f)
                return
            }
            val cols = cols()
            val pad = 6f * density
            val cell = min((w - 2 * pad) / cols, (h - pad) / rows)
            val gx = (w - cell * cols) / 2f
            val gy = pad
            for (i in cells.indices) {
                val r = i / cols
                val col = i % cols
                if (r >= rows) break
                val inset = cell * 0.06f
                var left = gx + col * cell + inset
                var right = gx + (col + 1) * cell - inset
                val top = gy + r * cell + inset
                val bottom = gy + (r + 1) * cell - inset
                var bmp = pool.getOrNull(cells[i]) ?: continue
                if (i == flipping) {
                    // flips around its vertical axis: shrinks to a line, then opens on the new face
                    val f = ((SystemClock.uptimeMillis() - flipStart) / FLIP_MS.toFloat()).coerceIn(0f, 1f)
                    val k = if (f < 0.5f) 1f - f * 2f else (f - 0.5f) * 2f
                    if (f >= 0.5f) bmp = pool.getOrNull(flipTo) ?: bmp
                    val cx = (left + right) / 2f
                    val half = (right - left) / 2f * k
                    left = cx - half
                    right = cx + half
                }
                rf.set(left, top, right, bottom)
                c.drawBitmap(bmp, null, rf, paint)
            }
        }

        private fun drawPerson(c: Canvas, cx: Float, cy: Float, r: Float) {
            glyph.color = Color.WHITE
            glyph.style = Paint.Style.FILL
            c.drawCircle(cx, cy - r * 0.45f, r * 0.42f, glyph)
            rf.set(cx - r * 0.85f, cy + r * 0.1f, cx + r * 0.85f, cy + r * 1.6f)
            c.drawArc(rf, 180f, 180f, true, glyph)
        }

        companion object {
            const val FLIP_MS = 520L
        }
    }
}
