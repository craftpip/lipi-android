package io.github.kabrapratik28.thumbfree.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kabrapratik28.thumbfree.R
import kotlinx.coroutines.launch

/** The tutorial's steps, in the order they are taught: each a title, a sentence or two, and its moving picture. */
internal enum class TutorialStep(val title: Int, val body: Int) {
    SHOW(R.string.tutorial_show_title, R.string.tutorial_show_body),
    HOLD(R.string.tutorial_hold_title, R.string.tutorial_hold_body),
    HOLD_CANCEL(R.string.tutorial_hold_cancel_title, R.string.tutorial_hold_cancel_body),
    TAP(R.string.tutorial_tap_title, R.string.tutorial_tap_body),
    TAP_CANCEL(R.string.tutorial_tap_cancel_title, R.string.tutorial_tap_cancel_body),
    WRITE(R.string.tutorial_write_title, R.string.tutorial_write_body),
    ENTER(R.string.tutorial_enter_title, R.string.tutorial_enter_body),
    DELETE(R.string.tutorial_delete_title, R.string.tutorial_delete_body),
}

/**
 * How to use the bubble, one step a page: show the buttons, a quick take and its cancel, a long take and its cancel,
 * Write, Enter and Delete. Each page loops a small picture of a finger on the bubble and the field it types into.
 * Opened from Home and Settings; [onClose] goes back.
 */
