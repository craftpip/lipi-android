package pe.boniface.lipi.a11y

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AirMotionTest {
    private val air = AirMotion()

    /** Turns at [x], [y], [z] radians a second for [seconds], read every 10 ms: the pixels moved, right and down. */
    private fun turn(x: Float, y: Float, z: Float, seconds: Float): Pair<Int, Int> {
        var right = 0
        var down = 0
        repeat((seconds * 100).toInt()) {
            val (dx, dy) = air.turned(x, y, z, 0.01f)
            right += dx
            down += dy
        }
        return right to down
    }

    @Test
    fun aFlatPhoneTurnedLeftMovesThePointerLeftAndNotUp() {
        air.gravity(0f, 0f, 9.8f)
        val (right, down) = turn(0f, 0f, 1f, 0.5f)
        assertThat(right).isLessThan(-300)
        assertThat(down).isEqualTo(0)
    }

    @Test
    fun anUprightPhoneTurnsAroundItsLongSide() {
        repeat(50) { air.gravity(0f, 9.8f, 0f) }
        assertThat(turn(0f, -1f, 0f, 0.5f).first).isGreaterThan(300)
        air.rest()
        assertThat(turn(0f, 0f, 1f, 0.5f).first).isEqualTo(0) // rolled like a steering wheel: not a turn
    }

    @Test
    fun tippingTheTopUpMovesThePointerUp() {
        air.gravity(0f, 0f, 9.8f)
        val (right, down) = turn(1f, 0f, 0f, 0.5f)
        assertThat(down).isLessThan(-300)
        assertThat(right).isEqualTo(0)
    }

    @Test
    fun aTremblingHandMovesNothing() {
        air.gravity(0f, 0f, 9.8f)
        assertThat(turn(0.012f, 0f, -0.012f, 3f)).isEqualTo(0 to 0)
    }

    @Test
    fun theSameTurnGoesFurtherWhenFast() {
        air.gravity(0f, 0f, 9.8f)
        val slow = -turn(0f, 0f, 0.2f, 2f).first
        air.rest()
        val fast = -turn(0f, 0f, 2f, 0.2f).first
        assertThat(slow).isGreaterThan(100)
        assertThat(fast).isGreaterThan(slow * 2)
    }

    @Test
    fun aGapBetweenReadingsIsNotATurn() {
        air.gravity(0f, 0f, 9.8f)
        assertThat(-air.turned(0f, 0f, 1f, 30f).first).isLessThan(200)
    }
}
