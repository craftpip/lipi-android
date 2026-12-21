package io.github.kabrapratik28.thumbfree.a11y

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView

/**
 * The small round labels next to the bubble: the computers a held bubble can slide to, and the Enter button while a
 * take listens. Overlay windows of the accessibility service, like the bubble; they never take focus.
 */
class PickWindows(private val context: Context, private val windowManager: WindowManager) {
    private val density = context.resources.displayMetrics.density
    private fun px(dp: Int) = (dp * density).toInt()

    private val labels = mutableListOf<Pair<TextView, Rect>>()
    private var enter: TextView? = null
    private var backspace: TextView? = null

    private fun pill(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        textSize = 15f
        setTextColor(Color.BLACK)
        gravity = Gravity.CENTER
        setPadding(px(14), px(8), px(14), px(8))
        minWidth = px(56)
        background = GradientDrawable().apply {
            cornerRadius = px(24).toFloat()
            setColor(color)
            setStroke(px(2), Color.argb(160, 0, 0, 0))
        }
        elevation = px(6).toFloat()
    }

    private fun params(x: Int, y: Int, touchable: Boolean) = LayoutParams(
        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // Screen pixels, as the bubble's window uses: no status bar or cutout inset may shift them off the bubble.
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        this.x = x
        this.y = y
    }

    /** Shows [names] stacked above [bubble] (screen pixels), the first nearest to it. */
    fun showChoices(names: List<String>, bubble: Rect) {
        hideChoices()
        val step = px(52)
        names.forEachIndexed { i, name ->
            val view = pill(name, NORMAL)
            view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = view.measuredWidth
            val h = view.measuredHeight
            val screenW = windowManager.currentWindowMetrics.bounds.width()
            val x = (bubble.centerX() - w / 2).coerceIn(0, screenW - w)
            val y = bubble.top - (i + 1) * step - px(4)
            runCatching { windowManager.addView(view, params(x, y, touchable = false)) }
            labels += view to Rect(x, y, x + w, y + h)
        }
    }

    /** The choice under the finger at [x], [y] (screen pixels), with some room around each, or -1; highlights it. */
    fun pick(x: Float, y: Float): Int {
        val slack = px(14)
        val index = labels.indexOfFirst { (_, r) ->
            x >= r.left - slack * 3 && x <= r.right + slack * 3 && y >= r.top - slack && y <= r.bottom + slack
        }
        labels.forEachIndexed { i, (view, _) ->
            (view.background as GradientDrawable).setColor(if (i == index) PICKED else NORMAL)
        }
        return index
    }

    fun hideChoices() {
        labels.forEach { (view, _) -> runCatching { windowManager.removeView(view) } }
        labels.clear()
    }

    /** Shows the Enter button under [bubble]; [onTap] when it is tapped. */
    fun showEnter(bubble: Rect, onTap: () -> Unit) {
        if (enter != null) return
        val view = pill("\u23CE  Enter", NORMAL)
        view.setOnClickListener { onTap() }
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val x = (bubble.centerX() - view.measuredWidth / 2).coerceIn(0, screenW - view.measuredWidth)
        val y = bubble.bottom + px(8)
        if (runCatching { windowManager.addView(view, params(x, y, touchable = true)) }.isSuccess) enter = view
    }

    /** Shows the Backspace button above [bubble]; [onTap] when it is tapped. */
    fun showBackspace(bubble: Rect, onTap: () -> Unit) {
        if (backspace != null) return
        val view = pill("\u232B  Word", NORMAL)
        view.setOnClickListener { onTap() }
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val x = (bubble.centerX() - view.measuredWidth / 2).coerceIn(0, screenW - view.measuredWidth)
        val y = bubble.top - view.measuredHeight - px(8)
        if (runCatching { windowManager.addView(view, params(x, y, touchable = true)) }.isSuccess) backspace = view
    }

    /** Hides the Enter and Backspace buttons. */
    fun hideEnter() {
        enter?.let { runCatching { windowManager.removeView(it) } }
        enter = null
        backspace?.let { runCatching { windowManager.removeView(it) } }
        backspace = null
    }

    private companion object {
        val NORMAL = Color.rgb(255, 214, 79)
        val PICKED = Color.rgb(255, 255, 255)
    }
}
