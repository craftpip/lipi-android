package pe.boniface.lipi.a11y

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import pe.boniface.lipi.R
import pe.boniface.lipi.app.AppGraph
import pe.boniface.lipi.core.session.BubblePlacement
import pe.boniface.lipi.core.session.Palette
import kotlin.math.hypot

/** What a finger on the touchpad does to the computer's mouse. */
interface PointerActions {
    fun move(x: Int, y: Int)
    fun scroll(x: Int, y: Int)
    fun press(right: Boolean, down: Boolean)
}

/**
 * The computer's touchpad beside the bubble: a big pad, and a left and a right button under it. On the pad one finger
 * moves the pointer, a tap clicks, a tap with two fingers is a right click, two fingers scroll, and a tap followed at
 * once by a drag drags. Holding a button while another finger moves drags too.
 *
 * A third button, Air, makes the phone itself the mouse, in the way chosen in Settings ([PointerWay]; none for the
 * finger alone): while it is lit, turning the phone moves the pointer ([AirMotion], by the gyroscope or the camera), or
 * tilting it does ([TiltMotion]). A finger on the pad holds the pointer still, so a tap clicks where it was aimed and
 * the hand can come back to the middle; the pointer also waits a moment after a button goes down, for the same reason.
 * The screen stays on meanwhile, since nothing touches it. Main thread only.
 */
class Touchpad(private val context: Context, windowManager: WindowManager, private val actions: PointerActions) {
    private val dp = context.resources.displayMetrics.density
    private fun px(v: Float) = (v * dp).toInt()

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val air = AirMotion()
    private val tilt = TiltMotion()
    private val camera = PhoneCamera(context, ::turn) { sees ->
        cameraSees = sees
        showAir()
        hint.animate().cancel()
        hint.alpha = 1f
    }
    private var cameraSees = true
    private var way = chosenWay()
    private var airOn = lit()
    private var listening: PointerWay? = null
    private var held = false // a finger on the pad: the pointer is its, not the phone's turning
    private var quietUntil = 0L // uptime: a finger just came down on a button, or left the pad, and shook the phone
    private var turnedAt = 0L // the last reading's time, in the sensor's nanoseconds
    private lateinit var hint: TextView
    private var airButton: TextView? = null
    private lateinit var buttons: LinearLayout
    private val turning = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val v = event.values
            if (event.sensor.type != Sensor.TYPE_GYROSCOPE && listening != PointerWay.ACCEL) return air.gravity(v[0], v[1], v[2])
            val seconds = if (turnedAt == 0L) 0f else (event.timestamp - turnedAt) / 1e9f
            turnedAt = event.timestamp
            if (listening == PointerWay.ACCEL) tilted(v[0], v[1], v[2], seconds) else turn(v[0], v[1], v[2], seconds)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** The window's content, a public view for tests. */
    val view: View = build()
    private val window = Satellite(windowManager, view)

    /** Shows it at [at], coming out of the bubble's centre, or moves it there. */
    fun show(at: Rect, bubble: Rect) {
        window.want(true)
        window.place(at.left, at.top, at.width(), at.height(), bubble.centerX(), bubble.centerY())
        // The pad may reach the screen's edge: a drag there is the pointer's, not the Back gesture.
        view.systemGestureExclusionRects = listOf(Rect(0, 0, at.width(), at.height()))
        val chosen = chosenWay()
        if (chosen != way) { // another way was picked in Settings while it was open
            way = chosen
            airOn = lit()
            placeAir()
            showAir()
        }
        listen(airOn)
    }

    private fun chosenWay() = PointerWay.chosen(if (AppGraph.initialized) AppGraph.settings.pointerWay else null, context)

    private fun lit() = way != PointerWay.TOUCHPAD && AppGraph.initialized && AppGraph.settings.airMouse

    /** Goes back into the bubble. */
    fun hide() {
        listen(false)
        window.want(false)
        view.postDelayed(window::remove, CLOSE_MS)
    }

