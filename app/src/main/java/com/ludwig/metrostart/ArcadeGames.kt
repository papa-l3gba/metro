package com.ludwig.metrostart

import android.content.SharedPreferences
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The mini games of the arcade tile. Every game draws on a [DotScreen] and only needs the
 * three kinds of touch the arcade page gives it: a tap, a swipe and a finger dragging sideways.
 * Every game fits any playfield: [Arcade.build] picks the dot grid from the real size of the
 * tile (or page) so the game fills it, and each game scales its own pieces and speeds to that
 * grid. Nothing here touches the layout or the settings except the saved high scores and the
 * egg's tap count, both read with fallbacks.
 */
abstract class Game(val cols: Int, val rows: Int) {
    var score = 0
    var over = false
    abstract val name: String
    abstract val hint: String
    open val tickMs: Long = 100L

    /** True: a tap counts the moment the finger lands (flappy, whack), not when it lifts. */
    open val instantTap: Boolean = false
    abstract fun reset()
    abstract fun tick()
    abstract fun draw(s: DotScreen)
    open fun tap(x: Float, y: Float) {}

    /** A swipe of [dx], [dy] dots. */
    open fun swipe(dx: Int, dy: Int) {}

    /** A finger on dot column [x] (fractions). */
    open fun drag(x: Float) {}
    open fun status(): String = score.toString()

    protected val rnd = Random(System.nanoTime())
}

object Arcade {
    const val EGG_KEY = "eggTaps"
    const val HATCH = 50

    /** Names in menu order; the egg is first because it is the tile's face. */
    val NAMES = listOf("egg", "snake", "breakout", "pong", "tetris", "flappy", "dodge", "whack")

    /** The smallest grid each game is designed for (columns, rows). */
    private val MINIMUM = mapOf(
        "egg" to (14 to 18),
        "snake" to (14 to 14),
        "breakout" to (16 to 16),
        "pong" to (14 to 16),
        "tetris" to (10 to 20),
        "flappy" to (18 to 12),
        "dodge" to (14 to 14),
        "whack" to (17 to 17),
    )

    /**
     * A game sized to a playfield of [w] x [h] pixels: the biggest dots that still give the game
     * its minimum grid, and as many of them as fit, so the game fills the area (wide tile: a wide
     * grid; square tile: a square one).
     */
    @JvmStatic
    fun build(name: String, w: Float, h: Float): Game? {
        val m = MINIMUM[name] ?: return null
        val pitch = min(w / m.first, h / m.second).coerceAtLeast(1f)
        val cols = (w / pitch).toInt().coerceIn(m.first, 80)
        val rows = (h / pitch).toInt().coerceIn(m.second, 80)
        return create(name, cols, rows)
    }

    fun create(name: String, cols: Int, rows: Int): Game? = when (name) {
        "egg" -> EggGame(cols, rows)
        "snake" -> SnakeGame(cols, rows)
        "breakout" -> BreakoutGame(cols, rows)
        "pong" -> PongGame(cols, rows)
        "tetris" -> TetrisGame(cols, rows)
        "flappy" -> FlappyGame(cols, rows)
        "dodge" -> DodgeGame(cols, rows)
        "whack" -> WhackGame(cols, rows)
        else -> null
    }

    @JvmStatic
    fun best(sp: SharedPreferences?, name: String): Int =
        runCatching { sp?.getInt("arc_$name", 0) ?: 0 }.getOrDefault(0)

    @JvmStatic
    fun saveBest(sp: SharedPreferences?, name: String, score: Int) {
        if (sp == null || score <= best(sp, name)) return
        runCatching { sp.edit().putInt("arc_$name", score).apply() }
    }

    @JvmStatic
    fun eggTaps(sp: SharedPreferences?): Int =
        runCatching { sp?.getInt(EGG_KEY, 0) ?: 0 }.getOrDefault(0)

