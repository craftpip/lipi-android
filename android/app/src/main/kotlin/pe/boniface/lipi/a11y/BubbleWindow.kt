package pe.boniface.lipi.a11y

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
import android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
import android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
import android.view.WindowManager.LayoutParams.WRAP_CONTENT
import pe.boniface.lipi.core.session.BubblePlacement
import pe.boniface.lipi.core.session.BubbleStyle
import pe.boniface.lipi.core.session.BubbleUi
import pe.boniface.lipi.core.session.ChipAction
import pe.boniface.lipi.core.session.Grey
import pe.boniface.lipi.core.session.PreviewPlace
import pe.boniface.lipi.core.session.PreviewPlacement
import pe.boniface.lipi.core.session.PreviewUi

/**
 * The bubble's overlay window; [windowManager] must be the accessibility service's. The window never takes focus, so
 * the field being dictated into keeps its keyboard. Main thread only.
 */
class BubbleWindow(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onTouch: (MotionEvent) -> Boolean,
    private val onChip: (ChipAction) -> Unit,
) {
    val params = WindowManager.LayoutParams(
        WRAP_CONTENT, WRAP_CONTENT, TYPE_ACCESSIBILITY_OVERLAY,
        FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCH_MODAL or FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        windowAnimations = 0 // the bubble's own fades only: the system's window animation flashed over them
        // x, y are screen pixels, like BubblePlacement's: no status bar, navigation bar or cutout inset shifts them.
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // A chip or the not-ready panel widens the window toward the middle of the screen, which moves its left edge: the
        // system would slide the whole window there, bubble and all, from where it was. The bubble stays put instead, and
        // the panel comes in place. (Android 13 has no public way to ask this.)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setCanPlayMoveAnimation(false)
    }

    private val view = BubbleView(context, onChip).apply {
        greyMotion = false // its grey look stays still in other apps: no redraw frame by frame
        setOnTouchListener { _, event ->
            if (!shown) return@setOnTouchListener true // an event queued before hide() must not re-arm the guard
            // A tap anywhere else puts the not-ready panel away; only its window asks for such touches.
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                if (panel) onChip(ChipAction.DISMISS)
                return@setOnTouchListener true
            }
            touching = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            if (event.actionMasked == MotionEvent.ACTION_DOWN) { press(true); Buzz.tick(context) } else if (!touching) press(false)
            onTouch(event)
        }
        // The panel coming or going changes the window's size: placed again from its spot (see
        // place), so the circle stays where it was.
        addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                this@BubbleWindow.handler.post { spot?.let { (x, y) -> put(x, y) } }
            }
        }
    }
    private val cancelPx = (48 * context.resources.displayMetrics.density).toInt()
    private val cancel = Satellite(windowManager, view.takeCancel(::cancelWanted))
    private val messageView = view.takeMessage(::messageWanted)
    private val message = Satellite(windowManager, messageView)

    /** The open touchpad beside the circle (screen pixels): the X and the messages go above it. */
    var pad: Rect? = null
        set(value) {
            if (field == value) return
            field = value
            placeSides()
        }

    private fun cancelWanted(want: Boolean) {
        cancel.want(want)
        placeSides()
    }

    private fun messageWanted(want: Boolean) {
        message.want(want)
        placeSides()
    }

    /**
     * The X beside the circle, toward the middle of the screen, then the message; a message too wide for the room there
     * goes above the circle, or below it at the screen's top. The circle never moves for them.
     */
    private fun placeSides() {
        val (x, y) = spot ?: return
        if (!shown || !(cancel.wanted || message.wanted)) return
        val size = view.sizePx
        val middleX = x + size / 2
        val middleY = y + size / 2
        val pad = pad
        val level = if (pad == null) middleY else pad.top - cancelPx / 2 // the middle of the X and of a message
        cancel.place(if (view.mirrored) x - cancelPx else x + size, level - cancelPx / 2, cancelPx, cancelPx, middleX, middleY)
        if (!message.wanted) return
        val screen = windowManager.currentWindowMetrics.bounds.width()
        messageView.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(screen, android.view.View.MeasureSpec.AT_MOST),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
        )
        val width = messageView.measuredWidth
        val height = messageView.measuredHeight
        val past = if (cancel.wanted) cancelPx else 0
        val left = if (view.mirrored) x - past - width else x + size + past
        val fits = left >= 0 && left + width <= screen
        val gap = (8 * context.resources.displayMetrics.density).toInt()
        val top = when {
            fits || pad != null -> level - height / 2
            y - height - gap >= 0 -> y - height - gap
            else -> y + size + gap
        }
        message.place(left.coerceIn(0, maxOf(0, screen - width)), top, width, height, middleX, middleY)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val dismiss = Runnable { onChip(ChipAction.DISMISS) }

    /** The live preview panel's window, by the circle while a take shows words (showPreview). */
    val preview = PreviewPanel(context, windowManager)
    private var topUnsafe = false // this take's top strip would cover the cursor's line: it shows by the bubble

    /** False while hidden, and once a relayout or a remove found that the system had dropped the window. */
    var shown = false
        private set

    /** Posted to main when a relayout or a remove finds the window dropped: a finger on it never sends its UP. */
    var onDropped: () -> Unit = {}
    private var touching = false
    private var panel = false // the not-ready panel shows
    private var spot: Pair<Int, Int>? = null // the circle's top-left as last placed

    /**
     * Adds the window with the circle's top-left corner at [x], [y] (screen pixels), or moves it there when it already
     * shows. While a finger is on the bubble a showing window stays put: the service re-reports focus on every window
     * event, including this window's own moves, and placing it then would pull the bubble from under a drag or a hold.
     * Drags use [move].
     */
    fun show(x: Int, y: Int): Boolean {
        // Marked shown, yet the system took the window (while the phone slept, say): add it again, never trust the mark.
        if (shown && dropped) {
            Log.w("Lipi", "bubble window gone while shown, adding it again")
            shown = false
            touching = false
        }
        if (shown) {
            if (!touching) move(x, y)
            if (shown) return true // a move that found the window gone falls through and adds it again
        }
        place(x, y)
        view.visibility = android.view.View.VISIBLE
        // Still fading out: it turns round and comes back from where the fade is, never a flicker. A window the system
        // dropped meanwhile fails the update and is added again below: swallowing that failure left the bubble marked
        // shown with no window, gone until the service restarted.
        val turnedRound = view.isAttachedToWindow && try {
            view.animate().cancel()
            windowManager.updateViewLayout(view, params)
            true
        } catch (e: IllegalArgumentException) {
            Log.w("Lipi", "bubble window gone mid-fade, adding it again")
            runCatching { windowManager.removeViewImmediate(view) }
            false
        }
        if (!turnedRound) {
            try {
                windowManager.addView(view, params)
            } catch (e: RuntimeException) {
                // BadTokenException while the service is not connected, for example. The caller tries again later.
                Log.w("Lipi", "bubble addView failed", e)
                return false
            }
            if (animate()) {
                view.alpha = 0f
                view.scaleX = 0.85f
                view.scaleY = 0.85f
            }
        }
        shown = true
        if (animate()) view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        else { view.alpha = 1f; view.scaleX = 1f; view.scaleY = 1f }
        placeSides()
        return true
    }

    /** Whether the system's animator scale allows our fades (Settings > Remove animations turns them off). */
    private fun animate() = android.animation.ValueAnimator.areAnimatorsEnabled()

    /** The window is really on screen: [shown] says Lipi put it there, this that the system still has it. */
    val attached: Boolean get() = !dropped

    /** The system detached the window while it was meant to show. Set by the view's own detach, so it can't go stale. */
    private var dropped = false

    init {
        view.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { dropped = false }
            override fun onViewDetachedFromWindow(v: android.view.View) { if (shown) dropped = true }
        })
    }

    /** The icon of the computer takes go to, on the bubble; null for the phone. */
    val discPx: Int get() = view.discPx

    fun targetIcon(icon: Int?) {
        view.targetIcon = icon
    }

    private var gliding: android.animation.ValueAnimator? = null

    /** Moves the circle to [x], [y] over a moment instead of at once; [onStep] runs after each step, for what rides along. */
    fun glide(x: Int, y: Int, onStep: () -> Unit) {
        val (fromX, fromY) = spot ?: return
        gliding?.cancel()
        if (!shown || !animate() || (fromX == x && fromY == y)) return put(x, y)
        gliding = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLIDE_MS
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                if (!shown) return@addUpdateListener cancel()
                val part = it.animatedValue as Float
                put((fromX + (x - fromX) * part).toInt(), (fromY + (y - fromY) * part).toInt())
                onStep()
            }
            start()
        }
    }

    /** Whether it turns faint while [tucked]: the mini bubble does, the mega one keeps its look. */
    var faint: Boolean by view::faint

    /** Hidden half behind the screen's edge: [faint], and a drag that starts there is the bubble's, not the Back gesture. */
    var tucked: Boolean
        get() = view.tucked
        set(value) {
            if (view.tucked == value) return
            view.tucked = value
            view.systemGestureExclusionRects = if (value) listOf(Rect(0, 0, sizePx, sizePx)) else emptyList()
        }

    /** Puts the circle at [x], [y] at once: a drag, or a new placement, ends a [glide]. */
    fun move(x: Int, y: Int) {
        gliding?.cancel()
        put(x, y)
    }

    private fun put(x: Int, y: Int) {
        if (place(x, y)) relayout() // a repeated focus report places it on the same spot
        placeSides()
    }

    fun hide(now: Boolean = false) {
        preview.hide() // the panel goes with the bubble
        cancel.remove()
        message.remove()
        if (!shown) return
        shown = false
        touching = false // a removed window may never see the touch's UP or CANCEL
        val remove: () -> Unit = {
            try {
                windowManager.removeView(view)
            } catch (e: IllegalArgumentException) {
                // The system dropped the window already; it is hidden either way.
                Log.w("Lipi", "bubble removeView failed", e)
                handler.post { onDropped() }
            }
        }
        // A window the system already dropped has nothing to fade: removing it now reports the drop.
        if (now || !animate() || !view.isAttachedToWindow) return remove()
        // A short fade and shrink, then the window goes, unless show() brought it back meanwhile.
        view.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setDuration(140)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction {
                if (shown || !view.isAttachedToWindow) return@withEndAction
                // A blank frame first: removed straight after the fade, the system showed its last full frame, a blink.
                view.visibility = android.view.View.INVISIBLE
                view.postDelayed({ if (!shown && view.isAttachedToWindow) remove() }, 48)
            }.start()
    }

    /**
     * The service is gone: stops the chip's dismissal timer, so it can never dismiss a later window's chip, and removes
     * the window.
     */
    fun dispose() {
        handler.removeCallbacks(dismiss)
        hide(now = true)
    }

    /**
     * A chip's dismissal timer keeps running while the window is hidden, and the next render cancels it. The not-ready
     * panel has no timer: what it says is how to get dictation working, so it stays until Open, a tap outside it (the
     * window watches outside touches only while it shows) or a second tap on the bubble. Its DISMISS goes to its owner,
     * AndroidPorts, since the panel is no take's.
     */
    fun render(ui: BubbleUi) {
        handler.removeCallbacks(dismiss)
        view.render(ui)
        if (ui is BubbleUi.Chip) handler.postDelayed(dismiss, chipMs(ui.actions))
        panel = ui is BubbleUi.NotReady
        val flags = if (panel) params.flags or FLAG_WATCH_OUTSIDE_TOUCH else params.flags and FLAG_WATCH_OUTSIDE_TOUCH.inv()
        if (flags != params.flags) {
            params.flags = flags
            relayout()
        }
    }

    /** The circle's touch target side in pixels, for the current [style]. */
    val sizePx: Int get() = view.sizePx

    /** An earlier take is still worked out while another listens (BubbleView.waiting). */
    var waiting: Boolean
        get() = view.waiting
        set(value) {
            view.waiting = value
        }

    /** The bubble's grey look while it can't listen yet (BubbleView.grey); null once it can. */
    var grey: Grey?
        get() = view.grey
        set(value) {
            view.grey = value
        }

    val style: BubbleStyle get() = view.style

    /** Draws the bubble at [style]'s size and idle opacity. The caller places it again: its spot depends on the size. */
    fun restyle(
        style: BubbleStyle, look: pe.boniface.lipi.core.session.VoiceLook,
        colors: pe.boniface.lipi.core.session.Palette, outlined: Boolean = false,
    ) {
        pe.boniface.lipi.core.session.Palette.outlined = outlined
        view.outlined = outlined
        view.style = style
        view.voiceLook = look
        view.colors = colors
        pe.boniface.lipi.core.session.Palette.current = colors
    }

    /**
     * Live preview: shows [ui] in the panel [where] the owner chose, in [area] (screen pixels less the bars and
     * cutout), above a keyboard whose top is [imeTop] and clear of the text cursor's [line]: in a strip at the top of
     * the screen (PreviewPlacement.top), or above or below the circle (PreviewPlacement.place). A top strip that would
     * not fit, or would cover the cursor's line or the bubble, gives way to the bubble's spot for the rest of the take;
     * with no safe spot the panel hides. Beside the bubble, its top is in line with the [toolbar]'s under the bubble
     * when that shows, as far from it as from the X above. Hidden for Hidden, and while the bubble is hidden.
     */
    fun showPreview(ui: PreviewUi, area: BubblePlacement.Box, imeTop: Int?, line: BubblePlacement.Box?, where: PreviewPlace, toolbar: Rect? = null) {
        val spot = spot
        if (ui == PreviewUi.Hidden || !shown || spot == null) return hidePreview()
        val margin = (8 * context.resources.displayMetrics.density).toInt()
        val circle = BubblePlacement.Box(spot.first, spot.second, spot.first + sizePx, spot.second + sizePx)
        if (where == PreviewPlace.SIDE) {
            // Beside the circle, toward the middle of the screen (above and below it are buttons), and under the X, which
            // opens level with the circle: its 48 dp target is centred on it. The same spot before the X shows.
            val left = circle.left + sizePx / 2 > (area.left + area.right) / 2
            val middle = circle.top + sizePx / 2
            val density = context.resources.displayMetrics.density
            val gap = toolbar?.let { it.top - middle - (18 * density).toInt() } // from the X's disc, 36 dp across
            // Its near edge as far from the toolbar as its top is from the X; with no toolbar, in line with the X's disc,
            // which is drawn 6 dp inside its target.
            val near = when {
                toolbar != null && gap != null && gap > 0 -> if (left) toolbar.left - gap else toolbar.right + gap
                left -> circle.left - (6 * density).toInt()
                else -> circle.right + (6 * density).toInt()
            }
            val room = if (left) near - area.left - margin else area.right - near - margin
            val width = minOf(preview.widthFor(style, area.right - area.left), room)
            if (width > 0) {
                val x = if (left) near - width else near
                val bottom = minOf(area.bottom, imeTop ?: area.bottom)
                val half = (24 * density).toInt()
                val height = preview.render(ui, style, width, maxHeight = bottom - middle - half)
                val y = toolbar?.let { PreviewPlacement.levelWith(it.top, height, middle + half, bottom) }
                    ?: PreviewPlacement.underX(height, middle - half, middle + half, area.top, bottom)
                    ?: return preview.hide() // no room off the X
                return preview.show(x, y, width, from = circle)
            }
        }
        if (where == PreviewPlace.TOP && !topUnsafe) {
            val width = area.right - area.left - 2 * margin
            val height = preview.render(ui, style, width)
            // The bubble with its X and chips, which open beside the circle: the whole band across the screen it spans.
            val band = BubblePlacement.Box(area.left, circle.top, area.right, circle.top + maxOf(sizePx, view.height))
            val at = PreviewPlacement.top(width, height, area, line, band, sidePx = margin, gapPx = margin / 2, marginPx = margin)
            if (at != null) return preview.show(at.first, at.second, width, from = circle)
            topUnsafe = true
        }
        val width = preview.widthFor(style, area.right - area.left)
        val height = preview.render(ui, style, width)
        val at = PreviewPlacement.place(circle, width, height, area, imeTop, line, gapPx = margin, marginPx = margin)
            ?: return preview.hide() // nowhere safe from the cursor's line: no panel until there is
        preview.show(at.first, at.second, width, from = circle)
    }

    /** The circle as placed, in screen pixels (left, top, right, bottom), or null while hidden. For tests. */
    internal fun circle(): IntArray? = spot?.takeIf { shown }?.let { (x, y) -> intArrayOf(x, y, x + sizePx, y + sizePx) }

    /** Hides the live preview panel; the next take tries its chosen place again. */
    fun hidePreview() {
        topUnsafe = false
        preview.hide()
    }

    fun keepScreenOn(on: Boolean) {
        val flags = if (on) params.flags or FLAG_KEEP_SCREEN_ON else params.flags and FLAG_KEEP_SCREEN_ON.inv()
        if (flags == params.flags) return // called on every render; only a change needs a relayout
        params.flags = flags
        relayout()
    }

    fun haptic(feedbackConstant: Int) {
        if (feedbackConstant == android.view.HapticFeedbackConstants.CONFIRM || feedbackConstant == android.view.HapticFeedbackConstants.CLOCK_TICK)
            Buzz.click(context) else Buzz.tick(context)
    }

    /**
     * The circle's touch target in screen pixels, not the X button or chip beside it. Null while the bubble is not
     * showing, and until the first layout pass after [show].
     */
    fun boundsOnScreen(): Rect? = if (shown) view.circleOnScreen() else null

    /** The X button in screen pixels. Null while it or the bubble is hidden, and until the first layout pass after [show]. */
    fun cancelBoundsOnScreen(): Rect? = if (shown && cancel.shown) view.cancelOnScreen() else null

    private fun relayout() {
        if (!shown) return
        try {
            windowManager.updateViewLayout(view, params)
        } catch (e: IllegalArgumentException) {
            // The system dropped the window while the service stayed connected: hidden, so the next show adds it again.
            Log.w("Lipi", "bubble updateViewLayout failed", e)
            shown = false
            touching = false
            cancel.remove()
            message.remove()
            handler.post { onDropped() }
        }
    }

    /**
     * Points [params] at the circle's top-left corner [x], [y]; false when nothing changed. In the right half of the
     * screen the window hangs from the right edge and the view mirrors, so the X button and chip open to the left of
     * the circle. The not-ready panel opens beside the circle toward the middle when there is room for it and 12 dp more,
     * else above the circle, or below it when the panel would reach within 12 dp of the screen's top, kept 12 dp from the
     * screen's edges. The X and the messages have windows of their own (placeSides).
     */
    private fun place(x: Int, y: Int): Boolean {
        spot = x to y
        // ponytail: one binder call per move on API 33 (insets load lazily from 34); cache the width if drags stutter there
        val screenWidth = windowManager.currentWindowMetrics.bounds.width()
        val right = BubblePlacement.snapSide(x + view.sizePx / 2, screenWidth) == BubblePlacement.Side.RIGHT
        val edge = (12 * context.resources.displayMetrics.density).toInt()
        val outer = if (right) screenWidth - x - view.sizePx else x // the circle's distance from its own screen edge
        val panel = view.panelWidth
        val gap = (8 * context.resources.displayMetrics.density).toInt()
        view.mirrored = right
        view.panelInset = maxOf(0, edge - outer)
        view.panelPlace = when {
            panel == 0 || (if (right) x else screenWidth - x - view.sizePx) >= panel + edge + gap -> BubbleView.PanelPlace.BESIDE
            y - view.panelHeight - gap < edge -> BubbleView.PanelPlace.BELOW // above, it would leave the screen's top
            else -> BubbleView.PanelPlace.ABOVE
        }
        val gravity = Gravity.TOP or if (right) Gravity.END else Gravity.START
        val far = if (panel > 0) edge else 0 // the panel keeps 12 dp from the far edge too
        val offset = outer.coerceAtMost(screenWidth - maxOf(view.width, view.sizePx) - far)
        val top = y - view.circleTop
        if (gravity == params.gravity && offset == params.x && top == params.y) return false
        params.gravity = gravity
        params.x = offset
        params.y = top
        return true
    }

    private companion object {
        const val GLIDE_MS = 200L
    }

    private fun chipMs(actions: List<ChipAction>): Long = when {
        ChipAction.COPY in actions || ChipAction.INSERT_HERE in actions -> 300_000
        ChipAction.RETRY in actions -> 8_000
        ChipAction.UNDO in actions -> 5_000
        else -> 1_500
    }
}