@Composable
fun TutorialScreen(onClose: () -> Unit) {
    val steps = TutorialStep.entries
    val pager = rememberPagerState { steps.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.tutorial_title), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
            )
            TextButton(onClick = onClose) { Text(stringResource(R.string.tutorial_close)) }
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
            val step = steps[page]
            Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
                Surface(
                    Modifier.fillMaxWidth().height(260.dp), shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    val picture = stringResource(R.string.tutorial_picture)
                    Box(Modifier.semantics { contentDescription = picture }, contentAlignment = Alignment.Center) {
                        Picture(step, playing = pager.currentPage == page)
                    }
                }
                Text(
                    stringResource(R.string.tutorial_step, page + 1, steps.size), Modifier.padding(top = 20.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary,
                )
                Text(stringResource(step.title), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(step.body), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
        // The page dots, then Back and Next (Done on the last page).
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
            steps.indices.forEach { i ->
                Box(
                    Modifier.padding(3.dp).size(if (i == pager.currentPage) 10.dp else 7.dp).clip(CircleShape).background(
                        if (i == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pager.currentPage > 0) {
                TextButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) {
                    Text(stringResource(R.string.tutorial_back))
                }
            }
            Spacer(Modifier.weight(1f))
            val last = pager.currentPage == steps.lastIndex
            Button(onClick = { if (last) onClose() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                Text(stringResource(if (last) R.string.tutorial_done else R.string.tutorial_next))
            }
        }
    }
}

/** What the picture shows at one moment of its loop. */
private data class Frame(
    val finger: Pair<Float, Float>? = null, // where the finger is, in the picture's dp; null when it is away
    val down: Boolean = false,
    val controls: Float = 0f, // how far the buttons have come in
    val listening: Boolean = false,
    val stop: Boolean = false, // a long take's square in place of the pencil
    val cancel: Boolean = false, // the X beside the bubble
    val pressed: Control? = null,
    val field: String = "",
    val sent: String? = null,
)

private enum class Control { DEVICE, DELETE, WRITE, ENTER }

// The picture's layout, in dp: 300 by 232, the field on the left, the bubble and its buttons on the right.
private const val W = 300f
private const val H = 232f
private const val BX = 236f
private const val BY = 116f
private const val B = 40f // the bubble's disc, and each button's circle
private val AT = mapOf(
    Control.DEVICE to (BX to BY - 88f), Control.DELETE to (BX to BY - 48f),
    Control.WRITE to (BX to BY + 48f), Control.ENTER to (BX to BY + 88f),
)
private val BUBBLE = BX to BY
private val CANCEL = BX - 46f to BY

private fun Float.within(from: Float, to: Float) = this >= from && this < to

/** Each step's loop, [t] from 0 to 1. */
private fun frame(step: TutorialStep, t: Float, said: String, write: String, enter: String, delete: String): Frame = when (step) {
    TutorialStep.SHOW -> Frame(
        finger = BUBBLE.takeIf { t.within(0.05f, 0.3f) || t.within(0.57f, 0.82f) },
        down = t.within(0.10f, 0.14f) || t.within(0.20f, 0.24f) || t.within(0.62f, 0.66f) || t.within(0.72f, 0.76f),
        controls = when {
            t < 0.26f -> 0f
            t < 0.34f -> (t - 0.26f) / 0.08f
            t < 0.78f -> 1f
            t < 0.86f -> 1f - (t - 0.78f) / 0.08f
            else -> 0f
        },
    )
    TutorialStep.HOLD -> Frame(
        finger = BUBBLE.takeIf { t.within(0.08f, 0.75f) },
        down = t.within(0.12f, 0.66f), listening = t.within(0.12f, 0.66f),
        field = if (t >= 0.7f) said else "",
    )
    TutorialStep.HOLD_CANCEL -> {
        val slide = ((t - 0.38f) / 0.2f).coerceIn(0f, 1f) * 84f
        Frame(
            finger = (BX - slide to BY).takeIf { t.within(0.08f, 0.72f) },
            down = t.within(0.12f, 0.62f), listening = t.within(0.12f, 0.56f),
        )
    }
    TutorialStep.TAP -> Frame(
        finger = BUBBLE.takeIf { t.within(0.05f, 0.2f) || t.within(0.6f, 0.76f) },
        down = t.within(0.10f, 0.14f) || t.within(0.66f, 0.70f),
        listening = t.within(0.14f, 0.70f), stop = t.within(0.14f, 0.70f),
        field = if (t >= 0.74f) said else "",
    )
    TutorialStep.TAP_CANCEL -> {
        val toX = ((t - 0.45f) / 0.1f).coerceIn(0f, 1f)
        Frame(
            finger = (BX - (BX - CANCEL.first) * toX to BY).takeIf { t.within(0.05f, 0.2f) || t.within(0.42f, 0.7f) },
            down = t.within(0.10f, 0.14f) || t.within(0.60f, 0.64f),
            listening = t.within(0.14f, 0.62f), stop = t.within(0.14f, 0.62f), cancel = t.within(0.14f, 0.62f),
        )
    }
    TutorialStep.WRITE -> Frame(
        finger = AT[Control.WRITE].takeIf { t.within(0.34f, 0.6f) }, down = t.within(0.42f, 0.46f),
        pressed = Control.WRITE.takeIf { t.within(0.42f, 0.46f) },
        controls = 1f, listening = true, stop = true, field = if (t >= 0.46f) write else "",
    )
    TutorialStep.ENTER -> Frame(
        finger = AT[Control.ENTER].takeIf { t.within(0.34f, 0.6f) }, down = t.within(0.42f, 0.46f),
        pressed = Control.ENTER.takeIf { t.within(0.42f, 0.46f) },
        controls = 1f, listening = true, stop = true,
        field = if (t.within(0.46f, 0.54f)) enter else "", sent = enter.takeIf { t >= 0.54f },
    )
    TutorialStep.DELETE -> {
        val words = delete.split(' ')
        val gone = (if (t >= 0.34f) 1 else 0) + (if (t >= 0.64f) 1 else 0)
        Frame(
            finger = AT[Control.DELETE].takeIf { t.within(0.22f, 0.76f) },
            down = t.within(0.30f, 0.34f) || t.within(0.60f, 0.64f),
            pressed = Control.DELETE.takeIf { t.within(0.30f, 0.34f) || t.within(0.60f, 0.64f) },
            controls = 1f, field = words.dropLast(gone).joinToString(" "),
        )
    }
}

/** One step's moving picture: plays while its page shows, still (at its middle) with animations off. */
@Composable
private fun Picture(step: TutorialStep, playing: Boolean) {
    val still = animationsOff()
    val loop = rememberInfiniteTransition(label = "tutorial")
    val moving by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val t = if (still || !playing) 0.5f else moving
    val f = frame(
        step, t, stringResource(R.string.tutorial_sample_said), stringResource(R.string.tutorial_sample_write),
        stringResource(R.string.tutorial_sample_enter), stringResource(R.string.tutorial_sample_delete),
    )
    Box(Modifier.size(W.dp, H.dp)) {
        Field(f)
        Controls(f)
        Bubble(f)
        if (f.cancel) Spot(CANCEL.first, CANCEL.second, 30f) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(painterResource(android.R.drawable.ic_menu_close_clear_cancel), null, Modifier.size(20.dp), tint = Ink)
            }
        }
        f.finger?.let { (x, y) -> Finger(x, y, f.down) }
    }
}

