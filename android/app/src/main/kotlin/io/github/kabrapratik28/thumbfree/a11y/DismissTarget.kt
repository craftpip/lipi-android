package io.github.kabrapratik28.thumbfree.a11y

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import io.github.kabrapratik28.thumbfree.core.session.Palette

/**
 * The drop spot that removes the bubble: while the bubble is dragged, a round x at the bottom middle of the screen. A
 * bubble brought near it pulls the spot bigger; let go there, the bubble hides (Lipi's Show bubble, or its quick
 * settings tile, brings it back). Never touchable: the finger stays the bubble's.
 */
class DismissTarget(private val context: Context, private val windowManager: WindowManager) {
    private val density = context.resources.displayMetrics.density
    private val size = (88 * density).toInt() // room for the grown circle
    private var view: Spot? = null

    /** Whether the bubble's middle at ([x], [y]), screen pixels, is over the spot. */
    var over = false
        private set

    private inner class Spot : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        var near = false
            set(value) {
                if (field == value) return
                field = value
                invalidate()
                if (value) performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
            }

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f
            val theme = Palette.current
            val r = (if (near) 38f else 28f) * density
            fill.color = theme.buttons
            fill.alpha = 235
            canvas.drawCircle(c, c, r, fill)
            line.color = theme.glyph
            line.strokeWidth = 2.5f * density
            val a = (if (near) 11f else 8f) * density
            canvas.drawLine(c - a, c - a, c + a, c + a, line)
            canvas.drawLine(c - a, c + a, c + a, c - a, line)
        }
    }

    /** Shows the spot, if it isn't, at the bottom middle of the screen. */
    fun show() {
        if (view != null) return
        val spot = Spot()
        val bounds = windowManager.currentWindowMetrics.bounds
        val bottomInset = windowManager.currentWindowMetrics.windowInsets
            .getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
        val params = LayoutParams(
            size, size, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            fitInsetsTypes = 0
            x = (bounds.width() - size) / 2
            y = bounds.height() - bottomInset - size - (24 * density).toInt()
        }
        if (runCatching { windowManager.addView(spot, params) }.isFailure) return
        spot.alpha = 0f
        spot.translationY = 24 * density
        spot.animate().alpha(1f).translationY(0f).setDuration(160).start()
        view = spot
        centerX = params.x + size / 2f
        centerY = params.y + size / 2f
    }

    private var centerX = 0f
    private var centerY = 0f

    /** The bubble's middle is at ([x], [y]): the spot grows when it is close. */
    fun track(x: Float, y: Float) {
        val spot = view ?: return
        over = kotlin.math.hypot(x - centerX, y - centerY) < 64 * density
        spot.near = over
    }

    fun hide() {
        val spot = view ?: return
        view = null
        over = false
        spot.animate().alpha(0f).translationY(24 * density).setDuration(140)
            .withEndAction {
                spot.visibility = View.INVISIBLE // a blank frame first, or the system shows its last frame: a blink
                spot.postDelayed({ runCatching { windowManager.removeView(spot) } }, 48)
            }.start()
    }
}