    /** The phone turned, by the gyroscope or the camera: the pointer follows, unless a finger holds it. */
    internal fun turn(x: Float, y: Float, z: Float, seconds: Float) {
        if (!airOn) return
        if (held || SystemClock.uptimeMillis() < quietUntil) return air.rest()
        val (mx, my) = air.turned(x, y, z, seconds)
        if (mx != 0 || my != 0) actions.move(mx, my)
    }

    /** The accelerometer's reading, for the tilt mouse; a finger's lift makes how the phone is held then level. */
    internal fun tilted(x: Float, y: Float, z: Float, seconds: Float) {
        if (!airOn) return
        if (held) return tilt.rest()
        if (SystemClock.uptimeMillis() < quietUntil) return
        val (mx, my) = tilt.felt(x, y, z, seconds)
        if (mx != 0 || my != 0) actions.move(mx, my)
    }

    private fun listen(on: Boolean) {
        view.keepScreenOn = on
        val wanted = way.takeIf { on }
        if (wanted == listening) return
        if (listening == PointerWay.CAMERA) camera.stop()
        sensors?.unregisterListener(turning)
        listening = wanted
        air.rest()
        tilt.rest()
        turnedAt = 0L
        when (wanted) {
            PointerWay.GYRO -> {
                air.flat()
                hear(Sensor.TYPE_GYROSCOPE, TURN_US)
            }
            PointerWay.GYRO_ACCEL -> {
                hear(Sensor.TYPE_GYROSCOPE, TURN_US)
                hearGravity()
            }
            PointerWay.ACCEL -> hear(Sensor.TYPE_ACCELEROMETER, TURN_US)
            PointerWay.CAMERA -> {
                hearGravity()
                cameraSees = true
                camera.start()
            }
            PointerWay.TOUCHPAD, null -> Unit
        }
    }

    private fun hear(type: Int, every: Int): Boolean {
        val sensor = sensors?.getDefaultSensor(type) ?: return false
        return sensors.registerListener(turning, sensor, every)
    }

    /** Which way is up, for [AirMotion]. */
    private fun hearGravity() {
        if (!hear(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_UI)) hear(Sensor.TYPE_ACCELEROMETER, SensorManager.SENSOR_DELAY_UI)
    }

    private fun setAir(on: Boolean) {
        airOn = on
        if (AppGraph.initialized) AppGraph.settings.airMouse = on
        showAir()
        hint.animate().cancel()
        hint.alpha = 1f // says what the pad does now
        listen(on && window.wanted)
    }

    /** The Air button lit or not, and the pad's words to match. */
    private fun showAir() {
        val theme = Palette.current
        hint.text = context.getString(
            when {
                !airOn -> R.string.touchpad_hint
                way == PointerWay.ACCEL -> R.string.touchpad_tilt_hint
                way != PointerWay.CAMERA -> R.string.touchpad_air_hint
                !PhoneCamera.allowed(context) -> R.string.touchpad_camera_off
                !cameraSees -> R.string.touchpad_camera_blind
                else -> R.string.touchpad_air_hint
            },
        )
        airButton?.apply {
            (background as GradientDrawable).setColor(if (airOn) theme.glyph else theme.buttons)
            setTextColor(if (airOn) theme.buttons else theme.glyph)
            isSelected = airOn
        }
    }

