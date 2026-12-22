package io.github.kabrapratik28.thumbfree.a11y

import android.animation.LayoutTransition
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.util.TypedValue
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.kabrapratik28.thumbfree.R

/**
 * The bubble's controls while it is active, on one rail through the circle's centre: above it a capsule with the
 * target's icon (a tap switches) and Backspace, below it a capsule with Write (infinite mode only) and Enter. Two overlay windows of the
 * accessibility service, moved as one with the bubble; they never take focus.
 */
class BubbleControls(private val context: Context, private val windowManager: WindowManager) {
    private val density = context.resources.displayMetrics.density
    private fun px(dp: Float) = (dp * density).toInt()

    /** The targets the switch offers: a key and a short label each, in order. */
    data class Target(val key: String, val label: String, val icon: Int, val online: Boolean = true)

    private var top: LinearLayout? = null
    private var bottom: LinearLayout? = null
    private var switch: FrameLayout? = null
    private var write: View? = null
    private var shownTargets: List<Target> = emptyList()
    private var shownCurrent: String? = null
    private var builtIn: io.github.kabrapratik28.thumbfree.core.session.Palette? = null // the theme the capsules wear
    private var builtOutline = false

    /** How far below the circle the lower capsule reaches, for the bubble to keep clear of the keyboard. */
    val belowPx: Int get() = px(GAP + 2 * PAD) + 2 * cell - cell / 5

    /** One button cell: the capsules are exactly as wide as the bubble's circle. */
    private var cell = px(BUTTON)

    /**
     * Shows the controls on [bubble] (the circle, screen pixels), or moves them there. [targets] fill the switch
     * (none: no switch), [current] lit; Write shows only [withWrite].
     */
    fun show(
        bubble: Rect, disc: Int, opacity: Float, targets: List<Target>, current: String, withWrite: Boolean,
        onTarget: (String) -> Unit, onBackspace: () -> Unit, onWrite: () -> Unit, onEnter: () -> Unit,
        onShiftEnter: () -> Unit = {},
    ) {
        val fit = disc - 2 * px(PAD) // the capsules as wide as the bubble's visible disc, each button as tall
        val theme = io.github.kabrapratik28.thumbfree.core.session.Palette.current
        val outline = io.github.kabrapratik28.thumbfree.core.session.Palette.outlined
        if ((fit > 0 && fit != cell) || theme != builtIn || outline != builtOutline) {
            builtOutline = outline
            // A new bubble size or theme: build the capsules again, at its width and in its colours.
            builtIn = theme
            listOfNotNull(top, bottom, flash).forEach { runCatching { windowManager.removeView(it) } }
            top = null; bottom = null; switch = null; write = null; flash = null
            shownTargets = emptyList(); shownCurrent = null
            if (fit > 0) cell = fit
        }
        val upper = top ?: capsule().also { capsule ->
            // A button cell like the others: the same size, so both capsules space alike.
            switch = FrameLayout(context)
            capsule.addView(switch, LinearLayout.LayoutParams(cell, cell))
            capsule.addView(icon(R.drawable.ic_ctl_backspace, "Delete word", onBackspace))
            add(capsule)
            top = capsule
        }
        if (targets != shownTargets || current != shownCurrent) fillSwitch(targets, current, onTarget)
        switch?.visibility = if (targets.size > 1) View.VISIBLE else View.GONE

        val lower = bottom ?: capsule().also { capsule ->
            capsule.layoutTransition = LayoutTransition().apply { setDuration(180) }
            write = icon(R.drawable.ic_ctl_write, "Write", onWrite)
            capsule.addView(write)
            // A tap is Enter; a hold is Shift+Enter, a new line without sending.
            capsule.addView(icon(R.drawable.ic_ctl_enter, "Enter", onEnter).apply {
                setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    onShiftEnter()
                    true
                }
            })
            add(capsule)
            bottom = capsule
        }
        // Without Write, Enter moves up into its place, and the capsule shrinks with it.
        write?.visibility = if (withWrite) View.VISIBLE else View.GONE

