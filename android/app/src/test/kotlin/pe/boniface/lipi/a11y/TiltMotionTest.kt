package pe.boniface.lipi.a11y

import com.google.common.truth.Truth.assertThat
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test

class TiltMotionTest {
    private val tilt = TiltMotion()

    /** Holds the phone with its top edge [front] degrees up and its right edge [side] degrees down for a second. */
    private fun hold(front: Double, side: Double = 0.0): Pair<Int, Int> {
        val f = Math.toRadians(front)
        val s = Math.toRadians(side)
        var right = 0
        var down = 0
        repeat(100) {
            val (x, y) = tilt.felt((-9.8 * sin(s)).toFloat(), (9.8 * cos(s) * sin(f)).toFloat(), (9.8 * cos(s) * cos(f)).toFloat(), 0.01f)
            right += x
            down += y
        }
        return right to down
    }

    @Test
    fun asItWasHeldAtTheStartThePointerStandsStill() {
        assertThat(hold(40.0)).isEqualTo(0 to 0)
        assertThat(hold(41.5, side = 1.5)).isEqualTo(0 to 0) // the hand's tremble
    }

    @Test
    fun itRollsTheWayThePhoneIsTilted() {
        hold(40.0)
        val (right, down) = hold(40.0, side = 15.0)
        assertThat(right).isGreaterThan(200)
        assertThat(down).isWithin(right / 10).of(0)
        hold(40.0)
        assertThat(hold(25.0).second).isLessThan(-200) // the top tipped away: up
        hold(40.0)
        assertThat(hold(55.0).second).isGreaterThan(200)
    }

    @Test
    fun furtherIsFasterAndAFreshStartIsLevel() {
        hold(40.0)
        val little = hold(40.0, side = 8.0).first
        assertThat(hold(40.0, side = 20.0).first).isGreaterThan(little * 3)
        tilt.rest()
        assertThat(hold(40.0, side = 20.0)).isEqualTo(0 to 0)
    }
}
