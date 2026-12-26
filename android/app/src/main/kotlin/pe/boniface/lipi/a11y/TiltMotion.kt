package pe.boniface.lipi.a11y

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The tilt mouse's arithmetic, from the accelerometer alone: the pointer rolls the way the phone is tilted, as a ball
 * on it would, faster the further it is tilted, and stops when the phone is back as it was held at the start
 * ([rest] starts anew). Plain Kotlin, for host tests.
 */
class TiltMotion {
    private val up = FloatArray(3) // in the phone's axes, smoothed
    private var known = false
    private var level: Pair<Float, Float>? = null // side and front tilt, in degrees, at which the pointer stands still
    private var restX = 0f
    private var restY = 0f

    /** The accelerometer read [x], [y], [z], [seconds] after the last time: the pixels to move, right and down. */
    fun felt(x: Float, y: Float, z: Float, seconds: Float): Pair<Int, Int> {
        val time = seconds.coerceIn(0f, LONGEST)
        val follow = if (known) 1 - exp(-time / SMOOTH) else 1f
        known = true
        up[0] += (x - up[0]) * follow
        up[1] += (y - up[1]) * follow
        up[2] += (z - up[2]) * follow
        val size = sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2])
        if (size < 1f) return 0 to 0 // falling: no telling
        val side = degrees(asin((-up[0] / size).coerceIn(-1f, 1f))) // right edge down is more
        val front = degrees(atan2(up[1], up[2])) // top edge up is more
        val (side0, front0) = level ?: (side to front).also { level = it }
        val right = side - side0
        val down = (front - front0 + 540f) % 360f - 180f
        val tilt = hypot(right, down)
        if (tilt < STILL) return 0 to 0
        val pixels = FASTEST * ((tilt - STILL) / (FULL - STILL)).coerceAtMost(1f).pow(CURVE) * time
        restX += right / tilt * pixels
        restY += down / tilt * pixels
        val out = restX.toInt() to restY.toInt()
        restX -= out.first
        restY -= out.second
        return out
    }

    /** The pointer stands still, and how the phone is held next is level. */
    fun rest() {
        level = null
        restX = 0f
        restY = 0f
    }

    private fun degrees(radians: Float) = radians * 180f / PI.toFloat()

    private companion object {
        const val STILL = 3f // degrees: a hand that only holds the phone
        const val FULL = 28f // degrees of tilt to the full speed
        const val FASTEST = 2200f // pixels a second
        const val CURVE = 1.7f
        const val SMOOTH = 0.06f // seconds
        const val LONGEST = 0.05f
    }
}
