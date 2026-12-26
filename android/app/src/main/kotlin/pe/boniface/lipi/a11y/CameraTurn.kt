package pe.boniface.lipi.a11y

import kotlin.math.abs
import kotlin.math.hypot

/**
 * How a camera's picture shifted and rolled between frames, as a gyroscope would say it. The frame is matched against
 * a key frame a few frames old: first whole and coarse, then in tiles, whose steps must agree on one shift and roll,
 * so that something moving in the picture is outvoted. Frames are [WIDTH] x [HEIGHT] brightness values. Plain Kotlin,
 * for host tests. One thread only.
 */
class CameraTurn {
    /** What the picture did since the last frame: [x] right and [y] down in pixels, [roll] clockwise in radians. */
    data class Step(val x: Float, val y: Float, val roll: Float)

    private var key = IntArray(WIDTH * HEIGHT)
    private var keySmall = IntArray(SMALL_W * SMALL_H)
    private var small = IntArray(SMALL_W * SMALL_H)
    private var hasKey = false
    private var last = NONE // since the key frame

    // The key frame's tiles with enough in them to follow: their corners.
    private val tiles = IntArray(COLUMNS * ROWS)
    private var tileCount = 0

    // Each tile's step, from the key frame to this one, and where its middle is from the picture's.
    private val stepX = FloatArray(COLUMNS * ROWS)
    private val stepY = FloatArray(COLUMNS * ROWS)
    private val atX = FloatArray(COLUMNS * ROWS)
    private val atY = FloatArray(COLUMNS * ROWS)
    private val cost = FloatArray(SPAN * SPAN)

    fun reset() {
        hasKey = false
    }

    /** The next frame; it is kept, so the caller hands over [frame]. Null when it can't be told: the first, too dark, too plain. */
    fun next(frame: IntArray): Step? {
        shrink(frame, small)
        val now = if (hasKey) match(frame) else null
        if (now == null) {
            keep(frame)
            return null
        }
        val step = Step(now.x - last.x, now.y - last.y, now.roll - last.roll)
        last = now
        if (hypot(now.x, now.y) > KEY_SHIFT || abs(now.roll) > KEY_ROLL) keep(frame)
        return step
    }

