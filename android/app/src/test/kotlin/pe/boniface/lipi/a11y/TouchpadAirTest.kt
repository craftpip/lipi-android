package pe.boniface.lipi.a11y

import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.TimeUnit.MILLISECONDS
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSensor

/** The touchpad on a phone with a gyroscope: its Air button, and what holds the pointer still. */
@RunWith(RobolectricTestRunner::class)
class TouchpadAirTest {
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val sent = mutableListOf<String>()
    private val touchpad: Touchpad
    private val pad: View
    private val buttons: ViewGroup

    init {
        shadowOf(activity.getSystemService(SensorManager::class.java)).addSensor(ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE))
        touchpad = Touchpad(
            activity, activity.getSystemService(WindowManager::class.java),
            object : PointerActions {
                override fun move(x: Int, y: Int) { sent += "m" }
                override fun scroll(x: Int, y: Int) { sent += "s" }
                override fun press(right: Boolean, down: Boolean) { sent += (if (down) "d" else "u") + (if (right) "r" else "l") }
            },
        )
        pad = (touchpad.view as ViewGroup).getChildAt(0)
        buttons = (touchpad.view as ViewGroup).getChildAt(1) as ViewGroup
        activity.setContentView(FrameLayout(activity).apply { addView(touchpad.view, 300, 340) })
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, MILLISECONDS)

    /** The phone turns left for a moment. */
    private fun turn() = repeat(10) { touchpad.turn(0f, 0f, 1f, 0.01f) }

    private fun touch(view: View, action: Int, now: Long = android.os.SystemClock.uptimeMillis()) {
        val ids = arrayOf(MotionEvent.PointerProperties().apply { id = 0 })
        val points = arrayOf(MotionEvent.PointerCoords().apply { x = 50f; y = 50f })
        view.dispatchTouchEvent(MotionEvent.obtain(now, now, action, 1, ids, points, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    @Test
    fun thePhoneMovesThePointerOnlyWhileAirIsLit() {
        assertThat(buttons.childCount).isEqualTo(3)
        turn()
        assertThat(sent).isEmpty()
        buttons.getChildAt(1).performClick()
        turn()
        assertThat(sent.toSet()).containsExactly("m")
        sent.clear()
        buttons.getChildAt(1).performClick()
        turn()
        assertThat(sent).isEmpty()
    }

    @Test
    fun aFingerOnThePadHoldsThePointerSoATapClicksWhereItWasAimed() {
        buttons.getChildAt(1).performClick()
        pass(500)
        val down = android.os.SystemClock.uptimeMillis()
        touch(pad, MotionEvent.ACTION_DOWN)
        turn()
        touch(pad, MotionEvent.ACTION_UP, down + 50) // by the finger's clock: the pad's fading words move the test's on
        turn() // the lifting finger still shakes the phone
        assertThat(sent).containsExactly("dl")
        pass(400)
        turn()
        assertThat(sent.last()).isEqualTo("m")
    }

    @Test
    fun aHeldButtonDragsWithThePhoneAfterAMoment() {
        buttons.getChildAt(1).performClick()
        pass(500)
        touch(buttons.getChildAt(0), MotionEvent.ACTION_DOWN)
        turn()
        assertThat(sent).containsExactly("dl")
        pass(300)
        turn()
        assertThat(sent.last()).isEqualTo("m")
        touch(buttons.getChildAt(0), MotionEvent.ACTION_UP)
        assertThat(sent.last()).isEqualTo("ul")
    }
}