    /**
     * The egg, or the chick it hatches into after enough taps. [wob] shifts it sideways. The face
     * and the cracks are drawn in blocks that grow with the egg, so it looks the same at any size.
     */
    fun drawEgg(s: DotScreen, cx: Int, cy: Int, rx: Float, ry: Float, taps: Int, wob: Int) {
        val k = max(1, (ry / 8f).roundToInt())
        val x0 = cx + wob * k
        fun blk(x: Int, y: Int, c: Int = DotScreen.ON) {
            for (i in 0 until k) for (j in 0 until k) s.set(x + i, y + j, c)
        }
        if (taps >= HATCH) {
            // the chick: a round body, two eyes, a beak
            for (y in 0 until s.rows) for (x in 0 until s.cols) {
                val dx = (x - x0) / rx
                val dy = (y - cy) / rx
                if (dx * dx + dy * dy <= 1f) s.set(x, y)
            }
            blk(x0 - 2 * k, cy - k, 0)
            blk(x0 + k, cy - k, 0)
            blk(x0 - k, cy + k, DotScreen.RED)
            blk(x0, cy + k, DotScreen.RED)
            return
        }
        val thick = (1.1f * k) / min(rx, ry)
        for (y in 0 until s.rows) for (x in 0 until s.cols) {
            val dx = (x - x0) / rx
            val dy = (y - cy) / ry
            val dist = sqrt(dx * dx + dy * dy)
            if (dist <= 1.08f && dist >= 1.08f - thick) s.set(x, y)
        }
        // a sleepy face, then cracks as it gets tapped
        s.rect(x0 - 4 * k, cy - k, 2 * k, k)
        s.rect(x0 + 2 * k, cy - k, 2 * k, k)
        blk(x0 - 2 * k, cy + 2 * k)
        blk(x0 - k, cy + 3 * k)
        blk(x0, cy + 3 * k)
        blk(x0 + k, cy + 2 * k)
        if (taps >= 15) {
            var x = x0 - k
            var y = (cy - ry).toInt() + k
            for (i in 0 until 4) {
                blk(x, y, 0)
                x += if (i % 2 == 0) k else -k
                y += k
            }
        }
        if (taps >= 35) {
            var x = x0 + 2 * k
            var y = cy + 3 * k
            for (i in 0 until 4) {
                blk(x, y, 0)
                x += if (i % 2 == 0) k else -k
                y += k
            }
        }
    }
}

// ------------------------------------------------------------------------------------ egg

/** Tap the egg: it wobbles, cracks and after 50 taps hatches. The count is kept. */
class EggGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "egg"
    override val hint = "tap the egg"
    override val tickMs = 90L
    private var wob = 0
    private var wobT = 0

    override fun reset() {
        over = false
        score = Arcade.eggTaps(sp)
    }

    override fun tick() {
        if (wobT > 0) {
            wobT--
            wob = if (wobT % 2 == 0) 1 else -1
            if (wobT == 0) wob = 0
        }
    }

    override fun tap(x: Float, y: Float) {
        score++
        wobT = 4
        runCatching { sp?.edit()?.putInt(Arcade.EGG_KEY, score)?.apply() }
    }

    override fun draw(s: DotScreen) {
        s.clear()
        val msg = if (score >= Arcade.HATCH) "HELLO!" else "TAP ME!"
        var top = 1
        if (rows >= 20 && s.textWidth(msg) <= cols - 2) {
            s.textCentered(msg, 2)
            top = 11
        } else if (rows >= 20 && s.textWidth("TAP") <= cols - 2) {
            s.textCentered("TAP", 2)
            top = 11
        }
        val avail = rows - top
        var rx = (avail / 2f - 1f) * 0.8f
        rx = min(rx, cols / 2f - 2f).coerceAtLeast(3f)
        val ry = rx / 0.8f
        Arcade.drawEgg(s, cols / 2, top + avail / 2, rx, ry, score, wob)
    }

    override fun status() = if (score >= Arcade.HATCH) "hatched" else "$score / ${Arcade.HATCH}"

    private val sp: SharedPreferences? get() = ArcadePage.prefs
}

// ---------------------------------------------------------------------------------- snake

class SnakeGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "snake"
    override val hint = "swipe to steer"

    /** Slow to start, quicker with every apple (like the real one). */
    override val tickMs: Long get() = (230L - score * 6L).coerceAtLeast(90L)
    private val body = ArrayDeque<Int>()
    private var dir = 1
    private var next = 1
    private var food = 0

    override fun reset() {
        body.clear()
        score = 0
        over = false
        dir = 1
        next = 1
        val y = rows / 2
        for (i in 0 until 3) body.addFirst(y * cols + 3 + i)
        placeFood()
    }

    private fun placeFood() {
        for (i in 0 until 200) {
            val f = rnd.nextInt(cols * rows)
            if (!body.contains(f)) {
                food = f
                return
            }
        }
    }

    override fun tick() {
        if (over) return
        dir = next
        val head = body.peekFirst() ?: return
        var nx = head % cols
        var ny = head / cols
        when (dir) {
            0 -> ny--
            1 -> nx++
            2 -> ny++
            else -> nx--
        }
        if (nx < 0 || ny < 0 || nx >= cols || ny >= rows) {
            over = true
            return
        }
        val nh = ny * cols + nx
        if (body.contains(nh)) {
            over = true
            return
        }
        body.addFirst(nh)
        if (nh == food) {
            score++
            placeFood()
        } else {
            body.removeLast()
        }
    }

    override fun swipe(dx: Int, dy: Int) {
        if (abs(dx) > abs(dy)) {
            if (dx > 0 && dir != 3) next = 1 else if (dx < 0 && dir != 1) next = 3
        } else {
            if (dy > 0 && dir != 0) next = 2 else if (dy < 0 && dir != 2) next = 0
        }
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (c in body) s.set(c % cols, c / cols)
        s.set(food % cols, food / cols, DotScreen.RED)
    }
}

