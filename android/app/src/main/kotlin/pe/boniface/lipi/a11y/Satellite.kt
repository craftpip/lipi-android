package pe.boniface.lipi.a11y

import android.animation.ValueAnimator
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * A small window by the bubble that comes out of its circle and goes back into it: the X, a message. In a window of its
 * own, the bubble's never changes size: when it did, the system drew the bubble out of place for a frame. Main thread only.
 */
class Satellite(private val windowManager: WindowManager, private val view: View) {
    private val params = LayoutParams(
        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        windowAnimations = 0
        fitInsetsTypes = 0 // x, y are screen pixels, as the bubble's
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
    private var added = false

    /** It shows, or is on its way out of the bubble. */
    var wanted = false
        private set

    val shown: Boolean get() = added && wanted

    /** Comes out of the circle, or goes back into it. [place] puts its window up. */
    fun want(want: Boolean) {
        if (want == wanted) return
        wanted = want
        if (!added) return
        touchable(want)
        grow()
    }

    /** Puts it at [x], [y], [width] by [height], coming out of the point [fromX], [fromY]; all in screen pixels. */
    fun place(x: Int, y: Int, width: Int, height: Int, fromX: Int, fromY: Int) {
        if (!wanted) return // leaving, it goes back from where it is
        view.pivotX = (fromX - x).toFloat()
        view.pivotY = (fromY - y).toFloat()
        if (added && params.x == x && params.y == y && params.width == width && params.height == height) return
        params.x = x
        params.y = y
        params.width = width
        params.height = height
        if (added) return update()
        params.flags = params.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        view.scaleX = 0f
        view.scaleY = 0f
        try {
            windowManager.addView(view, params)
            added = true
            grow()
        } catch (e: RuntimeException) {
            Log.w("Lipi", "bubble's side window failed", e) // the next placement tries again
        }
    }

    /** Takes the window away at once, with the bubble's; what is wanted comes back with the next [place]. */
    fun remove() {
        if (!added) return
        added = false
        view.animate().cancel()
        runCatching { windowManager.removeViewImmediate(view) }
    }

    private fun grow() {
        val to = if (wanted) 1f else 0f
        view.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.scaleX = to
            view.scaleY = to
            return
        }
        view.animate().scaleX(to).scaleY(to).setDuration(if (wanted) OUT_MS else IN_MS)
            .setInterpolator(if (wanted) OvershootInterpolator(0.9f) else AccelerateInterpolator(1.4f)).start()
    }

    /** Gone into the bubble, its window stays for the next time, and no finger lands on it. */
    private fun touchable(on: Boolean) {
        params.flags = if (on) params.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv() else params.flags or LayoutParams.FLAG_NOT_TOUCHABLE
        update()
    }

    private fun update() {
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: IllegalArgumentException) {
            Log.w("Lipi", "bubble's side window gone", e) // the system dropped it: the next placement adds it again
            added = false
        }
    }

    private companion object {
        const val OUT_MS = 260L
        const val IN_MS = 160L
    }
}
