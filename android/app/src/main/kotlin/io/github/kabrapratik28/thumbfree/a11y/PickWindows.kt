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
    private var write: TextView? = null

    /** A label: the computers to slide to, and the target tag. Dark, white text; [picked] turns it yellow. */
    private fun pill(text: String, color: Int): TextView = TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(if (color == PICKED) Color.BLACK else Color.WHITE)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(px(14), px(7), px(14), px(7))
        minWidth = px(52)
        background = GradientDrawable().apply {
            cornerRadius = px(20).toFloat()
            setColor(color)
            setStroke(px(1), Color.argb(90, 255, 255, 255))
        }
        elevation = px(4).toFloat()
    }

    /** A round icon button, [size] dp across. */
    private fun round(icon: String, description: String, size: Int = 44): TextView = TextView(context).apply {
        text = icon
        textSize = 18f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        contentDescription = description
        width = px(size)
        height = px(size)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(NORMAL)
            setStroke(px(1), Color.argb(90, 255, 255, 255))
        }
        elevation = px(4).toFloat()
    }

    /** [action] on a tap of [view], with a key-press buzz. */
    private fun onTap(view: View, action: () -> Unit) {
        view.isHapticFeedbackEnabled = true
        view.setOnClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            action()
        }
    }

    /** Pops [view] in: from small and clear to full size. */
    private fun appear(view: View) {
        view.alpha = 0f
        view.scaleX = 0.5f
        view.scaleY = 0.5f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
    }

    /** Shrinks [view] away, then removes its window. */
    private fun vanish(view: View) {
        view.isClickable = false
        view.animate().alpha(0f).scaleX(0.5f).scaleY(0.5f).setDuration(120)
            .withEndAction { runCatching { windowManager.removeView(view) } }.start()
    }

    /** Where a view [w] x [h] goes, centred on [cx] and kept on screen. */
    private fun clampX(cx: Int, w: Int): Int {
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        return (cx - w / 2).coerceIn(px(4), screenW - w - px(4))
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
            val x = clampX(bubble.centerX(), w)
            val y = bubble.top - (i + 1) * step - px(4)
            if (runCatching { windowManager.addView(view, params(x, y, touchable = false)) }.isSuccess) appear(view)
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
            view.setTextColor(if (i == index) Color.BLACK else Color.WHITE)
        }
        return index
    }

    fun hideChoices() {
        labels.forEach { (view, _) -> vanish(view) }
        labels.clear()
    }

    /**
     * Shows Backspace above the circle [bubble] (screen pixels), and Write then Enter below it, centred on it, or moves
     * them there when they show already: they follow the bubble wherever it is placed.
     */
    fun showButtons(bubble: Rect, withWrite: Boolean, onEnter: () -> Unit, onWrite: () -> Unit, onBackspace: () -> Unit) {
        val size = px(44)
        val gap = px(10)
        val x = clampX(bubble.centerX(), size)
        backspace = put(backspace, x, bubble.top - size - gap) {
            round("\u232B", "Delete word").apply { onTap(this) { onBackspace() } }
        }
        // Write only in infinite mode; Enter keeps its place, so nothing moves under the finger.
        if (withWrite) {
            write = put(write, x, bubble.bottom + gap) {
                round("\u270E", "Write").apply { onTap(this) { onWrite() } }
            }
        } else {
            write?.let(::vanish)
            write = null
        }
        enter = put(enter, x, bubble.bottom + gap + size + gap) {
            round("\u23CE", "Enter").apply { onTap(this) { onEnter() } }
        }
    }

    private var device: TextView? = null

    /**
     * The device button, level with Backspace on the side toward the middle of the screen: [text] says where words go;
     * [onTap] switches.
     */
    fun showDevice(bubble: Rect, text: String, onTap: () -> Unit) {
        val size = px(44)
        val gap = px(10)
        val view = device ?: pill(text, NORMAL).apply { onTap(this) { onTap() } }
        if (view.text != text) view.text = text
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = view.measuredWidth
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val left = bubble.centerX() > screenW / 2
        val column = clampX(bubble.centerX(), size) // the buttons' column
        val x = if (left) column - gap - w else column + size + gap
        val y = bubble.top - size - gap + (size - view.measuredHeight) / 2
        device = put(device, x, y) { view } // a new button is added; one showing already is moved
    }

    /** Adds the view [make] gives at [x], [y], or moves [view] there when it shows already. */
    private fun put(view: TextView?, x: Int, y: Int, make: () -> TextView): TextView? {
        if (view != null) {
            val p = view.layoutParams as LayoutParams
            if (p.x != x || p.y != y) {
                p.x = x
                p.y = y
                runCatching { windowManager.updateViewLayout(view, p) }
            }
            return view
        }
        val fresh = make()
        return if (runCatching { windowManager.addView(fresh, params(x, y, touchable = true)) }.isSuccess) fresh.also(::appear)
        else null
    }

    private var tag: TextView? = null

    /** Shows [name] beside [bubble], on the side toward the middle of the screen: where this take's text goes. */
    private var tagName: String? = null

    fun showTarget(name: String, bubble: Rect) {
        if (tagName == name && tag != null) {
            val view = tag!!
            val p = view.layoutParams as LayoutParams
            val screenW = windowManager.currentWindowMetrics.bounds.width()
            val left = bubble.centerX() > screenW / 2
            p.x = if (left) bubble.left - view.width - px(8) else bubble.right + px(8)
            p.y = bubble.centerY() - view.height / 2
            runCatching { windowManager.updateViewLayout(view, p) }
            return
        }
        hideTarget()
        tagName = name
        val view = pill("\u2192 $name", NORMAL)
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val left = bubble.centerX() > screenW / 2
        val x = if (left) bubble.left - view.measuredWidth - px(8) else bubble.right + px(8)
        val y = bubble.centerY() - view.measuredHeight / 2
        if (runCatching { windowManager.addView(view, params(x, y, touchable = false)) }.isSuccess) {
            tag = view
            appear(view)
        }
    }

    fun hideTarget() {
        tag?.let(::vanish)
        tag = null
        tagName = null
    }

    /** Hides the Enter and Backspace buttons. */
    fun hideButtons() = hideEnter()

    fun hideEnter() {
        enter?.let(::vanish)
        enter = null
        backspace?.let(::vanish)
        write?.let(::vanish)
        write = null
        device?.let(::vanish)
        device = null
        backspace = null
    }

    private companion object {
        val NORMAL = Color.argb(230, 32, 33, 36)
        val PICKED = Color.rgb(255, 214, 79)
    }
}