// ------------------------------------------------------------------------------- breakout

class BreakoutGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "breakout"
    override val hint = "drag to move the bat"
    override val tickMs = 45L
    private val pw = (cols / 4).coerceIn(4, 9)
    private val brickRows = (rows / 4).coerceIn(3, 6)
    private val bricks = BooleanArray(cols * brickRows)

    // speeds are in cells per tick for a 20 x 28 field; the field's own size scales them
    private val sx = cols / 20f
    private val sy = rows / 28f
    private var paddle = 0f
    private var bx = 0f
    private var by = 0f
    private var vx = 0.45f
    private var vy = -0.55f

    /** Ball pace: gentle at first, faster with every brick. */
    private fun spd() = (0.6f + score * 0.02f).coerceAtMost(1.4f)

    override fun reset() {
        score = 0
        over = false
        paddle = (cols - pw) / 2f
        bx = cols / 2f
        by = rows - 6f
        vx = if (rnd.nextBoolean()) 0.45f else -0.45f
        vy = -0.55f
        bricks.fill(true)
    }

    override fun tick() {
        if (over) return
        bx += vx * spd() * sx
        by += vy * spd() * sy
        if (bx < 0f) {
            bx = 0f
            vx = abs(vx)
        }
        if (bx > cols - 1f) {
            bx = cols - 1f
            vx = -abs(vx)
        }
        if (by < 0f) {
            by = 0f
            vy = abs(vy)
        }
        if (vy > 0f && by >= rows - 3f && by <= rows - 1.4f && bx >= paddle - 0.6f && bx <= paddle + pw + 0.6f) {
            vy = -abs(vy)
            vx = (((bx - (paddle + pw / 2f)) / (pw / 2f)) * 0.7f).coerceIn(-0.7f, 0.7f)
            by = rows - 3.1f
        }
        if (by > rows) {
            over = true
            return
        }
        val cx = bx.toInt()
        val cy = by.toInt()
        if (cy in 2 until 2 + brickRows && cx in 0 until cols) {
            val i = (cy - 2) * cols + cx
            if (bricks[i]) {
                bricks[i] = false
                vy = -vy
                score++
                if (bricks.none { it }) bricks.fill(true)
            }
        }
    }

    override fun drag(x: Float) {
        paddle = (x - pw / 2f).coerceIn(0f, (cols - pw).toFloat())
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (i in bricks.indices) if (bricks[i]) s.set(i % cols, 2 + i / cols, if (i / cols == 0) DotScreen.RED else DotScreen.ON)
        for (i in 0 until pw) s.set(paddle.toInt() + i, rows - 2)
        s.set(bx.toInt(), by.toInt(), DotScreen.RED)
    }
}

// ------------------------------------------------------------------------------------ pong

