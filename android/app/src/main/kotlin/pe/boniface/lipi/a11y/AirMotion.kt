package pe.boniface.lipi.a11y

import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * The air mouse's arithmetic: what the gyroscope, or the camera in its place, says of the phone's turning becomes steps of the computer's pointer.
 * Turning left or right, around the line that points up whichever way the phone is held, moves it sideways; tipping
 * the phone's top up or down moves it up or down. A slow turn is exact and a fast one goes further, as a finger on the
 * touchpad. A hand's tremble moves nothing. For a phone held upright, not on its side. Plain Kotlin, for host tests.
 */
class AirMotion {
    private val up = floatArrayOf(0f, 0f, 1f) // in the phone's axes; flat on a table until gravity says otherwise
    private var yaw = 0f // radians a second, smoothed; left is more
    private var pitch = 0f // top up is more
    private var restX = 0f // of a pixel, not sent yet
    private var restY = 0f

    /** Which way is up: the gravity sensor's reading, or the accelerometer's. */
    fun gravity(x: Float, y: Float, z: Float) {
        val size = sqrt(x * x + y * y + z * z)
        if (size < 1f) return // falling: no telling
        up[0] += (x / size - up[0]) * UP_FOLLOWS
        up[1] += (y / size - up[1]) * UP_FOLLOWS
        up[2] += (z / size - up[2]) * UP_FOLLOWS
    }

    /** No telling which way is up: the phone is taken as lying flat, pointed like a remote. */
    fun flat() {
        up[0] = 0f
        up[1] = 0f
        up[2] = 1f
    }

    /** The phone turned at [x], [y], [z] radians a second around its own axes for [seconds]: the pixels to move, right and down. */
    fun turned(x: Float, y: Float, z: Float, seconds: Float): Pair<Int, Int> {
        val time = seconds.coerceIn(0f, LONGEST)
        if (time == 0f) return 0 to 0
        val keep = exp(-time / SMOOTH)
        yaw = yaw * keep + (x * up[0] + y * up[1] + z * up[2]) * (1 - keep)
        pitch = pitch * keep + x * (1 - keep)
        val speed = hypot(yaw, pitch)
        if (speed < STILL) return 0 to 0
        val pixels = PIXELS * (SLOW + (speed * FASTER).coerceAtMost(FASTEST)) * time
        restX -= yaw * pixels
        restY -= pitch * pixels
        val out = restX.toInt() to restY.toInt()
        restX -= out.first
        restY -= out.second
        return out
    }

    /** The pointer is held still: what the phone did until now is forgotten. */
    fun rest() {
        yaw = 0f
        pitch = 0f
        restX = 0f
        restY = 0f
    }

    private companion object {
        const val PIXELS = 1800f // a radian, before the speed's share
        const val SLOW = 0.5f
        const val FASTER = 0.9f // a radian a second
        const val FASTEST = 1.6f
        const val STILL = 0.02f // radians a second: a hand that only holds the phone
        const val SMOOTH = 0.03f // seconds
        const val LONGEST = 0.05f // seconds between two readings; more is a gap, not a turn
        const val UP_FOLLOWS = 0.2f
    }
}
