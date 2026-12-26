package pe.boniface.lipi.a11y

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import pe.boniface.lipi.R
import pe.boniface.lipi.core.session.Palette

/** The app's own typeface for whatever floats over other apps; the phone's when it can't be read. */
internal fun figtree(context: Context, weight: Int): Typeface = Typeface.create(
    runCatching { context.resources.getFont(R.font.figtree) }.getOrNull() ?: Typeface.DEFAULT, weight, false,
)

/** What the bubble is doing, in a word: a pill in the theme's button colours. */
internal fun GradientDrawable.dressAsLabel(theme: Palette, outlined: Boolean, dp: Float) {
    cornerRadius = 18 * dp
    setColor(theme.buttons)
    setStroke(if (outlined) dp.toInt().coerceAtLeast(1) else 0, theme.edge)
}

/**
 * A line that shows for a moment at the bottom middle of the screen, above the keyboard, dressed as the bubble's labels:
 * for what has no bubble to stand by (it was put away), or happened on another device. Main thread only;
 * [windowManager] must be the accessibility service's. Never touchable.
 */
class Notice(private val context: Context, private val windowManager: WindowManager) {
    private val dp = context.resources.displayMetrics.density
    private var view: View? = null
    private val leave = Runnable(::hide)

    /** Shows [text] above [keyboardTop] (screen pixels; null with no keyboard) for [ms]; false when the system refused. */
    fun show(text: String, keyboardTop: Int?, ms: Long): Boolean {
        view?.let(::drop)
        val metrics = windowManager.currentWindowMetrics
        val screen = metrics.bounds
        val line = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = figtree(context, 600)
            setTextColor(Palette.current.glyph)
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            maxWidth = minOf((320 * dp).toInt(), screen.width() - (32 * dp).toInt())
            background = GradientDrawable().apply { dressAsLabel(Palette.current, Palette.outlined, dp) }
            accessibilityPaneTitle = text // TalkBack reads it as it comes, as it did a toast
        }
        line.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val floor = keyboardTop ?: (screen.bottom - metrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom)
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            fitInsetsTypes = 0
            x = (screen.width() - line.measuredWidth) / 2
            y = floor - line.measuredHeight - (24 * dp).toInt()
        }
        if (runCatching { windowManager.addView(line, params) }.isFailure) return false
        view = line
        line.alpha = 0f
        line.translationY = 8 * dp
        line.animate().alpha(1f).translationY(0f).setDuration(160).start()
        line.postDelayed(leave, ms)
        return true
    }

    fun hide() {
        val line = view ?: return
        view = null
        line.removeCallbacks(leave)
        line.animate().alpha(0f).setDuration(140).withEndAction {
            line.visibility = View.INVISIBLE // a blank frame first, or the system shows its last frame: a blink
            line.postDelayed({ runCatching { windowManager.removeView(line) } }, 48)
        }.start()
    }

    private fun drop(line: View) {
        line.removeCallbacks(leave)
        view = null
        runCatching { windowManager.removeViewImmediate(line) }
    }
}