/** Solo pong against a slightly slow computer bat at the top. */
class PongGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "pong"
    override val hint = "drag to move your bat"
    override val tickMs = 45L
    private val pw = (cols / 4).coerceIn(4, 9)
    private val sx = cols / 18f
    private val sy = rows / 28f
    private var me = 0f
    private var cpu = 0f
    private var bx = 9f
    private var by = 14f
    private var vx = 0.4f
    private var vy = 0.5f

    /** Ball pace: gentle at first, faster with every point. */
    private fun spd() = (0.6f + score * 0.03f).coerceAtMost(1.5f)

    override fun reset() {
        score = 0
        over = false
        me = (cols - pw) / 2f
        cpu = me
        bx = cols / 2f
        by = rows / 2f
        vx = if (rnd.nextBoolean()) 0.4f else -0.4f
        vy = 0.5f
    }

    override fun tick() {
        if (over) return
        bx += vx * spd() * sx
        by += vy * spd() * sy
        if (bx < 0f) {
            bx = 0f
            vx = abs(vx)
        }
        if (bx > cols - 1f) {
            bx = cols - 1f
            vx = -abs(vx)
        }
        // the computer follows the ball, a little behind
        val target = bx - pw / 2f
        val step = 0.28f * spd() * sx
        cpu += (target - cpu).coerceIn(-step, step)
        cpu = cpu.coerceIn(0f, (cols - pw).toFloat())
        if (vy < 0f && by <= 2.6f) {
            if (bx >= cpu - 0.6f && bx <= cpu + pw + 0.6f) {
                vy = abs(vy)
                by = 2.7f
            } else if (by < -1f) {
                score += 5 // got one past the computer
                bx = cols / 2f
                by = rows / 2f
                vy = 0.5f
            }
        }
        if (vy > 0f && by >= rows - 3f && by <= rows - 1.4f && bx >= me - 0.6f && bx <= me + pw + 0.6f) {
            vy = -abs(vy)
            vx = (((bx - (me + pw / 2f)) / (pw / 2f)) * 0.65f).coerceIn(-0.65f, 0.65f)
            by = rows - 3.1f
            score++
        }
        if (by > rows) over = true
    }

    override fun drag(x: Float) {
        me = (x - pw / 2f).coerceIn(0f, (cols - pw).toFloat())
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (i in 0 until pw) {
            s.set(cpu.toInt() + i, 1)
            s.set(me.toInt() + i, rows - 2)
        }
        s.set(bx.toInt(), by.toInt(), DotScreen.RED)
    }
}

// ---------------------------------------------------------------------------------- tetris

/**
 * Ten columns wide and as tall as the field; centred, with the next piece beside it when the
 * field is wide enough (a wide tile). The board gets the full height.
 */
class TetrisGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "tetris"
    override val hint = "tap turns, swipe moves, swipe down drops"
    override val tickMs = 80L
    private val bw = 10
    private val bh = rows
    private val ox = (cols - bw) / 2
    private val board = IntArray(bw * bh)
    private var cells: List<Pair<Int, Int>> = emptyList()
    private var upcoming = 0
    private var px = 3
    private var py = 0
    private var wait = 0
    private var lines = 0

    private val shapes: List<List<Pair<Int, Int>>> = listOf(
        listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1),
        listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1),
        listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1),
        listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1),
        listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1),
        listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1),
        listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1),
    )

    override fun reset() {
        board.fill(0)
        score = 0
        lines = 0
        over = false
        upcoming = rnd.nextInt(shapes.size)
        spawn()
    }

    private fun spawn() {
        cells = shapes[upcoming]
        upcoming = rnd.nextInt(shapes.size)
        px = 3
        py = 0
        if (!fits(cells, px, py)) over = true
    }

    private fun fits(c: List<Pair<Int, Int>>, x: Int, y: Int): Boolean {
        for ((cx, cy) in c) {
            val xx = x + cx
            val yy = y + cy
            if (xx < 0 || xx >= bw || yy >= bh) return false
            if (yy >= 0 && board[yy * bw + xx] != 0) return false
        }
        return true
    }

    private fun rotated(c: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val r = c.map { (x, y) -> -y to x }
        val mx = r.minOf { it.first }
        val my = r.minOf { it.second }
        return r.map { (x, y) -> (x - mx) to (y - my) }
    }

    private fun lock() {
        for ((cx, cy) in cells) {
            val xx = px + cx
            val yy = py + cy
            if (yy in 0 until bh && xx in 0 until bw) board[yy * bw + xx] = 1
        }
        var y = bh - 1
        var cleared = 0
        while (y >= 0) {
            var full = true
            for (x in 0 until bw) if (board[y * bw + x] == 0) full = false
            if (full) {
                cleared++
                for (yy in y downTo 1) for (x in 0 until bw) board[yy * bw + x] = board[(yy - 1) * bw + x]
                for (x in 0 until bw) board[x] = 0
            } else {
                y--
            }
        }
        if (cleared > 0) {
            lines += cleared
            score += cleared * cleared * 10
        }
        score += 1
        spawn()
    }

    override fun tick() {
        if (over) return
        // like the real one: slow to start, quicker with every few lines
        wait++
        if (wait < (11 - lines / 3).coerceAtLeast(2)) return
        wait = 0
        if (fits(cells, px, py + 1)) py++ else lock()
    }

    override fun tap(x: Float, y: Float) {
        if (over) return
        val r = rotated(cells)
        for (kick in intArrayOf(0, -1, 1, -2, 2)) {
            if (fits(r, px + kick, py)) {
                cells = r
                px += kick
                return
            }
        }
    }

    override fun swipe(dx: Int, dy: Int) {
        if (over) return
        if (abs(dx) >= abs(dy)) {
            val step = if (dx > 0) 1 else -1
            var n = abs(dx).coerceAtLeast(1)
            while (n > 0 && fits(cells, px + step, py)) {
                px += step
                n--
            }
        } else if (dy > 0) {
            while (fits(cells, px, py + 1)) py++
            lock()
        }
    }

    override fun status() = "$score  ·  $lines lines"

    override fun draw(s: DotScreen) {
        s.clear()
        val wall = 0x66FFFFFF
        for (y in 0 until rows) {
            s.set(ox - 1, y, wall)
            s.set(ox + bw, y, wall)
        }
        for (i in board.indices) if (board[i] != 0) s.set(ox + i % bw, i / bw)
        if (!over) for ((cx, cy) in cells) s.set(ox + px + cx, py + cy, DotScreen.RED)
        // the next piece beside the board when there is room (a wide tile)
        if (cols >= ox + bw + 8) {
            val nx = ox + bw + 3
            for ((cx, cy) in shapes[upcoming]) s.set(nx + cx, 3 + cy, DotScreen.RED)
        }
    }
}

