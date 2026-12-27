package pe.boniface.lipi.a11y

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.util.TypedValue
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import pe.boniface.lipi.R

/**
 * The bubble's controls while it is active, on one rail through the circle's centre: above it a capsule with the
 * touchpad's button (for a computer that takes one), the target's icon (a tap switches) and Backspace, below it a capsule with Write (infinite mode only) and Enter. Two overlay windows of the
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
    private var pad: View? = null
    private var shownTargets: List<Target> = emptyList()
    private var shownCurrent: String? = null
    private var builtIn: pe.boniface.lipi.core.session.Palette? = null // the theme the capsules wear
    private var builtOutline = false

    /** How far below the circle the lower capsule reaches, for the bubble to keep clear of the keyboard. */
    val belowPx: Int get() = px(GAP + 2 * PAD) + 2 * cell - cell / 5

    /** How far above the circle the upper capsule reaches while it has the touchpad's button. */
    val abovePx: Int get() = px(GAP + 2 * PAD) + 3 * cell - 2 * (cell / 5)

    /** The lower capsule as drawn and placed (screen pixels); null while the controls are hidden. */
    val lower: Rect? get() = bottom?.let {
        val p = it.layoutParams as? LayoutParams ?: return@let null
        val sh = px(SHADOW) // the window's margin round the capsule
        Rect(p.x + sh, p.y + sh, p.x + it.measuredWidth - sh, p.y + it.measuredHeight - sh)
    }

    /** One button cell: the capsules are exactly as wide as the bubble's circle. */
    private var cell = px(BUTTON)

    /**
     * Shows the controls on [bubble] (the circle, screen pixels), or moves them there. [targets] fill the switch
     * (none: no switch), [current] lit; Write is lit only [withWrite]. [touchpad]: its button, lit while it is open; null for none.
     */
    fun show(
        bubble: Rect, disc: Int, opacity: Float, targets: List<Target>, current: String, withWrite: Boolean,
        onTarget: (String) -> Unit, onBackspace: (held: Boolean) -> Unit, onWrite: () -> Unit, onEnter: () -> Unit,
        touchpad: Boolean? = null, onTouchpad: () -> Unit = {},
    ) {
        val fit = disc - 2 * px(PAD) // the capsules as wide as the bubble's visible disc, each button as tall
        val theme = pe.boniface.lipi.core.session.Palette.current
        val outline = pe.boniface.lipi.core.session.Palette.outlined
        if ((fit > 0 && fit != cell) || theme != builtIn || outline != builtOutline) {
            builtOutline = outline
            // A new bubble size or theme: build the capsules again, at its width and in its colours.
            builtIn = theme
            listOfNotNull(top, bottom, flash).forEach { runCatching { windowManager.removeView(it) } }
            top = null; bottom = null; switch = null; write = null; pad = null; flash = null
            shownTargets = emptyList(); shownCurrent = null
            if (fit > 0) cell = fit
        }
        val upper = top ?: capsule().also { capsule ->
            pad = icon(R.drawable.ic_ctl_touchpad, context.getString(R.string.touchpad_open), onTouchpad).also { button ->
                // Room round the glyph for the disc that shows it is open.
                (button as FrameLayout).getChildAt(0).apply {
                    val room = px(7f)
                    setPadding(room, room, room, room)
                    layoutParams = FrameLayout.LayoutParams(px(ICON - 2) + 2 * room, px(ICON - 2) + 2 * room, Gravity.CENTER)
                }
                capsule.addView(button)
            }
            // A button cell like the others: the same size, so both capsules space alike.
            switch = FrameLayout(context)
            capsule.addView(switch, LinearLayout.LayoutParams(cell, cell))
            // A tap deletes a word; a hold goes on deleting until the finger lifts or drags the bubble.
            capsule.addView(icon(R.drawable.ic_ctl_backspace, "Delete word") { onBackspace(false) }.apply {
                val again = object : Runnable {
                    override fun run() {
                        if (!isPressed || !isAttachedToWindow) return
                        onBackspace(true)
                        postDelayed(this, REPEAT_MS)
                    }
                }
                setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    removeCallbacks(again)
                    again.run()
                    true
                }
            })
            add(capsule)
            top = capsule
        }
        if (targets != shownTargets || current != shownCurrent) fillSwitch(targets, current, onTarget)
        switch?.visibility = if (targets.size > 1) View.VISIBLE else View.GONE
        pad?.let { button ->
            button.visibility = if (touchpad == null) View.GONE else View.VISIBLE
            if (button.tag != touchpad) { // open: the button is lit, the other way round
                button.tag = touchpad
                val lit = touchpad == true
                ((button as FrameLayout).getChildAt(0) as ImageView).apply {
                    drawable.setTint(if (lit) SURFACE else INK)
                    background = if (lit) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(LIME) } else null
                }
            }
        }

        val lower = bottom ?: capsule().also { capsule ->
            write = icon(R.drawable.ic_ctl_write, "Write", onWrite)
            capsule.addView(write)
            // A tap is Enter; a hold does nothing (volume down is the Enter that records while held).
            capsule.addView(icon(R.drawable.ic_ctl_enter, "Enter", onEnter).apply { setOnLongClickListener { true } })
            add(capsule)
            bottom = capsule
        }
        // Write keeps its place, dimmed while there is nothing to write: the capsule never changes size.
        write?.let { button ->
            val to = if (withWrite) 1f else OFF
            if (button.tag != to) {
                button.tag = to
                (button as FrameLayout).getChildAt(0).animate().alpha(to).setDuration(180).start()
            }
        }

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
        fade?.cancel()
        listOfNotNull(top, bottom).forEach(::goIn)
        flash?.let(::vanish)
        flash = null
        top = null
        bottom = null
        switch = null
        write = null
        pad = null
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
            face.scaleX = 0.6f * glyphScale
            face.scaleY = 0.6f * glyphScale
            face.animate().alpha(1f).scaleX(glyphScale).scaleY(glyphScale).setDuration(180).setInterpolator(OvershootInterpolator(2f)).start()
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
            typeface = figtree(context, 600)
            // In the buttons' colours, so it reads in every theme; "PC is not available" a little dimmer.
            setTextColor(if (online) LIME else DIM)
            setPadding(px(14f), px(8f), px(14f), px(8f))
            background = GradientDrawable().apply { dressAsLabel(theme, pe.boniface.lipi.core.session.Palette.outlined, density) }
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
            if (pe.boniface.lipi.core.session.Palette.outlined) setStroke(px(1f).coerceAtLeast(1), theme.edge)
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

    private fun add(view: View, atX: Int = OFF_SCREEN, atY: Int = 0, touchable: Boolean = true) {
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
        if (touchable) { // a capsule comes out of the bubble: it grows from the circle's centre (place sets the pivot)
            view.scaleX = 0f
            view.scaleY = 0f
            view.animate().scaleX(1f).scaleY(1f).setDuration(OPEN_MS).setInterpolator(OvershootInterpolator(0.9f)).start()
        } else {
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(110).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    /**
     * Centres [capsule] on the circle's vertical line, just above or below it, kept on screen. A circle past the
     * screen's side takes it along, and its glyphs slide into the part that shows, smaller, with room round them there.
     */
    private fun place(capsule: View, bubble: Rect, above: Boolean, opacity: Float) {
        capsule.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = capsule.measuredWidth
        val h = capsule.measuredHeight
        val screenW = windowManager.currentWindowMetrics.bounds.width()
        val sh = px(SHADOW)
        val pastLeft = maxOf(0, -bubble.left)
        val pastRight = maxOf(0, bubble.right - screenW)
        val x = (bubble.centerX() - w / 2).coerceIn(px(4f) - sh - pastLeft, screenW - w - px(4f) + sh + pastRight)
        // Half the circle away: a quarter of a button, the middle of the half that shows.
        val past = (pastLeft - pastRight).toFloat().div(maxOf(bubble.width() / 2, 1)).coerceIn(-1f, 1f)
        val slide = past * cell / 4
        glyphScale = 1f - (1f - TUCKED_GLYPH) * kotlin.math.abs(past)
        for (button in (capsule as ViewGroup).children) for (glyph in (button as ViewGroup).children) {
            if (glyph.translationX == slide) continue // its size too: the switch's own pop goes on undisturbed
            glyph.translationX = slide
            glyph.scaleX = glyphScale
            glyph.scaleY = glyphScale
        }
        // A drag that starts on it there is the bubble's, not the Back gesture.
        capsule.systemGestureExclusionRects = if (slide == 0f) emptyList() else listOf(Rect(0, 0, w, h))
        val y = if (above) bubble.top - px(GAP) - h + sh else bubble.bottom + px(GAP) - sh
        val p = capsule.layoutParams as? LayoutParams ?: return
        capsule.pivotX = (bubble.centerX() - x).toFloat()
        capsule.pivotY = (bubble.centerY() - y).toFloat()
        val placed = p.x > OFF_SCREEN
        if (!placed) p.alpha = opacity
        else fadeTo(opacity)
        if (p.x == x && p.y == y) return
        p.x = x
        p.y = y
        runCatching { windowManager.updateViewLayout(capsule, p) }
    }

    private var glyphScale = 1f // the glyphs' size now: smaller behind the screen's edge

    private var fade: android.animation.ValueAnimator? = null
    private var fadingTo = -1f

    /** Both capsules turn as see-through as the bubble ([opacity]), together and over a moment. */
    private fun fadeTo(opacity: Float) {
        if (fadingTo == opacity && fade?.isRunning == true) return
        val capsules = listOfNotNull(top, bottom).filter { (it.layoutParams as? LayoutParams)?.run { x > OFF_SCREEN && alpha != opacity } == true }
        if (capsules.isEmpty()) return
        fade?.cancel()
        fadingTo = opacity
        val from = (capsules.first().layoutParams as LayoutParams).alpha
        fade = android.animation.ValueAnimator.ofFloat(from, opacity).apply {
            duration = 200
            addUpdateListener { animator ->
                for (capsule in capsules) {
                    val p = capsule.layoutParams as? LayoutParams ?: continue
                    p.alpha = animator.animatedValue as Float
                    if (capsule.isAttachedToWindow) runCatching { windowManager.updateViewLayout(capsule, p) }
                }
            }
            start()
        }
    }

    /** A capsule goes back into the bubble, the way it came out. */
    private fun goIn(capsule: View) {
        capsule.animate().cancel()
        capsule.animate().scaleX(0f).scaleY(0f).setDuration(CLOSE_MS)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
            .withEndAction { removeBlank(capsule) }.start()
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

    companion object {
        /** How long the buttons take to go back into the bubble. */
        const val CLOSE_MS = 160L
        private const val BUTTON = 48f
        private const val OFF = 0.35f // a button with nothing to do now
        private const val OFF_SCREEN = -10_000 // where a capsule is until it is first placed
        private const val FADE_OUT_MS = 100L
        private const val OPEN_MS = 260L
        private const val REPEAT_MS = 150L // between words while Delete is held
        private const val PAD = 0f // no ring round the buttons: each one is a full circle, edge to edge in its capsule
        private const val SHADOW = 10f // room for the capsule's shadow
        private const val ICON = 22f // every control's glyph, the device's 2 dp less as its glyphs fill their box
        private const val TUCKED_GLYPH = 0.72f // a glyph's size half behind the screen's edge, to its usual one
        private const val GAP = 4f // between the bubble and each capsule
        // Set apart from the bubble: the theme's dark ink, the bubble's lime for the glyphs, a green under the finger.
        // From the theme (Palette.current): the buttons' shade of the disc for the capsule, the mark for the glyphs.
        private val theme get() = pe.boniface.lipi.core.session.Palette.current
        private val SURFACE get() = theme.buttons
        private val CIRCLE = Color.TRANSPARENT // a button at rest shows only its capsule
        private val PRESSED get() = theme.buttonsPressed
        private val INK get() = theme.glyph
        private val LIME get() = theme.glyph
        private val DIM get() = (theme.glyph and 0x00FFFFFF) or (170 shl 24)
        private val DIM_OFF get() = (theme.glyph and 0x00FFFFFF) or (100 shl 24)
        private val ACCENT get() = theme.accent // the bubble's disc
    }
}
