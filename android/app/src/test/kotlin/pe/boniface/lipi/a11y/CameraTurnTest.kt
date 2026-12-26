package pe.boniface.lipi.a11y

import com.google.common.truth.Truth.assertThat
import java.util.Random
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import org.junit.Test

/** Made-up scenes, seen by a camera that moves by known steps. */
class CameraTurnTest {
    private val turn = CameraTurn()
    private val random = Random(7)
    private val size = 64
    private val scene = FloatArray(size * size) { random.nextFloat() * 200 + 20 }

    /** Soft blobs about nine pixels wide, everywhere. */
    private fun at(x: Double, y: Double): Double {
        val u = x / 9
        val v = y / 9
        val i = floor(u).toInt()
        val j = floor(v).toInt()
        fun s(a: Int, b: Int) = scene[Math.floorMod(b, size) * size + Math.floorMod(a, size)].toDouble()
        val fu = (u - i).let { it * it * (3 - 2 * it) }
        val fv = (v - j).let { it * it * (3 - 2 * it) }
        return (s(i, j) * (1 - fu) + s(i + 1, j) * fu) * (1 - fv) + (s(i, j + 1) * (1 - fu) + s(i + 1, j + 1) * fu) * fv
    }

    /** The scene shifted right and down and rolled clockwise since the start, with the sensor's noise. */
    private fun frame(right: Double, down: Double, roll: Double = 0.0, light: Double = 1.0, noise: Double = 3.0, over: (Int, Int) -> Double? = { _, _ -> null }) =
        IntArray(CameraTurn.WIDTH * CameraTurn.HEIGHT) { p ->
            val x = p % CameraTurn.WIDTH - (CameraTurn.WIDTH - 1) / 2.0 - right
            val y = p / CameraTurn.WIDTH - (CameraTurn.HEIGHT - 1) / 2.0 - down
            val seen = over(p % CameraTurn.WIDTH, p / CameraTurn.WIDTH) ?: at(x * cos(roll) + y * sin(roll), -x * sin(roll) + y * cos(roll))
            (seen * light + random.nextGaussian() * noise).toInt().coerceIn(0, 255)
        }

    private fun walk(frames: Int, next: (Int) -> IntArray): Triple<Float, Float, Float> {
        assertThat(turn.next(next(0))).isNull()
        var x = 0f
        var y = 0f
        var roll = 0f
        for (i in 1..frames) {
            val step = turn.next(next(i))!!
            x += step.x
            y += step.y
            roll += step.roll
        }
        return Triple(x, y, roll)
    }

    @Test
    fun aSlowTurnIsNotLost() {
        val (x, y, roll) = walk(60) { frame(it * 0.15, it * -0.1) }
        assertThat(x).isWithin(0.5f).of(9f)
        assertThat(y).isWithin(0.5f).of(-6f)
        assertThat(roll).isWithin(0.01f).of(0f)
    }

    @Test
    fun aFlickIsFollowed() {
        val (x, y, _) = walk(8) { frame(it * 30.0, it * 14.0) }
        assertThat(x).isWithin(3f).of(240f)
        assertThat(y).isWithin(3f).of(112f)
    }

    @Test
    fun aPhoneTurnedFlatOverTheFloorRollsThePicture() {
        val (x, y, roll) = walk(30) { frame(0.0, 0.0, roll = it * 0.02) }
        assertThat(roll).isWithin(0.03f).of(0.6f)
        assertThat(x).isWithin(1.5f).of(0f)
        assertThat(y).isWithin(1.5f).of(0f)
    }

    @Test
    fun aHeldPhoneStaysPutWhileTheLightChanges() {
        val (x, y, _) = walk(60) { frame(0.0, 0.0, light = 1 - it * 0.004) }
        assertThat(x).isWithin(0.3f).of(0f)
        assertThat(y).isWithin(0.3f).of(0f)
    }

    @Test
    fun somethingMovingInThePictureIsOutvoted() {
        val (x, y, _) = walk(20) { i ->
            frame(0.0, 0.0) { px, py -> if (px in 90..150 && py in 20..80) at(px + 500.0 - i * 3, py.toDouble()) else null }
        }
        assertThat(x).isWithin(2f).of(0f)
        assertThat(y).isWithin(2f).of(0f)
    }

    @Test
    fun aDarkOrPlainPictureTellsNothing() {
        repeat(5) { assertThat(turn.next(IntArray(CameraTurn.WIDTH * CameraTurn.HEIGHT) { (8 + random.nextGaussian() * 2).toInt() })).isNull() }
        assertThat(turn.next(frame(0.0, 0.0))).isNull()
        assertThat(turn.next(frame(1.0, 0.0))!!.x).isWithin(0.3f).of(1f)
    }
}