/** A thing of [size] dp centred on ([x], [y]) in the picture. */
@Composable
private fun Spot(x: Float, y: Float, size: Float, content: @Composable BoxScope.() -> Unit) =
    Box(Modifier.offset((x - size / 2).dp, (y - size / 2).dp).size(size.dp), contentAlignment = Alignment.Center, content = content)

/** The text field the words go into, with a sent message above it once Enter sends. */
@Composable
private fun Field(f: Frame) {
    f.sent?.let {
        Box(
            Modifier.offset(56.dp, 44.dp).width(132.dp).clip(RoundedCornerShape(16.dp)).background(Leaf)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) { Text(it, color = Lime, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    Row(
        Modifier.offset(8.dp, 96.dp).size(180.dp, 44.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(f.field, color = Ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Box(Modifier.padding(start = 2.dp).size(2.dp, 18.dp).background(RecordingRed)) // the cursor
    }
}

/** The two capsules of round buttons above and below the bubble. */
@Composable
private fun Controls(f: Frame) {
    if (f.controls <= 0f) return
    for ((top, pair) in listOf(BY - 108f to listOf(Control.DEVICE, Control.DELETE), BY + 28f to listOf(Control.WRITE, Control.ENTER))) {
        Column(
            Modifier.offset((BX - B / 2).dp, top.dp).alpha(f.controls).clip(RoundedCornerShape((B / 2).dp)).background(Ink),
        ) {
            for (control in pair) {
                Box(
                    Modifier.size(B.dp).clip(CircleShape).background(if (f.pressed == control) Pressed else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    val icon = when (control) {
                        Control.DEVICE -> R.drawable.ic_dev_phone
                        Control.DELETE -> R.drawable.ic_ctl_backspace
                        Control.WRITE -> R.drawable.ic_ctl_write
                        Control.ENTER -> R.drawable.ic_ctl_enter
                    }
                    Icon(painterResource(icon), null, Modifier.size(20.dp), tint = Lime)
                }
            }
        }
    }
}

/** The bubble: the green disc with the lime pencil, a red ring outside while it listens, a square in a long take. */
@Composable
private fun Bubble(f: Frame) {
    val pressed = f.down && f.finger == BUBBLE
    if (f.listening) Spot(BX, BY, 50f) { Box(Modifier.size(50.dp).border(2.5.dp, RecordingRed, CircleShape)) }
    Spot(BX, BY, B) {
        Box(Modifier.size(B.dp).scale(if (pressed) 0.8f else 1f).clip(CircleShape).background(Leaf), contentAlignment = Alignment.Center) {
            if (f.stop) Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Lime))
            else Icon(painterResource(R.drawable.ic_bubble_pen), null, Modifier.size(20.dp), tint = Lime)
        }
    }
}

private val Pressed = Color(0xFF1E4A37)

/**
 * A thumb, coming in from the lower right, its tip on ([x], [y]). Pressing, it sinks a little and a ripple rings the
 * tip. Ink with a white edge and a pale nail, so it shows on the light card and on the dark buttons alike.
 */
@Composable
private fun Finger(x: Float, y: Float, down: Boolean) {
    if (down) Spot(x, y, 30f) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f)).border(2.dp, Color.White, CircleShape))
    }
    val sink = if (down) 2.5f else 0f
    // The canvas is 60 by 60 with the tip at its top left quarter; the thumb runs down and right from it.
    androidx.compose.foundation.Canvas(Modifier.offset((x - 14).dp, (y - 12 + sink).dp).size(60.dp)) {
        val u = size.width / 60f
        rotate(-35f, pivot = androidx.compose.ui.geometry.Offset(14 * u, 12 * u)) {
            val left = 14 * u - 11 * u
            val top = 12 * u - 4 * u
            val body = androidx.compose.ui.geometry.Size(22 * u, 64 * u)
            val round = androidx.compose.ui.geometry.CornerRadius(11 * u)
            drawRoundRect(Color.White, androidx.compose.ui.geometry.Offset(left - 2 * u, top - 2 * u),
                androidx.compose.ui.geometry.Size(body.width + 4 * u, body.height + 4 * u), androidx.compose.ui.geometry.CornerRadius(13 * u))
            drawRoundRect(Ink, androidx.compose.ui.geometry.Offset(left, top), body, round)
            // The nail, near the tip.
            drawRoundRect(
                Color.White.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(left + 5 * u, top + 4 * u),
                androidx.compose.ui.geometry.Size(12 * u, 14 * u), androidx.compose.ui.geometry.CornerRadius(6 * u),
            )
        }
    }
}