// --------------------------------------------------------------------------------- flappy

class FlappyGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "flappy"
    override val hint = "tap to flap"
    override val tickMs = 55L
    override val instantTap = true

    // the field's own size scales the physics, so the bird feels the same on any tile
    private val k = rows / 26f
    private val gravity = 0.07f * k
    private val flap = -0.68f * sqrt(k)
    private val scrollBase = 0.28f * (cols / 18f)
    private val pipeW = (cols / 14).coerceIn(2, 4)
    private val gap = (rows * 0.36f).toInt().coerceAtLeast(5)
    private val spacing = (cols * 0.6f).toInt().coerceAtLeast(11)
    private val birdX = (cols / 5).coerceAtLeast(3)
    private val bs = (rows / 14).coerceIn(1, 3)
    private var y = 12f
    private var vy = 0f
    private val pipeX = ArrayList<Float>()
    private val pipeGap = ArrayList<Int>()
    private val passed = ArrayList<Boolean>()
    private var started = false

    private fun scroll() = (scrollBase + score * 0.01f).coerceAtMost(scrollBase * 1.8f)

    override fun reset() {
        y = rows / 2f
        vy = 0f
        score = 0
        over = false
        started = false
        pipeX.clear()
        pipeGap.clear()
        passed.clear()
        addPipe(cols + 4f)
        addPipe(cols + 4f + spacing)
    }

    private fun addPipe(x: Float) {
        pipeX.add(x)
        pipeGap.add(2 + rnd.nextInt((rows - gap - 3).coerceAtLeast(1)))
        passed.add(false)
    }

    override fun tick() {
        if (over || !started) return
        vy += gravity
        y += vy
        if (y < 0f || y + bs > rows) {
            over = true
            return
        }
        for (i in pipeX.indices) {
            pipeX[i] = pipeX[i] - scroll()
            val x = pipeX[i]
            val inX = birdX + bs > x.toInt() && birdX < x.toInt() + pipeW
            if (inX && (y.toInt() < pipeGap[i] || y.toInt() + bs > pipeGap[i] + gap)) over = true
            if (!passed[i] && x + pipeW < birdX) {
                passed[i] = true
                score++
            }
        }
        if (pipeX.isNotEmpty() && pipeX[0] < -pipeW - 1f) {
            pipeX.removeAt(0)
            pipeGap.removeAt(0)
            passed.removeAt(0)
        }
        if (pipeX.isEmpty() || pipeX.last() < cols - spacing.toFloat()) addPipe(cols + 1f)
    }

    override fun tap(x: Float, y: Float) {
        if (over) return
        started = true
        vy = flap
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (i in pipeX.indices) {
            val x = pipeX[i].toInt()
            for (yy in 0 until rows) if (yy < pipeGap[i] || yy >= pipeGap[i] + gap) {
                for (w in 0 until pipeW) s.set(x + w, yy)
            }
        }
        s.rect(birdX, y.toInt(), bs, bs, DotScreen.RED)
        if (!started && rows >= 14 && s.textWidth("TAP") <= cols) s.textCentered("TAP", 2)
    }
}

