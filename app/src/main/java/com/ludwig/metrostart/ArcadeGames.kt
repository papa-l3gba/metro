package com.ludwig.metrostart

import android.content.SharedPreferences
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.random.Random

/**
 * The mini games of the arcade tile. Every game draws on a [DotScreen] and only needs the
 * three kinds of touch the arcade page gives it: a tap, a swipe and a finger dragging sideways.
 * Nothing here touches the layout or the settings except the saved high scores and the egg's
 * tap count, both read with fallbacks.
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

    /** Names in menu order; the egg is first because it is the tile's face. */
    val NAMES = listOf("egg", "snake", "breakout", "pong", "tetris", "flappy", "dodge", "whack")

    fun create(name: String): Game? = when (name) {
        "egg" -> EggGame()
        "snake" -> SnakeGame()
        "breakout" -> BreakoutGame()
        "pong" -> PongGame()
        "tetris" -> TetrisGame()
        "flappy" -> FlappyGame()
        "dodge" -> DodgeGame()
        "whack" -> WhackGame()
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

    /** The egg, or the chick it hatches into after enough taps. [wob] shifts it sideways. */
    fun drawEgg(s: DotScreen, cx: Int, cy: Int, rx: Float, ry: Float, taps: Int, wob: Int) {
        val x0 = cx + wob
        if (taps >= HATCH) {
            // the chick: a round body, two eyes, a beak
            val r = rx
            for (y in 0 until s.rows) for (x in 0 until s.cols) {
                val dx = (x - x0) / r
                val dy = (y - cy) / r
                if (dx * dx + dy * dy <= 1f) s.set(x, y)
            }
            s.set(x0 - 2, cy - 1, 0)
            s.set(x0 + 2, cy - 1, 0)
            s.set(x0 - 1, cy + 1, DotScreen.RED)
            s.set(x0, cy + 1, DotScreen.RED)
            s.set(x0 + 1, cy + 1, DotScreen.RED)
            return
        }
        for (y in 0 until s.rows) for (x in 0 until s.cols) {
            val dx = (x - x0) / rx
            val dy = (y - cy) / ry
            val d = dx * dx + dy * dy
            if (d <= 1.15f && d >= 0.62f) s.set(x, y)
        }
        // a sleepy face, then cracks as it gets tapped
        s.set(x0 - 2, cy - 1)
        s.set(x0 - 3, cy - 1)
        s.set(x0 + 2, cy - 1)
        s.set(x0 + 3, cy - 1)
        s.set(x0 - 1, cy + 2)
        s.set(x0, cy + 3)
        s.set(x0 + 1, cy + 2)
        if (taps >= 15) {
            var x = x0 - 1
            var y = (cy - ry).toInt() + 1
            for (i in 0 until 4) {
                s.set(x, y, 0)
                x += if (i % 2 == 0) 1 else -1
                y += 1
            }
        }
        if (taps >= 35) {
            var x = x0 + 2
            var y = cy + 3
            for (i in 0 until 4) {
                s.set(x, y, 0)
                x += if (i % 2 == 0) 1 else -1
                y += 1
            }
        }
    }

    const val HATCH = 50
}

// ------------------------------------------------------------------------------------ egg

/** Tap the egg: it wobbles, cracks and after 50 taps hatches. The count is kept. */
class EggGame : Game(20, 26) {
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
        s.textCentered(if (score >= Arcade.HATCH) "HELLO!" else "TAP ME!", 2)
        Arcade.drawEgg(s, 10, 14, 6.5f, 8f, score, wob)
    }

    override fun status() = if (score >= Arcade.HATCH) "hatched" else "$score / ${Arcade.HATCH}"

    private val sp: SharedPreferences? get() = ArcadePage.prefs
}

// ---------------------------------------------------------------------------------- snake

class SnakeGame : Game(18, 26) {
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
        for (i in 0 until 3) body.addFirst(y * cols + 5 + i)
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

class BreakoutGame : Game(20, 28) {
    override val name = "breakout"
    override val hint = "drag to move the bat"
    override val tickMs = 45L

