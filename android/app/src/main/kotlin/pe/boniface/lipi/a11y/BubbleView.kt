package pe.boniface.lipi.a11y

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import pe.boniface.lipi.R
import pe.boniface.lipi.core.session.BubbleStyle
import pe.boniface.lipi.core.session.BubbleUi
import pe.boniface.lipi.core.session.ChipAction
import pe.boniface.lipi.core.session.Grey
import pe.boniface.lipi.core.session.SpeechWait
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.roundToInt

/**
 * Draws the bubble (circle, level ring, spinner) and an optional chip with message and action buttons; before the speech
 * model is usable, the chip is the panel that says why (BubbleUi.NotReady), with Open. A bubble that can't listen yet is
 * grey ([grey]), with a ring for how far and a badge for why, since a yellow bubble always listens. The listening ring
 * and the stop mark fade in and out (220 ms and 180 ms) and the panel comes and goes with a short fade, none of it with
 * the phone's animations off; the circle's size and place never change.
 */
class BubbleView(context: Context, private val onChip: (ChipAction) -> Unit) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density

    /** The circle's touch target, at the view's top left, or its top right when [mirrored]: the art, never under 48 dp. */
    var sizePx = 0
        private set

    private var center = 0f

    /**
     * The icon of the computer takes go to (a drawable), drawn in the art's ink on its disc in place of the art's mark;
     * null for the phone, which shows the art as it is.
     */
    var targetIcon: Int? = null
        set(value) {
            if (field == value) return
            field = value
            iconArt = value?.let { context.getDrawable(it)?.mutate()?.apply { setTint(ICON_INK) } }
            invalidate()
        }
    private var iconArt: android.graphics.drawable.Drawable? = null
    private val iconDisc = Paint(Paint.ANTI_ALIAS_FLAG)
    private var radius = 0f // the disc of the bubble art (drawable/bubble_idle.xml)
    private val ringBox = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp; color = LINE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3 * dp; strokeCap = Paint.Cap.ROUND
    }
    private val ink = context.getColor(R.color.brand_mark)
    private val idleArt = art(R.drawable.bubble_idle)
    private val recordingArt = art(R.drawable.bubble_recording) // the idle art plus the red listening ring
    private val stopArt = art(R.drawable.bubble_stop)
    private var ui: BubbleUi = BubbleUi.Idle

    // The grey look: the production art with its colours taken out and lifted toward a light grey, the ring around it and
    // the badge on it.
    private val greyArt = art(R.drawable.bubble_idle).mutate().apply { colorFilter = GREYED }
    private val badges = Grey.Badge.entries.associateWith {
        art(
            when (it) {
                Grey.Badge.DOWNLOAD, Grey.Badge.NOT_STARTED -> R.drawable.badge_download
                Grey.Badge.WIFI, Grey.Badge.CONNECTION -> R.drawable.badge_wifi
                Grey.Badge.RETRYING -> R.drawable.badge_pause
                Grey.Badge.STOPPED, Grey.Badge.LOAD_FAILED -> R.drawable.badge_stopped
                Grey.Badge.MIC_OFF -> R.drawable.badge_mic_off
            },
        ).mutate() // tinted here only
    }
    private val greyRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val greyRingBox = RectF()
    private var greyRingRadius = 0f
    private var badgeRadius = 0f
    private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * Grey, with [Grey]'s ring and badge, while the bubble can't listen yet (the speech model, or the microphone); null
     * for the yellow bubble, which always listens. It shows in place of the idle bubble only: a take draws as ever.
     */
    var grey: Grey? = null
        set(value) {
            if (field == value) return
            field = value
            describeState()
            invalidate()
        }

    // When the listening ring last started to come or go, and when the stop mark did; 0 draws either as it is.
    private var ringAt = 0L
    private var stopAt = 0L

    /** Whether the phone's animations are on (its animator duration scale, read at each render). */
    private var motion = true

    // The panel's and its words' fades, timed by hand frame by frame like the ring, so they follow the phone's animator
    // setting the way the app's screens do (ui/Motion.kt) rather than a process's own animator scale.
    private var panelAt = 0L
    private var panelIn = true
    private var textAt = 0L
    private val panelFrame: Runnable = object : Runnable {
        override fun run() {
            val p = progress(panelAt, if (panelIn) ENTER_MS else EXIT_MS, SystemClock.uptimeMillis())
            if (panelIn) {
                val e = ENTER.getInterpolation(p)
                chip.alpha = e
                chip.scaleX = 0.96f + 0.04f * e
                chip.scaleY = chip.scaleX
                chip.translationY = 4 * dp * (1 - e)
            } else {
                chip.alpha = 1 - EXIT.getInterpolation(p)
                if (p >= 1f && noteFor(ui) == null) chip.visibility = GONE
            }
            if (p < 1f) chip.postOnAnimation(this)
        }
    }
    private val textFrame: Runnable = object : Runnable {
        override fun run() {
            val p = progress(textAt, FADE_MS, SystemClock.uptimeMillis())
            message.alpha = 0.4f + 0.6f * STANDARD.getInterpolation(p)
            if (p < 1f) message.postOnAnimation(this)
        }
    }

    /** The size and idle opacity (Settings > Bubble). A change lays the circle out again and redraws it. */
    var style = BubbleStyle.RECOMMENDED
        set(value) {
            if (field == value) return
            field = value
            resize()
            extras.layoutParams = beside()
            requestLayout()
            invalidate()
        }

    private val cancelDisc = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val cancel = ImageButton(context).apply {
        setImageResource(R.drawable.ic_ctl_close)
        // An ink disc with a lime X, as the bubble's buttons: it never melts into the white words beside it.
        background = InsetDrawable(cancelDisc, (6 * dp).toInt())
        scaleType = ImageView.ScaleType.FIT_CENTER
        (14 * dp).toInt().let { setPadding(it, it, it, it) }
        contentDescription = context.getString(R.string.bubble_cancel)
        setOnClickListener { onChip(ChipAction.CANCEL) }
        (48 * dp).toInt().let { layoutParams = LinearLayout.LayoutParams(it, it) } // a 48 dp target at every bubble size
    }

    private val message = TextView(context).apply { setTextColor(ink) }

    private val chip = LinearLayout(context).apply {
        // Touches on the message stay here: passed on to the bubble's touch listener, a tap would start a take.
        setOnTouchListener { _, _ -> true }
    }
    private val pill = rounded(GradientDrawable.RECTANGLE).apply { cornerRadius = 24 * dp }
    private val status = GradientDrawable() // what a take is doing, with nothing to tap (Notice.dressAsLabel)

    // The not-ready panel follows the phone's dark theme as it is when the panel shows, which the take's chips never did.
    private val panel = GradientDrawable().apply { cornerRadius = 20 * dp }
    private fun night() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /**
     * The circle's touch target side in dp at least, whatever the style: the welcome's try gives its bubble a larger
     * target than the art. 0 keeps the style's.
     */
    var targetDp = 0
        set(value) {
            if (field == value) return
            field = value
            resize()
            requestLayout()
        }

    /** Whether the X button shows while a take can be cancelled; the welcome's try has none, so nothing moves there. */
    var cancelable = true

    /**
     * Whether the grey look moves (the ring's turn, the download arrow's drift): on the welcome's try, which shows it
     * for a few minutes; in other apps the floating bubble's grey stays still, so it never redraws frame by frame.
     */
    var greyMotion = true

    // Beside the circle: the X button next to it, then the chip.
    private val extras = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(cancel)
        // Long words wrap in the chip and the chip gives way first, so the X keeps its 48 dp beside them.
        addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private var onCancel: ((Boolean) -> Unit)? = null

    /**
     * Gives the X button away: its owner shows it in a window of its own when [onWanted] says so. Inside this view it
     * changed the bubble's window size with every take, and the system drew the bubble out of place for a frame.
     */
    fun takeCancel(onWanted: (Boolean) -> Unit): View {
        extras.removeView(cancel)
        cancel.visibility = VISIBLE
        onCancel = onWanted
        return cancel
    }

    private var messages: FrameLayout? = null
    private var onMessage: ((Boolean) -> Unit)? = null

    /** Whether [tucked] also makes it faint. */
    var faint = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Hidden half behind the screen's edge, [faint] until it comes out. */
    var tucked = false
        set(value) {
            if (field == value) return
            field = value
            tuckAnim?.cancel()
            val to = if (value) 1f else 0f
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                tuck = to
                return invalidate()
            }
            tuckAnim = android.animation.ValueAnimator.ofFloat(tuck, to).apply {
                duration = 240
                addUpdateListener {
                    tuck = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    private var tuck = 0f // how far tucked it looks, 0 to 1

    /** How far a mark in the circle's middle slides while tucked, into the half still on screen. */
    private val slide get() = radius * 0.46f * tuck * (if (mirrored) -1 else 1) // the middle of the screen is that way

    /** The pencil in the circle's middle; tucked, a little smaller and slid whole into the half still on screen. */
    private fun placePen(pen: android.graphics.drawable.Drawable) {
        val x = center + slide
        val half = radius * 0.5f * (1f - 0.2f * tuck)
        pen.setBounds((x - half).roundToInt(), (center - half).roundToInt(), (x + half).roundToInt(), (center + half).roundToInt())
    }
    private var tuckAnim: android.animation.ValueAnimator? = null

    /** Gives a take's messages away the same way; the not-ready panel stays in this view. */
    fun takeMessage(onWanted: (Boolean) -> Unit): View {
        onMessage = onWanted
        return FrameLayout(context).also { messages = it }
    }

    /** The circle sits at the right end with the X button and chip to its left, for a bubble in the right half. */
    var mirrored = false
        set(value) {
            if (field == value) return
            field = value
            extras.layoutParams = beside()
            if (onCancel == null) {
                extras.removeView(cancel)
                extras.addView(cancel, if (value) 1 else 0)
            }
            fitChip()
            invalidate()
        }

    /** Where the not-ready panel stands: beside the circle, or 8 dp above or below it. */
    enum class PanelPlace { BESIDE, ABOVE, BELOW }

    /**
     * Where the not-ready panel stands. BubbleWindow asks for above when the room beside the bubble, toward the middle of
     * the screen, is too narrow, and for below when there is no room above either. [panelInset] keeps a panel above or
     * below 12 dp from the screen's edge on the circle's side.
     */
    var panelPlace = PanelPlace.BESIDE
        set(value) {
            if (field == value) return
            field = value
            extras.layoutParams = beside()
            fitChip()
            requestLayout()
            invalidate()
        }
    var panelInset = 0
        set(value) {
            if (field == value) return
            field = value
            if (panelPlace != PanelPlace.BESIDE) extras.layoutParams = beside()
        }

    /** Where the circle's top is in the view: under the panel while it stands above, else at the top. */
    val circleTop: Int get() = if (panelPlace == PanelPlace.ABOVE && chip.visibility == VISIBLE) extras.measuredHeight + (8 * dp).toInt() else 0

    /** How wide and how high the not-ready panel is, as last measured; 0 while it doesn't show. */
    val panelWidth: Int get() = if (ui is BubbleUi.NotReady && chip.visibility == VISIBLE) chip.measuredWidth else 0
    val panelHeight: Int get() = if (ui is BubbleUi.NotReady && chip.visibility == VISIBLE) chip.measuredHeight else 0

    init {
        setWillNotDraw(false)
        resize()
        addView(extras, beside())
        render(ui)
    }

    /** Sizes the target, the art (centered in it), the grey disc and the level ring for [style]. */
    private fun resize() {
        val art = (style.artDp * dp).toInt()
        sizePx = (maxOf(style.touchDp, targetDp) * dp).toInt()
        center = sizePx / 2f
        radius = art * 100f / 256
        val ringRadius = art * 16f / 48 // 16 dp on the 48 dp art
        ringBox.set(center - ringRadius, center - ringRadius, center + ringRadius, center + ringRadius)
        ring.strokeWidth = art * 3f / 48
        val inset = (sizePx - art) / 2
        for (drawable in listOf(idleArt, recordingArt, stopArt, greyArt)) drawable.setBounds(inset, inset, inset + art, inset + art)
        // The grey ring stands out from the disc as far as the target lets it; the badge sits on it, down and toward the end.
        greyRing.strokeWidth = art * 3.5f / 60
        greyRingRadius = minOf(sizePx / 2f - greyRing.strokeWidth, art * 0.56f)
        greyRingBox.set(center - greyRingRadius, center - greyRingRadius, center + greyRingRadius, center + greyRingRadius)
        badgeRadius = art * 0.15f
        minimumWidth = sizePx
        minimumHeight = sizePx
    }

    /** An earlier take is still worked out: the outer ring turns, as while [BubbleUi.Processing], around whatever shows. */
    var waiting = false
        set(value) {
            if (field == value) return
            field = value
            if (working != (ui is BubbleUi.Processing || value)) turnWorking(SystemClock.uptimeMillis())
            invalidate()
        }

    // The turning ring shows; when it last came or went, for its fade.
    private var working = false
    private var workingAt = 0L

    private fun turnWorking(now: Long) {
        working = !working
        workingAt = now
    }

    fun render(ui: BubbleUi) {
        val before = this.ui
        this.ui = ui
        if (ui is BubbleUi.Recording && before is BubbleUi.Recording && ui.locked == before.locked) return invalidate() // the voice alone
        val now = SystemClock.uptimeMillis()
        if ((ui is BubbleUi.Recording) != (before is BubbleUi.Recording)) ringAt = now
        if (stopShown(ui) != stopShown(before)) stopAt = now
        visibility = if (ui == BubbleUi.Hidden) GONE else VISIBLE
        describeState()
        val wanted = cancelable && (ui is BubbleUi.Processing || (ui is BubbleUi.Recording && ui.locked))
        onCancel?.invoke(wanted) ?: run { cancel.visibility = if (wanted) VISIBLE else GONE }
        if (working != (ui is BubbleUi.Processing || waiting)) turnWorking(now)
        val note = noteFor(ui)
        // The panel is read aloud as it comes, which nothing else here may be: a take's chips show while the microphone
        // can still be open. Its caller redraws it at most every 10%, so the reading never becomes a running count.
        message.contentDescription = (ui as? BubbleUi.NotReady)?.let(::notReadyRead)
        message.accessibilityLiveRegion = if (ui is BubbleUi.NotReady) ACCESSIBILITY_LIVE_REGION_POLITE else ACCESSIBILITY_LIVE_REGION_NONE
        motion = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        chip.removeCallbacks(panelFrame)
        when {
            // The panel leaves with a short fade; anything else simply goes.
            note == null && before is BubbleUi.NotReady && chip.visibility == VISIBLE && motion -> fadePanel(arriving = false)
            note == null -> if (chip.parent == messages) onMessage?.invoke(false) else chip.visibility = GONE
            // The panel again with a new percentage or reason: its new words fade up, nothing else moves.
            ui is BubbleUi.NotReady && before is BubbleUi.NotReady && chip.visibility == VISIBLE -> {
                if (message.text.toString() != note) {
                    message.text = note
                    textAt = now
                    message.removeCallbacks(textFrame)
                    textFrame.run()
                }
                if (panelAt == 0L || !panelIn) settle() // what a leaving fade left
            }
            else -> {
                layoutChip(ui)
                message.removeCallbacks(textFrame)
                message.alpha = 1f
                message.text = note
                if (ui is BubbleUi.Chip) for (action in ui.actions.take(2)) chip.addView(button(action))
                if (ui is BubbleUi.NotReady) chip.addView(panelButton())
                chip.visibility = VISIBLE
                if (ui is BubbleUi.NotReady && motion) arrive() else settle()
                onMessage?.invoke(ui !is BubbleUi.NotReady)
            }
        }
        invalidate()
    }

    /**
     * The label TalkBack hears for the bubble as it is drawn: why it can't listen while grey (a download's percentage in
     * steps of 10); else one label before, during and after a take, so nothing new is read into the open microphone,
     * and while the words are worked out (the microphone closed), how far. Set only when it changes.
     */
    private fun describeState() {
        val ui = ui
        val grey = grey.takeIf { greyShown(ui) }
        val label = grey?.let(::greyLabel) ?: when (ui) {
            BubbleUi.Hidden, BubbleUi.Idle, is BubbleUi.Chip, BubbleUi.Arming, is BubbleUi.Recording -> context.getString(R.string.bubble_label)
            is BubbleUi.NotReady -> greyLabel(Grey.of(ui.wait, ui.percent)) // what the panel says, in the grey look's words
            is BubbleUi.Processing -> when {
                ui.loadingModel -> context.getString(R.string.bubble_loading_model)
                ui.total != null -> context.getString(R.string.bubble_transcribing_progress, ui.done, ui.total)
                else -> context.getString(R.string.bubble_transcribing)
            }
        }
        if (contentDescription?.toString() != label) contentDescription = label
    }

    private fun greyLabel(grey: Grey): String = when (grey.badge) {
        Grey.Badge.DOWNLOAD -> context.getString(R.string.bubble_grey_downloading, ((grey.progress ?: 0f) * 10).toInt() * 10)
        Grey.Badge.WIFI -> context.getString(R.string.bubble_grey_wifi)
        Grey.Badge.CONNECTION -> context.getString(R.string.bubble_grey_connection)
        Grey.Badge.NOT_STARTED -> context.getString(R.string.bubble_grey_not_started)
        Grey.Badge.RETRYING -> context.getString(R.string.bubble_grey_retrying)
        Grey.Badge.STOPPED -> context.getString(R.string.bubble_grey_stopped)
        Grey.Badge.LOAD_FAILED -> context.getString(R.string.bubble_grey_load_failed)
        Grey.Badge.MIC_OFF -> context.getString(R.string.bubble_grey_mic_off)
        null -> context.getString(R.string.bubble_grey_preparing)
    }

    /** Whether the grey look stands in for [ui]: the idle bubble, with or without its chip or panel. */
    private fun greyShown(ui: BubbleUi) = ui == BubbleUi.Idle || ui is BubbleUi.Chip || ui is BubbleUi.NotReady

    /** What the chip says for [ui], or null for no chip. The spinner's note says "Loading model", then "Part 2 of 5"; a take of one part has no count. */
    private fun noteFor(ui: BubbleUi): String? = when {
        ui is BubbleUi.Chip -> context.getString(CodeMessages.of(ui.code))
        ui is BubbleUi.NotReady -> notReady(ui)
        ui is BubbleUi.Processing && ui.loadingModel -> context.getString(R.string.bubble_loading_model)
        ui is BubbleUi.Processing && ui.total != null && ui.total > 1 ->
            context.getString(R.string.bubble_progress, minOf(ui.done + 1, ui.total), ui.total)
        else -> null
    }

    /**
     * Lays the chip out for [ui]: a take's chip is a pill, its message beside its buttons; while the words are worked out
     * a label in the buttons' colours, as the computer's name is; the not-ready panel is a card,
     * 240 to 296 dp wide and at least 88 dp high, its message above Open, which is a 48 dp row.
     */
    private fun layoutChip(ui: BubbleUi) {
        chip.removeAllViews()
        messages?.let { host ->
            val home = if (ui is BubbleUi.NotReady) extras else host
            if (chip.parent != home) {
                (chip.parent as? ViewGroup)?.removeView(chip)
                home.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        val isPanel = ui is BubbleUi.NotReady
        val isStatus = ui is BubbleUi.Processing
        chip.orientation = if (isPanel) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        chip.gravity = if (isPanel) Gravity.START else Gravity.CENTER_VERTICAL
        chip.background = if (isPanel) panel else if (isStatus) status else pill
        paintChips()
        val pad = (16 * dp).toInt()
        when {
            isPanel -> chip.setPadding(pad, pad, pad, (12 * dp).toInt())
            isStatus -> chip.setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            else -> chip.setPadding(pad, (2 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt())
        }
        chip.minimumWidth = if (isPanel) (240 * dp).toInt() else 0
        chip.minimumHeight = if (isPanel) (88 * dp).toInt() else 0
        fitChip()
        message.textSize = 14f // in sp, as the phone's font size is now: it may have changed since the bubble was made
        message.typeface = figtree(context, if (isPanel || isStatus) 600 else 500)
        message.setLineSpacing(0f, if (isPanel) 1.1f else 1f)
        message.maxWidth = ((if (isPanel) 296 - 32 else 200) * dp).toInt()
        // The buttons keep their natural width and the message wraps in what is left. The window is first measured
        // 320 dp wide, and a message measured first squeezed Insert here to one letter per line.
        message.layoutParams = if (isPanel) LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        else LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        chip.addView(message)
    }

    /**
     * The panel comes from the bubble's side: from 96% and 4 dp lower to its place, fading in, over 180 ms, once it is laid
     * out at its size, so it grows from the corner nearest the bubble.
     */
    private fun arrive() {
        chip.alpha = 0f
        chip.scaleX = 0.96f
        chip.scaleY = 0.96f
        chip.translationY = 4 * dp
        chip.post {
            if (ui !is BubbleUi.NotReady) return@post
            chip.pivotX = if (mirrored) chip.width.toFloat() else 0f
            chip.pivotY = chip.height / 2f
            fadePanel(arriving = true)
        }
    }

    /** Starts the panel's arrival (180 ms) or leaving (120 ms), frame by frame. */
    private fun fadePanel(arriving: Boolean) {
        panelIn = arriving
        panelAt = SystemClock.uptimeMillis()
        chip.removeCallbacks(panelFrame)
        panelFrame.run()
    }

    /** The panel stands 8 dp off the circle when beside it, on the side toward the middle of the screen; a chip touches it. */
    private fun fitChip() {
        val gap = if (ui is BubbleUi.NotReady && panelPlace == PanelPlace.BESIDE) (8 * dp).toInt() else 0
        (chip.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.leftMargin = if (mirrored) 0 else gap
            it.rightMargin = if (mirrored) gap else 0
            chip.layoutParams = it
        }
    }

    /** A chip at rest, whatever the panel's arrival or leaving left. */
    private fun settle() {
        panelAt = 0L
        chip.alpha = 1f
        chip.scaleX = 1f
        chip.scaleY = 1f
        chip.translationY = 0f
    }

    /** Whether [ui] prints the stop mark on the key: a take a tap started, which the next tap stops. */
    private fun stopShown(ui: BubbleUi) = ui is BubbleUi.Recording && ui.locked

    /**
     * How far a fade that started at [at] is, 0 to 1, over [ms]: done at once with the phone's animations off, and for a
     * state drawn before any change.
     */
    private fun progress(at: Long, ms: Long, now: Long): Float =
        if (at == 0L || !motion) 1f else ((now - at).toFloat() / ms).coerceIn(0f, 1f)


    private fun notReady(ui: BubbleUi.NotReady): String = when (ui.wait) {
        SpeechWait.DOWNLOADING -> context.getString(R.string.bubble_speech_downloading, ui.percent)
        SpeechWait.WIFI -> context.getString(R.string.bubble_speech_wifi)
        SpeechWait.CONNECTION -> context.getString(R.string.bubble_speech_connection)
        SpeechWait.PREPARING -> context.getString(R.string.bubble_speech_preparing)
        SpeechWait.RETRYING -> context.getString(R.string.bubble_speech_paused)
        SpeechWait.PAUSED -> context.getString(R.string.bubble_speech_stopped)
        SpeechWait.NO_SPACE, SpeechWait.CHECK_FAILED, SpeechWait.NOT_STARTED -> context.getString(R.string.bubble_speech_attention)
    }

    /** "Lipi. Your speech model is still downloading, 42 percent." for TalkBack: whose panel, then what it says. */
    private fun notReadyRead(ui: BubbleUi.NotReady): String {
        val app = context.getString(R.string.app_name)
        return if (ui.wait == SpeechWait.DOWNLOADING) context.getString(R.string.bubble_speech_downloading_read, app, ui.percent)
        else context.getString(R.string.bubble_speech_read, app, notReady(ui))
    }

    /** The circle's touch target on screen, or null while hidden or before the first layout pass. */
    fun circleOnScreen(): Rect? = onScreen(this, circle())

    /** The X button on screen, or null while it is hidden or before the first layout pass. */
    fun cancelOnScreen(): Rect? = onScreen(cancel, Rect(0, 0, cancel.width, cancel.height))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // The panel above the circle: the circle's room under it, which no child holds. (Below, its top margin holds it.)
        val top = circleTop
        if (top > 0) setMeasuredDimension(measuredWidth, maxOf(measuredHeight, top + sizePx))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // A drag from the circle at the screen edge moves the bubble instead of starting the back gesture.
        systemGestureExclusionRects = listOf(circle())
    }

    override fun onDraw(canvas: Canvas) {
        val ui = ui
        val now = SystemClock.uptimeMillis()
        // The red ring: drawn in over 220 ms as listening starts, out over the same as it stops.
        val ringIn = progress(ringAt, RING_MS, now)
        val listening = if (ui is BubbleUi.Recording) ENTER.getInterpolation(ringIn) else 1 - STANDARD.getInterpolation(ringIn)
        val stopIn = progress(stopAt, STOP_MS, now)
        val stop = if (stopShown(ui) && voiceLook.showsStop) ENTER.getInterpolation(stopIn) else 1 - STANDARD.getInterpolation(stopIn)
        val workIn = progress(workingAt, RING_MS, now)
        val work = if (working) ENTER.getInterpolation(workIn) else 1 - STANDARD.getInterpolation(workIn)
        // The idle bubble is see-through, at the style's opacity (80% unless the owner changed it). It turns solid as
        // the red ring or the turning one comes, and see-through again as it goes.
        val opacity = style.opacity + (minOf(style.opacity, TUCKED_OPACITY) - style.opacity) * (if (faint) tuck else 0f)
        val idleAlpha = (opacity * 255 / 100).roundToInt()
        val alpha = (idleAlpha + (255 - idleAlpha) * maxOf(listening, work)).toInt()
        val saved = if (alpha < 255) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), alpha) else canvas.save()
        canvas.translate(if (mirrored) (width - sizePx).toFloat() else 0f, circleTop.toFloat())
        if (pressScale != 1f) canvas.scale(pressScale, pressScale, center, center)
        val grey = grey.takeIf { greyShown(ui) }
        when {
            ui == BubbleUi.Hidden -> Unit
            grey != null -> drawGrey(grey, canvas, now)
            else -> {
                // Palm leaf: a green disc with the lime pencil; listening, a red ring outside a thin gap and the voice
                // in the look chosen (VoiceLook); working, a lime arc turning.
                val look = voiceLook
                if (listening > 0f) followVoice((ui as? BubbleUi.Recording)?.voice ?: pe.boniface.lipi.core.audio.Voice.SILENT, now)
                val level = voice.level
                // The pulse swells the disc with the voice, up to 7%, still inside the red ring.
                val swell = if (look == pe.boniface.lipi.core.session.VoiceLook.PULSE) 1f + 0.07f * level * listening else 1f
                leafFill.color = colors.accent
                canvas.drawCircle(center, center, radius * swell, leafFill)
                if (outlined) {
                    outlinePaint.color = colors.edge
                    outlinePaint.strokeWidth = dp
                    canvas.drawCircle(center, center, radius * swell - outlinePaint.strokeWidth / 2, outlinePaint)
                }
                // The pencil alone, in lime; the stop mark (the next tap stops) takes its place.
                iconArt?.let { pen ->
                    pen.setTint(colors.mark)
                    placePen(pen)
                    val gone = if (look.hidesPencil) listening else 0f
                    pen.alpha = (255 * (1f - stop).coerceIn(0f, 1f) * (1f - gone)).toInt()
                    if (stop < 1f && gone < 1f) pen.draw(canvas)
                }
                if (listening > 0f && work < 1f) {
                    leafRing.color = colors.ring
                    leafRing.alpha = (255 * listening * (1f - work)).toInt()
                    // Outside the disc, past a thin gap (drawable/bubble_recording.xml draws the same for Settings).
                    leafRing.strokeWidth = radius * 8f / 68
                    canvas.drawCircle(center, center, radius * (1f + 10f / 68), leafRing)
                    leafRing.alpha = 255
                }
                if (stop > 0f) drawStop(stop, canvas)
                // How loud it hears you, in the look chosen (the stop mark keeps the middle in a long take).
                if (listening > 0f) drawVoice(look, listening * (if (look.hidesPencil) 1f - stop else 1f), canvas)
                // Listening while an earlier take is worked out: the middle shows the voice, the ring turns.
                if (work > 0f) drawWorking(canvas, now, work)
            }
        }
        canvas.restoreToCount(saved)
        // One turn per second while processing; the fades for as long as they last; the grey ring's slow turn and the
        // download badge's drift while they show.
        val greyMoves = grey != null && motion && greyMotion && (grey.turning || grey.badge == Grey.Badge.DOWNLOAD)
        if (work > 0f || ringIn < 1f || stopIn < 1f || greyMoves) postInvalidateOnAnimation()
    }

    /**
     * The grey bubble: the art greyed, its ring (the track, a thin neutral outline even with no progress to show, as for
     * the microphone; and the part done in a deep sage, or a pale one on a dark phone, never a colour of the theme, which is for a
     * bubble that listens; full and turning once a turn every 2.4 s while the model is checked or loaded), and its badge
     * on the ring, down and toward the end, whose download arrow drifts down and back every 1.4 s. Still with animations
     * off, and in other apps ([greyMotion]).
     */
    private fun drawGrey(grey: Grey, canvas: Canvas, now: Long) {
        val quiet = QuietColors.of(colors, night())
        val strong = if (night()) SAGE_INK else SAGE_DEEP
        val moving = motion && greyMotion
        // Not ready: the bubble's shape in a muted sage, the pencil pale, so it reads as waiting, not as a white flash.
        leafFill.color = SAGE
        canvas.drawCircle(center, center, radius, leafFill)
        iconArt?.let { pen ->
            pen.setTint(SAGE_INK)
            placePen(pen)
            pen.alpha = 255
            pen.draw(canvas)
        } ?: drawLines(SAGE_INK, 1f, canvas)
        greyRing.color = if (night()) SAGE_TRACK_DARK else SAGE_TRACK
        canvas.drawArc(greyRingBox, 0f, 360f, false, greyRing)
        grey.progress?.let { progress ->
            greyRing.color = strong
            val start = if (grey.turning && moving) now % TURN_MS * 360f / TURN_MS - 90f else -90f
            // Turning, a 300 degree arc; still (animations off, or in other apps) full, never read as a part done.
            val sweep = if (grey.turning) (if (moving) 300f else 360f) else 360f * progress.coerceIn(0f, 1f)
            if (sweep > 0f) canvas.drawArc(greyRingBox, start, sweep, false, greyRing)
        }
        val badge = grey.badge?.let(badges::get) ?: return
        val at = greyRingRadius * 0.7071f // 45 degrees down the ring, toward the end
        val x = center + (if (layoutDirection == LAYOUT_DIRECTION_RTL) -at else at)
        val y = center + at
        badgeFill.color = quiet.surface
        canvas.drawCircle(x, y, badgeRadius + dp * 1.5f, badgeFill)
        badgeFill.color = strong
        canvas.drawCircle(x, y, badgeRadius, badgeFill)
        val drift = if (grey.badge == Grey.Badge.DOWNLOAD && moving) sin(now % DRIFT_MS * PI.toFloat() / DRIFT_MS) * dp * 1.5f else 0f
        val half = badgeRadius * 0.62f
        badge.setBounds((x - half).toInt(), (y - half + drift).toInt(), (x + half).toInt(), (y + half + drift).toInt())
        badge.setTint(if (night()) quiet.surface else Color.WHITE)
        badge.draw(canvas)
    }

    /**
     * Working out the words: a faint track where the listening ring is, and an arc turning on it in the theme's ring
     * colour, once a second. The middle keeps the pencil, or what the voice does while the next take listens.
     */
    private fun drawWorking(canvas: Canvas, now: Long, shown: Float) {
        val r = radius * (1f + 10f / 68)
        voiceBox.set(center - r, center - r, center + r, center + r)
        leafRing.color = colors.ring
        leafRing.strokeWidth = radius * 8f / 68
        leafRing.alpha = (60 * shown).toInt()
        canvas.drawCircle(center, center, r, leafRing)
        leafRing.alpha = (255 * shown).toInt()
        leafRing.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(voiceBox, now % 1_000 * 0.36f, 100f, false, leafRing)
        leafRing.strokeCap = Paint.Cap.BUTT
        leafRing.alpha = 255
    }

    /** The target's [icon] on the art's yellow, covering the art's mark. */
    private val stopPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val stopBox = android.graphics.RectF()

    private fun drawStop(alpha: Float, canvas: Canvas) {
        val half = radius * 0.3f
        stopBox.set(center + slide - half, center - half, center + slide + half, center + half)
        stopPaint.color = colors.mark
        stopPaint.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        canvas.drawRoundRect(stopBox, half * 0.3f, half * 0.3f, stopPaint)
    }

    private val leafFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leafRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bar = android.graphics.RectF()

    /** The idle mark: three rounded lines, the last one short, like a line of writing (68 units across the disc). */
    private fun drawLines(color: Int, alpha: Float, canvas: Canvas) {
        val u = 2 * radius / 68
        leafFill.color = color
        leafFill.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        val left = center - 17 * u
        var top = center - (3 * 7 + 2 * 5) * u / 2
        for (w in floatArrayOf(34f, 34f, 20f)) {
            bar.set(left, top, left + w * u, top + 7 * u)
            canvas.drawRoundRect(bar, 3.5f * u, 3.5f * u, leafFill)
            top += 12 * u
        }
        leafFill.alpha = 255
    }

    /** The disc's and the mark's colours (Settings > Bubble > Colours). */
    var colors = pe.boniface.lipi.core.session.Palette.DEFAULT
        set(value) {
            field = value
            paintChips()
            invalidate()
        }

    /** A thin outline in the theme's light shade round the disc, the X and the words' pill (Settings > Bubble). */
    var outlined = false
        set(value) {
            field = value
            paintChips()
            invalidate()
        }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** The X in the buttons' colours; the chip and the not-ready card, with their buttons, in the theme's quiet ones. */
    private fun paintChips() {
        cancelDisc.setColor(colors.buttons)
        cancelDisc.setStroke(if (outlined) dp.toInt() else 0, colors.edge)
        cancel.imageTintList = android.content.res.ColorStateList.valueOf(colors.glyph)
        val quiet = QuietColors.of(colors, night())
        for (card in listOf(pill, panel)) {
            card.setColor(quiet.surface)
            card.setStroke(dp.toInt(), quiet.edge)
        }
        status.dressAsLabel(colors, outlined, dp)
        message.setTextColor(if (chip.background === status) colors.glyph else quiet.ink)
        for (i in 0 until chip.childCount) (chip.getChildAt(i) as? Button)?.let(::paint)
    }

    /** How the voice shows while listening (Settings > Bubble > While you talk). */
    var voiceLook = pe.boniface.lipi.core.session.VoiceLook.DEFAULT
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val voicePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val voiceStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val voicePath = android.graphics.Path()
    private val voiceBox = RectF()
    private val voice = pe.boniface.lipi.core.session.VoiceMotion()
    private var voiceAt = 0L // when the voice was last followed

    /** Moves the shapes on to [heard], and asks for the next frame while they move. */
    private fun followVoice(heard: pe.boniface.lipi.core.audio.Voice, now: Long) {
        val dt = if (voiceAt == 0L) 16f else (now - voiceAt).coerceIn(0L, 100L).toFloat()
        voiceAt = now
        voice.follow(heard, dt, still = !motion)
        if (motion && (voice.moving || voiceLook == pe.boniface.lipi.core.session.VoiceLook.BLOB)) postInvalidateOnAnimation()
    }

    /** Fills voicePath with the blob's edge, [layer] 0 the core. */
    private fun blobPath(layer: Int) {
        val n = 40
        fun x(k: Int) = (k % n * 2 * PI.toFloat() / n).let { center + radius * voice.blob(it, layer) * kotlin.math.cos(it) }
        fun y(k: Int) = (k % n * 2 * PI.toFloat() / n).let { center + radius * voice.blob(it, layer) * sin(it) }
        voicePath.reset()
        voicePath.moveTo((x(n - 1) + x(0)) / 2, (y(n - 1) + y(0)) / 2)
        for (k in 0 until n) voicePath.quadTo(x(k), y(k), (x(k) + x(k + 1)) / 2, (y(k) + y(k + 1)) / 2)
        voicePath.close()
    }

    /** The voice over the disc, in the [look] chosen; how each moves is VoiceMotion's, which Settings' tiles share. */
    private fun drawVoice(look: pe.boniface.lipi.core.session.VoiceLook, shown: Float, canvas: Canvas) {
        val alpha = (255 * shown.coerceIn(0f, 1f)).toInt()
        voicePaint.color = colors.mark
        voicePaint.alpha = alpha
        voiceStroke.color = colors.mark
        voiceStroke.alpha = alpha
        when (look) {
            pe.boniface.lipi.core.session.VoiceLook.RING -> {
                ring.color = colors.mark
                ring.alpha = alpha
                canvas.drawArc(ringBox, -90f, 360 * voice.level, false, ring)
                ring.alpha = 255
            }
            pe.boniface.lipi.core.session.VoiceLook.BARS -> {
                // One bar for each kind of sound; in silence four still dots.
                val u = 2 * radius / 68
                val x0 = center - (4 * 6 + 3 * 5) * u / 2
                for (i in 0 until pe.boniface.lipi.core.session.VoiceMotion.BARS) {
                    val h = (6 + 38 * voice.bar(i)) * u
                    val x = x0 + i * 11 * u
                    voiceBox.set(x, center - h / 2, x + 6 * u, center + h / 2)
                    canvas.drawRoundRect(voiceBox, 3 * u, 3 * u, voicePaint)
                }
            }
            pe.boniface.lipi.core.session.VoiceLook.WAVE -> {
                val span = radius * 0.76f
                voiceStroke.strokeWidth = radius * 0.1f
                voicePath.reset()
                for (k in 0..WAVE_STEPS) {
                    val x = 2f * k / WAVE_STEPS - 1f
                    val y = center + radius * voice.wave(x)
                    if (k == 0) voicePath.moveTo(center + x * span, y) else voicePath.lineTo(center + x * span, y)
                }
                canvas.drawPath(voicePath, voiceStroke)
            }
            pe.boniface.lipi.core.session.VoiceLook.BLOB -> {
                for (layer in 2 downTo 0) {
                    blobPath(layer)
                    voicePaint.alpha = (alpha * pe.boniface.lipi.core.session.VoiceMotion.shade(layer)).toInt()
                    canvas.drawPath(voicePath, voicePaint)
                }
            }
            pe.boniface.lipi.core.session.VoiceLook.PULSE -> {
                canvas.drawCircle(center, center, radius * (0.14f + 0.28f * voice.pulse(0)), voicePaint)
                for (i in 1..2) {
                    voiceStroke.strokeWidth = radius * (0.02f + 0.13f * voice.pulse(i))
                    canvas.drawCircle(center, center, radius * (0.32f + 0.26f * i), voiceStroke)
                }
            }
            pe.boniface.lipi.core.session.VoiceLook.NONE -> Unit
        }
    }

    /** 1 at rest, a little less under the finger: the circle presses down. */
    private var pressScale = 1f
    private var pressAnim: android.animation.ValueAnimator? = null

    /** Under the finger the circle sinks to 80%, a press you can see, and comes back with a small spring on release. */
    fun press(down: Boolean) {
        pressAnim?.cancel()
        pressAnim = android.animation.ValueAnimator.ofFloat(pressScale, if (down) 0.8f else 1f).apply {
            duration = if (down) 80 else 220
            interpolator = if (down) android.view.animation.DecelerateInterpolator() else android.view.animation.OvershootInterpolator(2.5f)
            addUpdateListener { pressScale = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** The visible disc's diameter, in pixels: the controls' capsules are made as wide. */
    val discPx: Int get() = (2 * radius).toInt() // the visible disc, 200 of the art's 256 units

    private fun drawTargetIcon(icon: android.graphics.drawable.Drawable, canvas: Canvas, alpha: Float) {
        iconDisc.shader = android.graphics.LinearGradient(
            0f, center - radius, 0f, center + radius, DISC_TOP, DISC_BOTTOM, android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(center, center, radius * 0.9f, iconDisc)
        val half = radius * 0.52f
        icon.setBounds((center - half).toInt(), (center - half).toInt(), (center + half).toInt(), (center + half).toInt())
        icon.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        if (alpha > 0f) icon.draw(canvas)
    }

    private fun drawWith(art: android.graphics.drawable.Drawable, alpha: Float, canvas: Canvas) {
        art.alpha = (255 * alpha).toInt()
        art.draw(canvas)
        art.alpha = 255
    }

    // The X button and the chip sit beside the circle, toward the middle of the screen; the panel above or below it, from
    // its outer edge toward the middle.
    private fun beside() = LayoutParams(
        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
        (if (panelPlace == PanelPlace.BESIDE) Gravity.CENTER_VERTICAL else Gravity.TOP) or if (mirrored) Gravity.RIGHT else Gravity.LEFT,
    ).apply {
        val side = if (panelPlace == PanelPlace.BESIDE) sizePx else panelInset
        if (mirrored) rightMargin = side else leftMargin = side
        if (panelPlace == PanelPlace.BELOW) topMargin = sizePx + (8 * dp).toInt()
    }

    private fun circle() = (if (mirrored) width - sizePx else 0).let { Rect(it, circleTop, it + sizePx, circleTop + sizePx) }

    private fun onScreen(view: View, bounds: Rect): Rect? {
        if (!view.isShown || !view.isLaidOut) return null
        val (x, y) = IntArray(2).also(view::getLocationOnScreen)
        return bounds.apply { offset(x, y) }
    }

    private fun art(id: Int) = context.getDrawable(id)!! // bounds set by resize()

    private fun rounded(shape: Int) =
        GradientDrawable().apply { this.shape = shape; setColor(Color.WHITE); setStroke(dp.toInt(), LINE) }

    /**
     * The panel's Open Lipi: a small filled button, full width under the message and 48 dp high, the app's main-action
     * colours (the theme's, as the bubble's own buttons), so it reads as the thing to tap.
     */
    private fun panelButton() = button(ChipAction.OPEN_SPEECH).apply {
        minHeight = (48 * dp).toInt()
        minimumHeight = (48 * dp).toInt()
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = 20 * dp
        }
        paint(this)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = (12 * dp).toInt() }
    }

    private fun button(action: ChipAction) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        text = if (action == ChipAction.OPEN_SPEECH) context.getString(R.string.bubble_open_app, context.getString(R.string.app_name))
        else context.getString(label(action))
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        typeface = figtree(context, 600)
        paint(this)
        setOnClickListener { onChip(action) }
    }

    /** A chip's button is a word in the theme's action colour; the card's, a filled one, has the buttons' glyph colour. */
    private fun paint(button: Button) {
        val filled = button.background as? GradientDrawable
        filled?.setColor(colors.buttons)
        button.setTextColor(if (filled != null) colors.glyph else QuietColors.of(colors, night()).action)
    }

    private fun label(action: ChipAction) = when (action) {
        ChipAction.COPY -> R.string.bubble_copy
        ChipAction.INSERT_HERE -> R.string.bubble_insert_here
        ChipAction.UNDO -> R.string.bubble_undo
        ChipAction.RETRY -> R.string.bubble_retry
        ChipAction.DISMISS -> R.string.bubble_dismiss
        ChipAction.CANCEL -> R.string.bubble_cancel
        ChipAction.OPEN_SPEECH -> R.string.bubble_open_app
    }

    private companion object {
        const val WAVE_STEPS = 72
        const val TUCKED_OPACITY = 35 // percent, while hidden behind the edge
        private val DISC_TOP = Color.parseColor("#FFD35A") // drawable/bubble_idle.xml
        private val DISC_BOTTOM = Color.parseColor("#FFB61E")
        private val ICON_INK = Color.parseColor("#1F1B3A") // the art's mark
        private val LEAF = Color.parseColor("#17573D")
        private val LIME = Color.parseColor("#D3F36B")
        private val RED = Color.parseColor("#E4453A")
        private val SAGE = Color.parseColor("#5B7266")
        private val SAGE_INK = Color.parseColor("#C9D6CE")
        private val SAGE_DEEP = Color.parseColor("#3F4F47") // the grey ring's part done and its badge, on a light phone
        private val SAGE_TRACK = Color.parseColor("#D5DCD8")
        private val SAGE_TRACK_DARK = Color.parseColor("#444D49")
        const val GREY = 0xFF9AA0A6.toInt()
        const val LINE = 0xFFD2E0D3.toInt() // Palm leaf's pale green line

        /** Greys the art: its colours out, then lifted toward a light grey with a touch of the ink's violet. */
        val GREYED = ColorMatrixColorFilter(
            ColorMatrix().apply { setSaturation(0f) }.apply {
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            0.5f, 0f, 0f, 0f, 112f,
                            0f, 0.5f, 0f, 0f, 110f,
                            0f, 0f, 0.5f, 0f, 120f,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    ),
                )
            },
        )

        // The grey ring's turn while the model is checked or loaded, and the download badge's drift.
        const val TURN_MS = 2_400L
        const val DRIFT_MS = 1_400L

        // The app's motion (ui/Motion.kt): the ring and the stop mark, the panel's arrival and leaving, a text change.
        const val RING_MS = 220L
        const val STOP_MS = 180L
        const val ENTER_MS = 180L
        const val EXIT_MS = 120L
        const val FADE_MS = 160L
        val ENTER = PathInterpolator(0.05f, 0.70f, 0.10f, 1.00f)
        val STANDARD = PathInterpolator(0.20f, 0.00f, 0.00f, 1.00f)
        val EXIT = PathInterpolator(0.30f, 0.00f, 0.80f, 0.15f)
    }
}
