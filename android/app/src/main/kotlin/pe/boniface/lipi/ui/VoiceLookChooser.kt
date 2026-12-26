package pe.boniface.lipi.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import pe.boniface.lipi.core.audio.Voice
import pe.boniface.lipi.core.session.VoiceLook
import pe.boniface.lipi.core.session.VoiceMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Settings > Bubble > While you talk: one tile per [VoiceLook], each a small listening bubble moving with a made-up
 * voice, the chosen one outlined. A tap chooses; the bubble on screen takes it at once.
 */
@Composable
fun VoiceLookChooser(chosen: VoiceLook, onChoose: (VoiceLook) -> Unit, colors: pe.boniface.lipi.core.session.Palette = pe.boniface.lipi.core.session.Palette.DEFAULT) {
    Text(stringResource(R.string.ui_voice_look), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(R.string.ui_voice_look_note), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val still = animationsOff()
    // The voice's time, 0 to 1 over 6 s. The tiles read it only while they draw, so a frame redraws six small pictures and
    // builds nothing again; it stands still while the tiles are scrolled out of sight.
    val time = remember { mutableFloatStateOf(0.3f) }
    var inSight by remember { mutableStateOf(false) }
    LaunchedEffect(still, inSight) {
        if (still) time.floatValue = 0.3f
        else if (inSight) while (true) withInfiniteAnimationFrameMillis { time.floatValue = (it % 6000) / 6000f }
    }
    Column(Modifier.onGloballyPositioned { inSight = it.boundsInWindow().height > 0f }) {
        VoiceLook.entries.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { look -> Tile(look, look == chosen, { time.floatValue }, colors, still, Modifier.weight(1f)) { onChoose(look) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(look: VoiceLook, selected: Boolean, time: () -> Float, colors: pe.boniface.lipi.core.session.Palette, still: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val disc = Color(colors.accent)
    val mark = Color(colors.mark)
    val shape = RoundedCornerShape(18.dp)
    val motion = remember { VoiceMotion() }
    val drawnAt = remember { longArrayOf(0L) }
    Column(
        modifier.clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(64.dp)) {
                // A made-up voice: words with pauses, their hums, vowels and s sounds taking turns.
                val t = time() * 2 * PI.toFloat()
                val word = abs(sin(t * 2)).let { if (it < 0.25f) 0f else it }
                fun sound(times: Int, at: Float) = word * (0.5f + 0.5f * sin(t * times + at)).let { it * it }
                val now = System.nanoTime() / 1_000_000
                val voice = Voice(word * (0.55f + 0.45f * sin(t * 9)), sound(9, 0f), sound(9, 1.7f), sound(13, 3f), sound(7, 4.6f))
                motion.follow(voice, (now - drawnAt[0]).coerceIn(0, 100).toFloat(), still)
                drawnAt[0] = now
                drawLook(look, motion, disc, mark, Color(colors.ring))
            }
            if (!look.hidesPencil) Icon(painterResource(R.drawable.ic_bubble_pen), null, Modifier.size(18.dp), tint = mark)
        }
        Text(
            stringResource(
                when (look) {
                    VoiceLook.RING -> R.string.ui_voice_ring
                    VoiceLook.BARS -> R.string.ui_voice_bars
                    VoiceLook.WAVE -> R.string.ui_voice_wave
                    VoiceLook.BLOB -> R.string.ui_voice_blob
                    VoiceLook.PULSE -> R.string.ui_voice_pulse
                    VoiceLook.NONE -> R.string.ui_voice_none
                },
            ),
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** The listening bubble in [look], as BubbleView draws it: the red ring, the disc and the voice as [voice] moves it. */
private fun DrawScope.drawLook(look: VoiceLook, voice: VoiceMotion, disc: Color, mark: Color, ring: Color) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension / 2 / 1.25f // room for the red ring outside the disc
    drawCircle(ring, r * 78f / 68, c, style = Stroke(r * 8f / 68))
    val swell = if (look == VoiceLook.PULSE) 1f + 0.07f * voice.level else 1f
    drawCircle(disc, r * swell, c)
    when (look) {
        VoiceLook.RING -> {
            val rr = r * 16f / 18.75f
            drawArc(
                mark, -90f, 360 * voice.level, false, Offset(c.x - rr, c.y - rr), Size(2 * rr, 2 * rr),
                style = Stroke(r * 3f / 18.75f, cap = StrokeCap.Round),
            )
        }
        VoiceLook.BARS -> {
            val u = 2 * r / 68
            val x0 = c.x - (4 * 6 + 3 * 5) * u / 2
            for (i in 0 until VoiceMotion.BARS) {
                val h = (6 + 38 * voice.bar(i)) * u
                drawRoundRect(mark, Offset(x0 + i * 11 * u, c.y - h / 2), Size(6 * u, h), CornerRadius(3 * u))
            }
        }
        VoiceLook.WAVE -> {
            val span = r * 0.76f
            val path = Path()
            for (k in 0..72) {
                val x = k / 36f - 1f
                val y = c.y + r * voice.wave(x)
                if (k == 0) path.moveTo(c.x + x * span, y) else path.lineTo(c.x + x * span, y)
            }
            drawPath(path, mark, style = Stroke(r * 0.1f, cap = StrokeCap.Round))
        }
        VoiceLook.BLOB -> for (layer in 2 downTo 0) {
            val path = Path()
            for (k in 0 until 80) {
                val a = k * 2 * PI.toFloat() / 80
                val edge = r * voice.blob(a, layer)
                if (k == 0) path.moveTo(c.x + edge * cos(a), c.y + edge * sin(a)) else path.lineTo(c.x + edge * cos(a), c.y + edge * sin(a))
            }
            path.close()
            drawPath(path, mark.copy(alpha = VoiceMotion.shade(layer)))
        }
        VoiceLook.PULSE -> {
            drawCircle(mark, r * (0.14f + 0.28f * voice.pulse(0)), c)
            for (i in 1..2) drawCircle(mark, r * (0.32f + 0.26f * i), c, style = Stroke(r * (0.02f + 0.13f * voice.pulse(i))))
        }
        VoiceLook.NONE -> Unit
    }
}
