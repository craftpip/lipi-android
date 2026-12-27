package pe.boniface.lipi.a11y

import android.graphics.Rect
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowMetrics
import android.widget.FrameLayout
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.TimeUnit.MILLISECONDS
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class BubbleControlsTest {
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val root = FrameLayout(activity).also(activity::setContentView)

    /** Puts each capsule in the activity, so its buttons are attached and pressed as on screen. */
    private val windowManager = object : WindowManager by activity.getSystemService(WindowManager::class.java) {
        override fun addView(view: View, params: ViewGroup.LayoutParams) = root.addView(view, FrameLayout.LayoutParams(-2, -2))
        override fun updateViewLayout(view: View, params: ViewGroup.LayoutParams) = Unit
        override fun removeView(view: View) = root.removeView(view)
        override fun getCurrentWindowMetrics() = WindowMetrics(Rect(0, 0, 1080, 2400), WindowInsets.CONSUMED, 1f)
    }
    private val deletes = mutableListOf<Boolean>()
    private val controls = BubbleControls(activity, windowManager)
    private lateinit var delete: View
    private val enters = mutableListOf<String>()

    @Before
    fun setUp() {
        controls.show(
            Rect(0, 500, 60, 560), 60, 1f, emptyList(), "", withWrite = false,
            onTarget = {}, onBackspace = { deletes += it }, onWrite = {}, onEnter = { enters += "tap" },
        )
        val found = ArrayList<View>()
        root.findViewsWithText(found, "Delete word", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        delete = found.single()
    }

    private fun touch(action: Int, x: Float = 5f) {
        delete.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, x, 5f, 0))
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, MILLISECONDS)

    @Test
    fun aTapDeletesOneWord() {
        touch(MotionEvent.ACTION_DOWN)
        idle(50)
        touch(MotionEvent.ACTION_UP)
        idle(2_000)
        assertThat(deletes).containsExactly(false)
    }

    @Test
    fun aHoldGoesOnDeletingUntilTheFingerLifts() {
        touch(MotionEvent.ACTION_DOWN)
        idle(2_000)
        val whileHeld = deletes.size
        assertThat(whileHeld).isAtLeast(8)
        assertThat(deletes).doesNotContain(false)
        touch(MotionEvent.ACTION_UP)
        idle(2_000)
        assertThat(deletes).hasSize(whileHeld) // no click after it either
    }

    @Test
    fun aDragStopsTheDeleting() {
        touch(MotionEvent.ACTION_DOWN)
        idle(1_000)
        val before = deletes.size
        assertThat(before).isAtLeast(1)
        touch(MotionEvent.ACTION_MOVE, x = 400f)
        idle(2_000)
        assertThat(deletes).hasSize(before)
    }

    private fun enter() = ArrayList<View>().also {
        root.findViewsWithText(it, "Enter", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
    }.single()

    private fun View.at(action: Int, ms: Long, x: Float = 5f) = dispatchTouchEvent(MotionEvent.obtain(0, ms, action, x, 5f, 0))

    @Test
    fun aQuickEnterIsATapAndADragIsNeither() {
        enter().run {
            at(MotionEvent.ACTION_DOWN, 0)
            idle(100)
            at(MotionEvent.ACTION_UP, 100)
            idle(1_000)
            assertThat(enters).containsExactly("tap")
            at(MotionEvent.ACTION_DOWN, 0)
            at(MotionEvent.ACTION_MOVE, 50, x = 400f)
            idle(1_000)
            at(MotionEvent.ACTION_UP, 1_000, x = 400f)
        }
        idle(1_000)
        assertThat(enters).containsExactly("tap")
    }

    @Test
    fun enterHeldDoesNothing() {
        enter().run {
            at(MotionEvent.ACTION_DOWN, 0)
            idle(1_000)
            at(MotionEvent.ACTION_UP, 1_000)
        }
        idle(1_000)
        assertThat(enters).isEmpty()
    }

    // Half behind the screen's edge the capsules go along with the circle, and every glyph moves whole into the half that
    // still shows; the picture is written when tuck.out names a place for it.
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @org.robolectric.annotation.Config(qualifiers = "xhdpi")
    fun behindTheEdgeTheGlyphsMoveSmallerIntoTheHalfThatShows() {
        controls.hide()
        idle(1_000)
        val dp = activity.resources.displayMetrics.density
        val bubble = BubbleView(activity, onChip = {}).apply { targetIcon = pe.boniface.lipi.R.drawable.ic_bubble_pen }
        bubble.measure(0, 0)
        val size = bubble.sizePx
        for (right in listOf(false, true)) {
            root.removeAllViews()
            val edge = if (right) 1080 else 0
            val circle = Rect(edge - size / 2, 900, edge + size / 2, 900 + size)
            val shown = ArrayList<Pair<View, WindowManager.LayoutParams>>()
            val windows = object : WindowManager by windowManager {
                override fun getCurrentWindowMetrics() = windowManager.currentWindowMetrics // a default method: not delegated
                override fun addView(view: View, params: ViewGroup.LayoutParams) {
                    view.layoutParams = params
                    shown += view to params as WindowManager.LayoutParams
                }
                override fun updateViewLayout(view: View, params: ViewGroup.LayoutParams) = Unit
            }
            BubbleControls(activity, windows).show(
                circle, bubble.discPx, 1f,
                listOf("a", "b").map { BubbleControls.Target(it, it, pe.boniface.lipi.R.drawable.ic_ctl_enter, true) }, "a", withWrite = true,
                onTarget = {}, onBackspace = {}, onWrite = {}, onEnter = {}, touchpad = false,
            )
            val from = if (right) 1080 - size else 0
            val picture = android.graphics.Bitmap.createBitmap(size, 900 + 5 * size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(picture).apply { drawColor(android.graphics.Color.LTGRAY) }
            for ((capsule, at) in shown) {
                capsule.layout(0, 0, capsule.measuredWidth, capsule.measuredHeight)
                canvas.save()
                canvas.translate((at.x - from).toFloat(), at.y.toFloat())
                capsule.draw(canvas)
                canvas.restore()
                val group = capsule as ViewGroup
                for (i in 0 until group.childCount) {
                    val button = group.getChildAt(i) as ViewGroup
                    val glyph = button.getChildAt(0) as android.widget.ImageView
                    val left = at.x + button.left + glyph.left + glyph.translationX + glyph.paddingLeft
                    val end = left + glyph.width - glyph.paddingLeft - glyph.paddingRight
                    assertThat(glyph.scaleX).isLessThan(0.8f)
                    assertThat(left).isAtLeast(0f)
                    assertThat(end).isAtMost(1080f)
                }
            }
            assertThat(shown).hasSize(2)
            System.getProperty("tuck.out")?.let { out ->
                bubble.mirrored = right
                bubble.faint = false
                bubble.tucked = true
                idle(500)
                bubble.render(pe.boniface.lipi.core.session.BubbleUi.Recording(0.5f, locked = true, elapsedMs = 0))
                bubble.measure(0, 0)
                bubble.layout(0, 0, bubble.measuredWidth, bubble.measuredHeight)
                canvas.translate((circle.left - from).toFloat(), circle.top.toFloat())
                bubble.draw(canvas)
                java.io.File("$out-mega-$right-$dp.png").outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
