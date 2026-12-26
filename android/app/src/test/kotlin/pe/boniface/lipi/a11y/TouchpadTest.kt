package pe.boniface.lipi.a11y

import android.graphics.Rect
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.google.common.truth.Truth.assertThat
import pe.boniface.lipi.core.session.BubblePlacement
import java.util.concurrent.TimeUnit.MILLISECONDS
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TouchpadTest {
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val sent = mutableListOf<String>()
    private val touchpad = Touchpad(
        activity, activity.getSystemService(WindowManager::class.java),
        object : PointerActions {
            override fun move(x: Int, y: Int) { sent += "m" }
            override fun scroll(x: Int, y: Int) { sent += if (y > 0) "s+" else "s-" }
            override fun press(right: Boolean, down: Boolean) { sent += (if (down) "d" else "u") + (if (right) "r" else "l") }
        },
    )
    private val pad = (touchpad.view as ViewGroup).getChildAt(0)
    private var now = 1_000L

    init {
        activity.setContentView(FrameLayout(activity).apply { addView(touchpad.view, 300, 340) })
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun touch(action: Int, vararg at: Pair<Float, Float>, after: Long = 10) {
        now += after
        shadowOf(Looper.getMainLooper()).idleFor(after, MILLISECONDS)
        val ids = Array(at.size) { MotionEvent.PointerProperties().apply { id = it } }
        val points = Array(at.size) { i -> MotionEvent.PointerCoords().apply { x = at[i].first; y = at[i].second } }
        pad.dispatchTouchEvent(MotionEvent.obtain(now, now, action, at.size, ids, points, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    private fun pass(ms: Long) { now += ms; shadowOf(Looper.getMainLooper()).idleFor(ms, MILLISECONDS) }
    private val secondDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
    private val secondUp = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    @Test
    fun aTapIsALeftClick() {
        touch(MotionEvent.ACTION_DOWN, 50f to 50f)
        touch(MotionEvent.ACTION_UP, 50f to 50f)
        pass(500)
        assertThat(sent).containsExactly("dl", "ul").inOrder()
    }

    @Test
    fun twoTapsAreADoubleClick() {
        repeat(2) {
            touch(MotionEvent.ACTION_DOWN, 50f to 50f, after = 60)
            touch(MotionEvent.ACTION_UP, 50f to 50f)
        }
        pass(500)
        assertThat(sent).containsExactly("dl", "ul", "dl", "ul").inOrder()
    }

    @Test
    fun aFingerMovesThePointerAndPressesNothing() {
        touch(MotionEvent.ACTION_DOWN, 50f to 50f)
        for (i in 1..5) touch(MotionEvent.ACTION_MOVE, 50f + 10 * i to 50f)
        touch(MotionEvent.ACTION_UP, 100f to 50f)
        pass(500)
        assertThat(sent.toSet()).containsExactly("m")
    }

    @Test
    fun aTapThenAMoveDragsUntilTheFingerLifts() {
        touch(MotionEvent.ACTION_DOWN, 50f to 50f)
        touch(MotionEvent.ACTION_UP, 50f to 50f)
        touch(MotionEvent.ACTION_DOWN, 50f to 50f, after = 80)
        for (i in 1..5) touch(MotionEvent.ACTION_MOVE, 50f + 10 * i to 50f, after = 100)
        assertThat(sent.first()).isEqualTo("dl")
        assertThat(sent).doesNotContain("ul")
        touch(MotionEvent.ACTION_UP, 100f to 50f)
        assertThat(sent.last()).isEqualTo("ul")
    }

    @Test
    fun twoFingersScrollOrTapForARightClick() {
        touch(MotionEvent.ACTION_DOWN, 50f to 50f)
        touch(secondDown, 50f to 50f, 90f to 50f)
        touch(secondUp, 50f to 50f, 90f to 50f)
        touch(MotionEvent.ACTION_UP, 50f to 50f)
        assertThat(sent).containsExactly("dr", "ur").inOrder()
        sent.clear()
        touch(MotionEvent.ACTION_DOWN, 50f to 50f, after = 400)
        touch(secondDown, 50f to 50f, 90f to 50f)
        for (i in 1..5) touch(MotionEvent.ACTION_MOVE, 50f to 50f + 10 * i, 90f to 50f + 10 * i)
        touch(secondUp, 50f to 100f, 90f to 100f)
        touch(MotionEvent.ACTION_MOVE, 50f to 130f)
        touch(MotionEvent.ACTION_UP, 50f to 130f)
        assertThat(sent.toSet()).containsExactly("s+")
    }

    @Test
    fun theButtonsHoldWhileTheFingerDoes() {
        val right = ((touchpad.view as ViewGroup).getChildAt(1) as ViewGroup).getChildAt(1)
        right.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 5f, 5f, 0))
        assertThat(sent).containsExactly("dr")
        right.dispatchTouchEvent(MotionEvent.obtain(0, 900, MotionEvent.ACTION_UP, 5f, 5f, 0))
        assertThat(sent).containsExactly("dr", "ur").inOrder()
    }

    @Test
    fun itLiesBesideTheBubbleOnTheSideWithRoomAndOnTheScreen() {
        val area = BubblePlacement.Box(0, 80, 1080, 2300)
        for (y in listOf(100, 1200, 2200)) {
            val onRight = Rect(930, y, 1074, y + 144)
            val onLeft = Rect(6, y, 150, y + 144)
            val a = Touchpad.spot(onRight, area, 2300, 2.6f)
            val b = Touchpad.spot(onLeft, area, 2300, 2.6f)
            assertThat(a.right).isLessThan(onRight.left)
            assertThat(b.left).isGreaterThan(onLeft.right)
            for (at in listOf(a, b)) {
                assertThat(at.width()).isAtLeast(800)
                assertThat(at.top).isAtLeast(80 + (48 * 2.6f).toInt())
                assertThat(at.bottom).isAtMost(2300)
                assertThat(at.left).isAtLeast(0)
                assertThat(at.right).isAtMost(1080)
            }
        }
    }
}