    private fun build(): View {
        val theme = Palette.current
        val quiet = QuietColors.of(theme, context.resources.configuration.isNightModeActive)
        hint = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = figtree(context, 500)
            setTextColor(quiet.tentative)
            gravity = Gravity.CENTER
            setPadding(px(16f), px(16f), px(16f), px(16f))
        }
        val pad = Surface(context, hint).apply {
            contentDescription = context.getString(R.string.touchpad_open)
            background = GradientDrawable().apply {
                cornerRadius = 22 * dp
                setColor(quiet.surface)
                setStroke(px(1f).coerceAtLeast(1), quiet.edge)
            }
            addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        buttons = LinearLayout(context).apply {
            addView(button(R.string.touchpad_left, right = false), LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = px(3f) })
            addView(button(R.string.touchpad_right, right = true), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = px(3f) })
            layoutDirection = View.LAYOUT_DIRECTION_LTR // left is left in every language
        }
        placeAir()
        showAir()
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(pad, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(buttons, LinearLayout.LayoutParams(-1, px(BUTTONS)).apply { topMargin = px(6f) })
        }
    }

    /** The Air button between the other two, unless only the finger is the mouse. */
    private fun placeAir() {
        val there = airButton
        if (way == PointerWay.TOUCHPAD) {
            there?.let(buttons::removeView)
            airButton = null
        } else if (there == null) {
            airButton = airButton().also {
                buttons.addView(it, 1, LinearLayout.LayoutParams(0, -1, 0.6f).apply { marginStart = px(3f); marginEnd = px(3f) })
            }
        }
    }

    /** Lit while the phone is the mouse; a tap switches. */
    private fun airButton() = TextView(context).apply {
        val theme = Palette.current
        background = GradientDrawable().apply {
            cornerRadius = 18 * dp
            if (Palette.outlined) setStroke(px(1f).coerceAtLeast(1), theme.edge)
        }
        setText(R.string.touchpad_air)
        contentDescription = context.getString(R.string.touchpad_air_long)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = figtree(context, 600)
        gravity = Gravity.CENTER
        setOnClickListener {
            Buzz.click(context)
            setAir(!airOn)
        }
    }

    /** Down while the finger is, as a mouse's button. */
    @SuppressLint("ClickableViewAccessibility")
    private fun button(label: Int, right: Boolean) = TextView(context).apply {
        val theme = Palette.current
        val face = GradientDrawable().apply {
            cornerRadius = 18 * dp
            setColor(theme.buttons)
            if (Palette.outlined) setStroke(px(1f).coerceAtLeast(1), theme.edge)
        }
        setText(label)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = figtree(context, 600)
        setTextColor(theme.glyph)
        gravity = Gravity.CENTER
        background = face
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    face.setColor(theme.buttonsPressed)
                    Buzz.tick(context)
                    quietUntil = SystemClock.uptimeMillis() + PRESS_QUIET_MS
                    actions.press(right, true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    face.setColor(theme.buttons)
                    actions.press(right, false)
                }
            }
            true
        }
        setOnClickListener { // TalkBack's double tap
            actions.press(right, true)
            actions.press(right, false)
        }
    }

    private inner class Surface(context: Context, private val hint: View) : FrameLayout(context) {
        private var lastX = 0f
        private var lastY = 0f
        private var lastAt = 0L
        private var downAt = 0L
        private var travelled = 0f // dp, the fingers' way since the first came down
        private var fingers = 0 // the most at once in this touch
        private var restX = 0f // of a pixel, or of a scroll's unit, not sent yet
        private var restY = 0f
        private var dragging = false // a tap went before: the left button is down while the finger moves
        private var again = false // this touch came right after a tap, whose button is still down
        private var waiting = false // a tap's button is about to be let go
        private val letGo = Runnable {
            waiting = false
            actions.press(false, false)
        }

        override fun onInterceptTouchEvent(event: MotionEvent) = true

        @SuppressLint("ClickableViewAccessibility") // a pointing surface has no click of its own
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (hint.alpha == 1f) hint.animate().alpha(0f).setDuration(200).start()
                    // The tap's button isn't let go yet: this touch goes on from it, as a drag or a double click.
                    again = waiting
                    waiting = false
                    held = true
                    removeCallbacks(letGo)
                    downAt = event.eventTime
                    travelled = 0f
                    fingers = 1
                    restX = 0f
                    restY = 0f
                    anchor(event)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    fingers = maxOf(fingers, event.pointerCount)
                    anchor(event)
                }
                MotionEvent.ACTION_POINTER_UP -> anchor(event, without = event.actionIndex)
                MotionEvent.ACTION_MOVE -> follow(event)
                MotionEvent.ACTION_UP -> lifted(event.eventTime - downAt < TAP_MS && travelled < TAP_DP)
                MotionEvent.ACTION_CANCEL -> lifted(false)
            }
            return true
        }

        private fun lifted(tap: Boolean) {
            this@Touchpad.held = false
            quietUntil = SystemClock.uptimeMillis() + LIFT_QUIET_MS
            val held = again || dragging
            again = false
            dragging = false
            when {
                tap && fingers == 1 -> {
                    if (held) actions.press(false, false) // the first click of two ends here
                    Buzz.tick(context)
                    actions.press(false, true)
                    waiting = true
                    postDelayed(letGo, AGAIN_MS)
                }
                held -> actions.press(false, false)
            }
            if (tap && fingers == 2) {
                Buzz.tick(context)
                actions.press(true, true)
                actions.press(true, false)
            }
        }

        private fun middle(event: MotionEvent, without: Int): Pair<Float, Float> {
            var x = 0f
            var y = 0f
            var n = 0
            for (i in 0 until event.pointerCount) if (i != without) { x += event.getX(i); y += event.getY(i); n++ }
            return x / n to y / n
        }

        /** Fingers came or went: their middle jumped, the pointer must not. */
        private fun anchor(event: MotionEvent, without: Int = -1) {
            val (x, y) = middle(event, without)
            lastX = x
            lastY = y
            lastAt = event.eventTime
        }

        private fun follow(event: MotionEvent) {
            val (x, y) = middle(event, -1)
            val dx = (x - lastX) / dp
            val dy = (y - lastY) / dp
            val ms = (event.eventTime - lastAt).coerceAtLeast(1)
            anchor(event)
            val way = hypot(dx, dy)
            travelled += way
            if (travelled < STILL_DP) return // a finger that only rests or taps
            if (event.pointerCount >= 2) {
                val (sx, sy) = whole(dx * SCROLL, dy * SCROLL)
                if (sx != 0 || sy != 0) actions.scroll(sx, sy)
                return
            }
            if (fingers > 1) return // the last finger of a scroll, on its way up
            if (again) dragging = true
            // Slow is exact, fast goes further.
            val gain = 1.2f + (way / ms * 1.1f).coerceAtMost(2f)
            val (mx, my) = whole(dx * gain, dy * gain)
            if (mx != 0 || my != 0) actions.move(mx, my)
        }

        /** Whole steps to send; what is less than one waits for the next. */
        private fun whole(x: Float, y: Float): Pair<Int, Int> {
            restX += x
            restY += y
            val out = restX.toInt() to restY.toInt()
            restX -= out.first
            restY -= out.second
            return out
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(letGo) // the closing link lets go
            held = false
            waiting = false
            again = false
            dragging = false
        }
    }

    companion object {
        private const val BUTTONS = 56f
        private const val HEADER = 48f // the take's X and its messages, above the pad
        private const val PAD = 340f
        private const val WIDEST = 440f
        private const val CLOSE_MS = 180L
        private const val TAP_MS = 220L
        private const val TAP_DP = 9f
        private const val STILL_DP = 2.5f
        private const val AGAIN_MS = 190L
        private const val SCROLL = 3f // 40 dp of finger to a wheel's notch
        private const val TURN_US = 10_000 // a reading every 10 ms
        private const val PRESS_QUIET_MS = 200L
        private const val LIFT_QUIET_MS = 150L

        /**
         * Where it goes for a bubble at [circle] within [area], above [floor]: beside it, toward the middle of the screen
         * and as wide as there is room, level with it, with room over the pad for the X.
         */
        fun spot(circle: Rect, area: BubblePlacement.Box, floor: Int, dp: Float): Rect {
            val gap = (8 * dp).toInt()
            val outer = (12 * dp).toInt()
            val left = circle.centerX() > (area.left + area.right) / 2
            val widest = (WIDEST * dp).toInt()
            val from = if (left) maxOf(area.left + outer, circle.left - gap - widest) else circle.right + gap
            val to = if (left) circle.left - gap else minOf(area.right - outer, circle.right + gap + widest)
            val header = (HEADER * dp).toInt()
            val height = minOf((PAD * dp).toInt(), floor - area.top - header - 2 * gap)
            val top = (circle.centerY() - height / 2)
                .coerceAtMost(floor - gap - height).coerceAtLeast(area.top + gap + header)
            return Rect(from, top, to, top + height)
        }
    }
}