    private fun keep(frame: IntArray) {
        key = frame
        val old = keySmall
        keySmall = small
        small = old
        last = NONE
        tileCount = 0
        for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
            val corner = (MARGIN + row * TILE) * WIDTH + MARGIN + column * TILE
            if (telling(corner)) tiles[tileCount++] = corner
        }
        hasKey = tileCount >= FEWEST
    }

    /** Whether the key frame's tile at [corner] has edges both ways: a plain one, or one with only stripes, can't say where it went. */
    private fun telling(corner: Int): Boolean {
        var xx = 0L
        var yy = 0L
        var xy = 0L
        for (y in 0 until TILE) for (x in 0 until TILE) {
            val i = corner + y * WIDTH + x
            val gx = key[i + 1] - key[i - 1]
            val gy = key[i + WIDTH] - key[i - WIDTH]
            xx += gx * gx
            yy += gy * gy
            xy += gx * gy
        }
        val half = (xx + yy) / 2.0
        val weakest = half - hypot((xx - yy) / 2.0, xy.toDouble())
        return weakest > EDGES * TILE * TILE
    }

    private fun shrink(from: IntArray, to: IntArray) {
        for (y in 0 until SMALL_H) for (x in 0 until SMALL_W) {
            var sum = 0
            for (dy in 0 until SHRINK) {
                val i = (y * SHRINK + dy) * WIDTH + x * SHRINK
                for (dx in 0 until SHRINK) sum += from[i + dx]
            }
            to[y * SMALL_W + x] = sum // kept as a sum: finer than a mean
        }
    }

    /** Where the whole picture went since the key frame, in small pixels. */
    private fun coarse(): Pair<Int, Int> {
        var best = Float.MAX_VALUE
        var bestX = 0
        var bestY = 0
        for (sy in -REACH_Y..REACH_Y) for (sx in -REACH_X..REACH_X) {
            var sum = 0L
            var squares = 0L
            val x0 = maxOf(0, -sx)
            val x1 = minOf(SMALL_W, SMALL_W - sx)
            val y0 = maxOf(0, -sy)
            val y1 = minOf(SMALL_H, SMALL_H - sy)
            for (y in y0 until y1) {
                val a = y * SMALL_W
                val b = (y + sy) * SMALL_W + sx
                for (x in x0 until x1) {
                    val d = small[b + x] - keySmall[a + x]
                    sum += d
                    squares += d.toLong() * d
                }
            }
            val n = (x1 - x0) * (y1 - y0)
            // Without the mean: the camera's exposure changes by itself. A hair more for a far one, for a picture that repeats.
            val off = (squares - sum.toDouble() * sum / n).toFloat() / n * (1 + 0.002f * (sx * sx + sy * sy))
            if (off < best) {
                best = off
                bestX = sx
                bestY = sy
            }
        }
        return bestX to bestY
    }

    private fun match(frame: IntArray): Step? {
        val (cx, cy) = coarse()
        var found = 0
        for (t in 0 until tileCount) if (follow(frame, tiles[t], cx * SHRINK, cy * SHRINK, found)) found++
        if (found < FEWEST) return null
        return agree(found)
    }

    /** Looks for the key frame's tile at [corner] in [frame] around the guess; its step goes into slot [into]. */
    private fun follow(frame: IntArray, corner: Int, guessX: Int, guessY: Int, into: Int): Boolean {
        val left = corner % WIDTH
        val top = corner / WIDTH
        if (left + guessX - NEAR < 0 || left + guessX + NEAR + TILE > WIDTH) return false
        if (top + guessY - NEAR < 0 || top + guessY + NEAR + TILE > HEIGHT) return false
        var best = 0
        for (j in 0 until SPAN) for (i in 0 until SPAN) {
            val shift = (guessY + j - NEAR) * WIDTH + guessX + i - NEAR
            var sum = 0
            var squares = 0
            for (y in 0 until TILE) {
                val a = corner + y * WIDTH
                for (x in a until a + TILE) {
                    val d = frame[x + shift] - key[x]
                    sum += d
                    squares += d * d
                }
            }
            val at = j * SPAN + i
            cost[at] = squares - sum.toFloat() * sum / (TILE * TILE)
            if (cost[at] < cost[best]) best = at
        }
        val i = best % SPAN
        val j = best / SPAN
        if (i == 0 || j == 0 || i == SPAN - 1 || j == SPAN - 1) return false // it went further than looked
        stepX[into] = guessX + i - NEAR + between(cost[best - 1], cost[best], cost[best + 1])
        stepY[into] = guessY + j - NEAR + between(cost[best - SPAN], cost[best], cost[best + SPAN])
        atX[into] = left + (TILE - WIDTH) / 2f
        atY[into] = top + (TILE - HEIGHT) / 2f
        return true
    }

    /** The lowest point of the curve through three costs, from the middle one. */
    private fun between(before: Float, at: Float, after: Float): Float {
        val bend = before - 2 * at + after
        return if (bend <= 0f) 0f else ((before - after) / (2 * bend)).coerceIn(-0.5f, 0.5f)
    }

    /** The one shift and roll most of the first [n] tiles agree on; null when they don't. */
    private fun agree(n: Int): Step? {
        var x = stepX.copyOf(n).apply { sort() }[n / 2]
        var y = stepY.copyOf(n).apply { sort() }[n / 2]
        var roll = 0f
        var agreeing = 0
        for (within in WITHIN) {
            var count = 0
            var px = 0f; var py = 0f; var sx = 0f; var sy = 0f
            for (i in 0 until n) if (off(i, x, y, roll) < within) {
                count++
                px += atX[i]; py += atY[i]; sx += stepX[i]; sy += stepY[i]
            }
            if (count < FEWEST) return null
            px /= count; py /= count; sx /= count; sy /= count
            var turn = 0f
            var arm = 0f
            for (i in 0 until n) if (off(i, x, y, roll) < within) {
                val ax = atX[i] - px
                val ay = atY[i] - py
                turn += ax * (stepY[i] - sy) - ay * (stepX[i] - sx)
                arm += ax * ax + ay * ay
            }
            val rolled = if (arm > 0f) turn / arm else 0f
            x = sx + rolled * py
            y = sy - rolled * px
            roll = rolled
            agreeing = count
        }
        return if (agreeing * 5 < n * 2) null else Step(x, y, roll)
    }

    private fun off(i: Int, x: Float, y: Float, roll: Float) =
        hypot(stepX[i] - x + roll * atY[i], stepY[i] - y - roll * atX[i])

    companion object {
        const val WIDTH = 160
        const val HEIGHT = 120
        private const val SHRINK = 4
        private const val SMALL_W = WIDTH / SHRINK
        private const val SMALL_H = HEIGHT / SHRINK
        private const val REACH_X = 12 // small pixels: 48 of the frame's, a fast flick
        private const val REACH_Y = 10
        private const val TILE = 16
        private const val MARGIN = 4
        private const val COLUMNS = (WIDTH - 2 * MARGIN) / TILE
        private const val ROWS = (HEIGHT - 2 * MARGIN) / TILE
        private const val NEAR = 5 // how far round the coarse guess a tile is looked for
        private const val SPAN = 2 * NEAR + 1
        private const val FEWEST = 6 // tiles
        private const val EDGES = 40.0 // a tile's least edges, squared, a pixel
        private const val KEY_SHIFT = 10f // pixels; then this frame is the next key
        private const val KEY_ROLL = 0.04f
        private val WITHIN = floatArrayOf(4f, 1.5f, 0.8f)
        private val NONE = Step(0f, 0f, 0f)
    }
}