        tighten(upper)
        tighten(lower)
        place(upper, bubble, above = true, opacity)
        place(lower, bubble, above = false, opacity)
    }

    /**
     * Two buttons in one capsule sit a little closer: the second rides up over the first's empty edge by a fifth of a
     * cell, and the capsule shortens with it. A lone button keeps its place.
     */
    private fun tighten(capsule: LinearLayout) {
        val shown = (0 until capsule.childCount).map { capsule.getChildAt(it) }.filter { it.visibility != View.GONE }
        shown.forEachIndexed { i, child ->
            val lp = child.layoutParams as LinearLayout.LayoutParams
            val top = if (i == 0) 0 else -(cell / 5)
            if (lp.topMargin != top) {
                lp.topMargin = top
                child.layoutParams = lp
            }
        }
    }

    fun hide() {
        top?.removeCallbacks(hideFlash)
        listOfNotNull(top, bottom, flash).forEach(::vanish)
        flash = null
        top = null
        bottom = null
        switch = null
        write = null
        shownTargets = emptyList()
        shownCurrent = null
    }

    /**
     * The switch: the current target's icon alone (dimmed and struck through with a diagonal line when offline); a tap moves to
     * the next target, and its name shows beside the capsule for a moment.
     */
    private fun fillSwitch(targets: List<Target>, current: String, onTarget: (String) -> Unit) {
        val row = switch ?: return
        val changed = shownCurrent != null && shownCurrent != current
        shownTargets = targets
        shownCurrent = current
        val target = targets.firstOrNull { it.key == current } ?: return
        val face = (row.getChildAt(0) as? ImageView) ?: ImageView(context).apply {
            // A little smaller than the other icons: the device glyphs fill their whole box.
            row.addView(this, FrameLayout.LayoutParams(px(ICON - 2), px(ICON - 2), Gravity.CENTER))
        }
        face.setImageDrawable(context.getDrawable(target.icon)!!.mutate().apply { setTint(if (target.online) INK else DIM_OFF) })
        face.contentDescription = target.label
        // Offline: one diagonal line struck through the device's own icon, cut out of it by a band of the capsule colour.
        val mark = row.getChildAt(1) ?: object : View(context) {
            private val cut = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = android.graphics.Paint.Cap.ROUND
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                val w = width.toFloat(); val h = height.toFloat(); val i = w * 0.08f
                cut.color = SURFACE; cut.strokeWidth = px(5f).toFloat()
                canvas.drawLine(i, i, w - i, h - i, cut)
                cut.color = DIM; cut.strokeWidth = px(2f).toFloat()
                canvas.drawLine(i, i, w - i, h - i, cut)
            }
        }.also { row.addView(it, FrameLayout.LayoutParams(px(ICON + 2), px(ICON + 2), Gravity.CENTER)) }
        mark.visibility = if (target.online) View.GONE else View.VISIBLE
        if (row.tag == null) {
            row.tag = true
            val glow = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CIRCLE) }
            row.background = glow // the whole button lights, edge to edge
            dragOrPress(row, glow)
        }
        row.setOnClickListener {
            Buzz.tick(context)
            val keys = shownTargets.map(Target::key)
            onTarget(keys[(keys.indexOf(shownCurrent) + 1).mod(keys.size)])
        }
        if (changed) {
            face.alpha = 0f
            face.scaleX = 0.6f
            face.scaleY = 0.6f
            face.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(OvershootInterpolator(2f)).start()
            flashLabel(if (target.online) target.label else context.getString(R.string.bubble_target_unavailable, target.label), target.online)
        }
    }

    private var flash: TextView? = null
    private val hideFlash = Runnable { flash?.let(::vanish); flash = null }

    /** The switched-to target's name, beside the capsule toward the middle of the screen, for a moment. */
    private fun flashLabel(text: String, online: Boolean) {
        val capsule = top ?: return
        val at = capsule.layoutParams as? LayoutParams ?: return
        capsule.removeCallbacks(hideFlash)
        flash?.let { runCatching { windowManager.removeView(it) } }
        val label = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = runCatching { context.resources.getFont(R.font.figtree) }.getOrNull()?.let { Typeface.create(it, 600, false) }
                ?: Typeface.create("sans-serif-medium", Typeface.NORMAL)
            // In the buttons' colours, so it reads in every theme; "PC is not available" a little dimmer.
            setTextColor(if (online) LIME else DIM)
            setPadding(px(14f), px(8f), px(14f), px(8f))
            background = GradientDrawable().apply { cornerRadius = px(18f).toFloat(); setColor(SURFACE) }
        }
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val sh = px(SHADOW)
        val onLeft = at.x + capsule.width / 2 > screenW / 2
        val x = if (onLeft) at.x + sh - px(8f) - label.measuredWidth else at.x + capsule.width - sh + px(8f)
        val y = at.y + sh + px(PAD) + cell / 2 - label.measuredHeight / 2 // level with the icon
        add(label, x, y, touchable = false)
        flash = label
        capsule.postDelayed(hideFlash, if (online) 1_300L else 2_200L) // long enough to read why
    }

    /** A dark, slightly clear vertical capsule. */
    private fun capsule() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        // A margin of SHADOW round the white capsule, inside the window, so its soft shadow isn't cut off.
        val sh = px(SHADOW)
        setPadding(px(PAD) + sh, px(PAD) + sh, px(PAD) + sh, px(PAD) + sh)
        minimumWidth = cell + 2 * px(PAD) + 2 * sh
        val radius = (cell / 2 + px(PAD)).toFloat()
        background = android.graphics.drawable.InsetDrawable(GradientDrawable().apply {
            cornerRadius = radius
            setColor(SURFACE)
            if (io.github.kabrapratik28.thumbfree.core.session.Palette.outlined) setStroke(px(1f).coerceAtLeast(1), theme.edge)
        }, sh)
        // No elevation: a shadow fades apart from its capsule, so hiding the buttons blinked.
    }

    /** A flat icon button: white line icon; under the finger a soft highlight, a small shrink and a key buzz. */
    private fun icon(drawable: Int, description: String, action: () -> Unit): View {
        // The press highlight: a 40 dp circle in the middle, clear of the capsule's edges.
        val glow = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(CIRCLE) }
        val frame = FrameLayout(context).apply {
            contentDescription = description
            background = glow // the whole button lights, edge to edge
            isHapticFeedbackEnabled = true
            addView(ImageView(context).apply {
                setImageDrawable(context.getDrawable(drawable)!!.mutate().apply { setTint(INK) })
            }, FrameLayout.LayoutParams(px(ICON), px(ICON), Gravity.CENTER))
        }
        dragOrPress(frame, glow)
        frame.setOnClickListener {
            Buzz.tick(context)
            action()
        }
        frame.layoutParams = LinearLayout.LayoutParams(cell, cell)
        return frame
    }

    /** Set by the bubble's owner: a drag that starts on any control moves the bubble, as one on the bubble does. */
    var onDrag: (dx: Float, dy: Float, first: Boolean) -> Unit = { _, _, _ -> }
    var onDragEnd: () -> Unit = {}
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    /**
     * Under the finger: [glow] lit and a small shrink. A finger that moves past the touch slop drags the bubble instead,
     * and then lets go with no click.
     */
    private fun dragOrPress(view: View, glow: GradientDrawable?) {
        var downX = 0f
        var downY = 0f
        var dragging = false
        fun release(v: View) {
            glow?.setColor(CIRCLE)
            v.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(OvershootInterpolator(2f)).start()
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    glow?.setColor(PRESSED)
                    v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(70).start()
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && dx * dx + dy * dy > slop * slop) {
                        dragging = true
                        v.isPressed = false
                        v.cancelLongPress()
                        release(v)
                        onDrag(dx, dy, true)
                    } else if (dragging) onDrag(dx, dy, false)
                    dragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    release(v)
                    if (dragging) {
                        dragging = false
                        v.isPressed = false
                        onDragEnd()
                        true // a drag is not a click
                    } else false
                }
                else -> dragging
            }
        }
    }

    private fun add(view: View, atX: Int = -10_000, atY: Int = 0, touchable: Boolean = true) {
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                (if (touchable) 0 else LayoutParams.FLAG_NOT_TOUCHABLE),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0 // our own fades only: the system's window animation flashed over them
            fitInsetsTypes = 0 // screen pixels, as the bubble's window
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            x = atX // off screen until placed, unless given
            y = atY
        }
        if (runCatching { windowManager.addView(view, params) }.isFailure) return
        view.alpha = 0f
        view.scaleX = 0.9f
        view.scaleY = 0.9f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(110).withLayer()
            .setInterpolator(DecelerateInterpolator()).start()
    }

    /** Centres [capsule] on the circle's vertical line, just above or below it, kept on screen. */
    private fun place(capsule: View, bubble: Rect, above: Boolean, opacity: Float) {
        capsule.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = capsule.measuredWidth
        val h = capsule.measuredHeight
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val sh = px(SHADOW)
        val x = (bubble.centerX() - w / 2).coerceIn(px(4f) - sh, screenW - w - px(4f) + sh)
        val y = if (above) bubble.top - px(GAP) - h + sh else bubble.bottom + px(GAP) - sh
        val p = capsule.layoutParams as? LayoutParams ?: return
        if (p.x == x && p.y == y && p.alpha == opacity) return
        p.x = x
        p.y = y
        p.alpha = opacity // as see-through as the bubble
        runCatching { windowManager.updateViewLayout(capsule, p) }
    }

    private fun vanish(view: View) {
        view.animate().cancel()
        view.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(FADE_OUT_MS)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).withLayer()
            .withEndAction { removeBlank(view) }.start()
    }

    /**
     * Removes [view]'s window once a blank frame of it is on screen: removed straight after a fade, the system showed
     * its last full frame for one frame, a blink.
     */
    private fun removeBlank(view: View) {
        view.visibility = View.INVISIBLE
        view.postDelayed({ runCatching { windowManager.removeView(view) } }, 48)
    }

    private companion object {
        const val BUTTON = 48f
        const val FADE_OUT_MS = 100L
        const val PAD = 0f // no ring round the buttons: each one is a full circle, edge to edge in its capsule
        const val SHADOW = 10f // room for the capsule's shadow
        const val ICON = 22f // every control's glyph, the device's 2 dp less as its glyphs fill their box
        const val GAP = 4f // between the bubble and each capsule
        // Set apart from the bubble: the theme's dark ink, the bubble's lime for the glyphs, a green under the finger.
        // From the theme (Palette.current): the buttons' shade of the disc for the capsule, the mark for the glyphs.
        private val theme get() = io.github.kabrapratik28.thumbfree.core.session.Palette.current
        val SURFACE get() = theme.buttons
        val CIRCLE = Color.TRANSPARENT // a button at rest shows only its capsule
        val PRESSED get() = theme.buttonsPressed
        val INK get() = theme.glyph
        val LIME get() = theme.glyph
        val DIM get() = (theme.glyph and 0x00FFFFFF) or (170 shl 24)
        val DIM_OFF get() = (theme.glyph and 0x00FFFFFF) or (100 shl 24)
        val ACCENT get() = theme.accent // the bubble's disc
    }
}