    /** Ball pace: gentle at first, faster with every brick. */
    private fun spd() = (0.6f + score * 0.02f).coerceAtMost(1.4f)
    private val pw = 5
    private var paddle = 7.5f
    private var bx = 10f
    private var by = 22f
    private var vx = 0.45f
    private var vy = -0.55f
    private val bricks = BooleanArray(20 * 5)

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
        bx += vx * spd()
        by += vy * spd()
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
        if (vy > 0f && by >= rows - 3f && by <= rows - 1.6f && bx >= paddle - 0.6f && bx <= paddle + pw + 0.6f) {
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
        if (cy in 2..6 && cx in 0 until cols) {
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
class PongGame : Game(18, 28) {
    override val name = "pong"
    override val hint = "drag to move your bat"
    override val tickMs = 45L

    /** Ball pace: gentle at first, faster with every point. */
    private fun spd() = (0.6f + score * 0.03f).coerceAtMost(1.5f)
    private val pw = 5
    private var me = 6.5f
    private var cpu = 6.5f
    private var bx = 9f
    private var by = 14f
    private var vx = 0.4f
    private var vy = 0.5f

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
        bx += vx * spd()
        by += vy * spd()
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
        val step = 0.28f * spd()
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
        if (vy > 0f && by >= rows - 3f && by <= rows - 1.6f && bx >= me - 0.6f && bx <= me + pw + 0.6f) {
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

class TetrisGame : Game(12, 24) {
    override val name = "tetris"
    override val hint = "tap turns, swipe moves, swipe down drops"
    override val tickMs = 80L
    private val board = IntArray(12 * 24)
    private var cells: List<Pair<Int, Int>> = emptyList()
    private var px = 4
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
        spawn()
    }

    private fun spawn() {
        cells = shapes[rnd.nextInt(shapes.size)]
        px = 4
        py = 0
        if (!fits(cells, px, py)) over = true
    }

    private fun fits(c: List<Pair<Int, Int>>, x: Int, y: Int): Boolean {
        for ((cx, cy) in c) {
            val xx = x + cx
            val yy = y + cy
            if (xx < 0 || xx >= cols || yy >= rows) return false
            if (yy >= 0 && board[yy * cols + xx] != 0) return false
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
            if (yy in 0 until rows && xx in 0 until cols) board[yy * cols + xx] = 1
        }
        var y = rows - 1
        var cleared = 0
        while (y >= 0) {
            var full = true
            for (x in 0 until cols) if (board[y * cols + x] == 0) full = false
            if (full) {
                cleared++
                for (yy in y downTo 1) for (x in 0 until cols) board[yy * cols + x] = board[(yy - 1) * cols + x]
                for (x in 0 until cols) board[x] = 0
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
        // falls every few ticks, faster the more lines are cleared
        wait++
        // like the real one: slow to start, quicker with every few lines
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
        for (i in board.indices) if (board[i] != 0) s.set(i % cols, i / cols)
        if (!over) for ((cx, cy) in cells) s.set(px + cx, py + cy, DotScreen.RED)
    }
}

// --------------------------------------------------------------------------------- flappy

class FlappyGame : Game(18, 26) {
    override val name = "flappy"
    override val hint = "tap to flap"
    override val tickMs = 55L
    override val instantTap = true
    private fun scroll() = (0.28f + score * 0.01f).coerceAtMost(0.5f)
    private var y = 12f
    private var vy = 0f
    private val pipeX = ArrayList<Float>()
    private val pipeGap = ArrayList<Int>()
    private val passed = ArrayList<Boolean>()
    private var started = false
    private val birdX = 4
    private val gap = 8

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
        addPipe(cols + 15f)
    }

    private fun addPipe(x: Float) {
        pipeX.add(x)
        pipeGap.add(3 + rnd.nextInt(rows - gap - 6))
        passed.add(false)
    }

    override fun tick() {
        if (over || !started) return
        vy += 0.07f
        y += vy
        if (y < 0f || y >= rows) {
            over = true
            return
        }
        for (i in pipeX.indices) {
            pipeX[i] = pipeX[i] - scroll()
            val x = pipeX[i]
            val inX = birdX >= x.toInt() && birdX < x.toInt() + 2
            if (inX && (y.toInt() < pipeGap[i] || y.toInt() >= pipeGap[i] + gap)) over = true
            if (!passed[i] && x + 2 < birdX) {
                passed[i] = true
                score++
            }
        }
        if (pipeX.isNotEmpty() && pipeX[0] < -3f) {
            pipeX.removeAt(0)
            pipeGap.removeAt(0)
            passed.removeAt(0)
        }
        if (pipeX.isEmpty() || pipeX.last() < cols - 11f) addPipe(cols + 1f)
    }

    override fun tap(x: Float, y: Float) {
        if (over) return
        started = true
        vy = -0.68f
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (i in pipeX.indices) {
            val x = pipeX[i].toInt()
            for (yy in 0 until rows) if (yy < pipeGap[i] || yy >= pipeGap[i] + gap) {
                s.set(x, yy)
                s.set(x + 1, yy)
            }
        }
        s.set(birdX, y.toInt(), DotScreen.RED)
        s.set(birdX + 1, y.toInt(), DotScreen.RED)
        if (!started) s.textCentered("TAP", 4)
    }
}

// ----------------------------------------------------------------------------------- dodge

class DodgeGame : Game(16, 26) {
    override val name = "dodge"
    override val hint = "drag to dodge the blocks"
    override val tickMs = 70L
    private class Block(var x: Int, var y: Int, val w: Int)
    private val blocks = ArrayList<Block>()
    private var me = 6.5f
    private var spawnIn = 0
    private var t = 0

    override fun reset() {
        blocks.clear()
        score = 0
        over = false
        me = (cols - 3) / 2f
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
            val w = 2 + rnd.nextInt(4)
            blocks.add(Block(rnd.nextInt(cols - w + 1), -1, w))
            spawnIn = (12 - score / 6).coerceAtLeast(4) + rnd.nextInt(3)
        }
        val mx = me.toInt()
        for (b in blocks) {
            if (b.y >= rows - 2 && b.y <= rows - 1 && b.x < mx + 3 && b.x + b.w > mx) over = true
        }
    }

    override fun drag(x: Float) {
        me = (x - 1.5f).coerceIn(0f, (cols - 3).toFloat())
    }

    override fun draw(s: DotScreen) {
        s.clear()
        for (b in blocks) for (i in 0 until b.w) s.set(b.x + i, b.y)
        for (i in 0 until 3) s.set(me.toInt() + i, rows - 1, DotScreen.RED)
        s.set(me.toInt() + 1, rows - 2, DotScreen.RED)
    }
}

// ------------------------------------------------------------------------------------ whack

/** Tap the lit square before it goes out. Three misses and it is over. */
class WhackGame : Game(17, 23) {
    override val name = "whack"
    override val hint = "tap the lit square"
    override val tickMs = 100L
    override val instantTap = true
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
                active = rnd.nextInt(12)
                left = life()
            }
        }
    }

    override fun tap(x: Float, y: Float) {
        if (over || active < 0) return
        val hx = (x / 6f).toInt()
        val hy = (y / 6f).toInt()
        val inX = x - hx * 6f < 5f
        val inY = y - hy * 6f < 5f
        if (inX && inY && hy * 3 + hx == active) {
            score++
            active = -1
            rest = 2 + rnd.nextInt(4)
        } else if (inX && inY) {
            // a wrong square costs nothing, the timer keeps running
        }
    }

    override fun status() = "$score  ·  $lives lives"

    override fun draw(s: DotScreen) {
        s.clear()
        for (i in 0 until 12) {
            val hx = (i % 3) * 6
            val hy = (i / 3) * 6
            if (i == active) {
                s.rect(hx, hy, 5, 5, DotScreen.RED)
            } else {
                // a faint frame so the twelve holes can be seen
                for (k in 0 until 5) {
                    s.set(hx + k, hy)
                    s.set(hx + k, hy + 4)
                    s.set(hx, hy + k)
                    s.set(hx + 4, hy + k)
                }
            }
        }
    }
}