// ----------------------------------------------------------------------------------- dodge

class DodgeGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "dodge"
    override val hint = "drag to dodge the blocks"
    override val tickMs = 70L
    private class Block(var x: Int, var y: Int, val w: Int)
    private val blocks = ArrayList<Block>()
    private val pw = (cols / 6).coerceIn(3, 7)
    private val maxW = (cols / 4).coerceAtLeast(3)
    private var me = 0f
    private var spawnIn = 0
    private var t = 0

    override fun reset() {
        blocks.clear()
        score = 0
        over = false
        me = (cols - pw) / 2f
        spawnIn = 5
        t = 0
    }

    override fun tick() {
        if (over) return
        t++
        // the blocks fall faster as the score grows
        val every = (5 - score / 10).coerceAtLeast(1)
        if (t % every == 0) {
            val it = blocks.iterator()
            while (it.hasNext()) {
                val b = it.next()
                b.y++
                if (b.y >= rows) {
                    it.remove()
                    score++
                }
            }
        }
        spawnIn--
        if (spawnIn <= 0) {
            val w = 2 + rnd.nextInt((maxW - 1).coerceAtLeast(1))
            blocks.add(Block(rnd.nextInt((cols - w + 1).coerceAtLeast(1)), -1, w))
            spawnIn = (12 - score / 6).coerceAtLeast(4) + rnd.nextInt(3)
        }
        val mx = me.toInt()
        for (b in blocks) {
            if (b.y >= rows - 2 && b.y <= rows - 1 && b.x < mx + pw && b.x + b.w > mx) over = true
        }
    }

    override fun drag(x: Float) {
        me = (x - pw / 2f).coerceIn(0f, (cols - pw).toFloat())
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (b in blocks) for (i in 0 until b.w) s.set(b.x + i, b.y)
        for (i in 0 until pw) s.set(me.toInt() + i, rows - 1, DotScreen.RED)
        s.set(me.toInt() + pw / 2, rows - 2, DotScreen.RED)
    }
}

// ------------------------------------------------------------------------------------ whack

/**
 * Tap the lit square before it goes out. Three misses and it is over. The squares fill the
 * field: a grid of as many as fit the tile's shape.
 */
class WhackGame(cols: Int, rows: Int) : Game(cols, rows) {
    override val name = "whack"
    override val hint = "tap the lit square"
    override val tickMs = 100L
    override val instantTap = true
    private val nc = (cols / 5.5f).toInt().coerceAtLeast(2)
    private val nr = (rows / 5.5f).toInt().coerceAtLeast(2)
    private val cw = cols.toFloat() / nc
    private val ch = rows.toFloat() / nr
    private var active = -1
    private var left = 0
    private var lives = 3
    private var rest = 0

    override fun reset() {
        score = 0
        over = false
        lives = 3
        active = -1
        rest = 4
    }

    private fun life() = (22 - score / 2).coerceAtLeast(6)

    override fun tick() {
        if (over) return
        if (active >= 0) {
            left--
            if (left <= 0) {
                active = -1
                lives--
                if (lives <= 0) over = true
                rest = 3
            }
        } else {
            rest--
            if (rest <= 0) {
                active = rnd.nextInt(nc * nr)
                left = life()
            }
        }
    }

    override fun tap(x: Float, y: Float) {
        if (over || active < 0) return
        val hx = (x / cw).toInt().coerceIn(0, nc - 1)
        val hy = (y / ch).toInt().coerceIn(0, nr - 1)
        if (hy * nc + hx == active) {
            score++
            active = -1
            rest = 2 + rnd.nextInt(4)
        }
    }

    override fun status() = "$score  ·  $lives lives"

    override fun draw(s: DotScreen) {
        s.clear()
        for (i in 0 until nc * nr) {
            val x0 = ((i % nc) * cw).toInt()
            val y0 = ((i / nc) * ch).toInt()
            val x1 = (((i % nc) + 1) * cw).toInt() - 2
            val y1 = (((i / nc) + 1) * ch).toInt() - 2
            if (i == active) {
                for (y in y0..y1) for (x in x0..x1) s.set(x, y, DotScreen.RED)
            } else {
                // a faint frame so the holes can be seen
                for (x in x0..x1) {
                    s.set(x, y0)
                    s.set(x, y1)
                }
                for (y in y0..y1) {
                    s.set(x0, y)
                    s.set(x1, y)
                }
            }
        }
    }
}
