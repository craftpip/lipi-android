package io.github.kabrapratik28.thumbfree.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kabrapratik28.thumbfree.R
import io.github.kabrapratik28.thumbfree.core.session.VoiceLook
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Settings > Bubble > While you talk: one tile per [VoiceLook], each a small listening bubble moving with a made-up
 * voice, the chosen one outlined. A tap chooses; the bubble on screen takes it at once.
 */
@Composable
fun VoiceLookChooser(chosen: VoiceLook, onChoose: (VoiceLook) -> Unit, colors: io.github.kabrapratik28.thumbfree.core.session.Palette = io.github.kabrapratik28.thumbfree.core.session.Palette.DEFAULT) {
    Text(stringResource(R.string.ui_voice_look), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(R.string.ui_voice_look_note), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val still = animationsOff()
    val loop = rememberInfiniteTransition(label = "voice")
    val moving by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val t = if (still) 0.3f else moving
    VoiceLook.entries.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { look -> Tile(look, look == chosen, t, colors, Modifier.weight(1f)) { onChoose(look) } }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Tile(look: VoiceLook, selected: Boolean, t: Float, colors: io.github.kabrapratik28.thumbfree.core.session.Palette, modifier: Modifier, onClick: () -> Unit) {
    val disc = Color(colors.accent)
    val mark = Color(colors.mark)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            // A made-up voice: words with pauses, so each look shows both loud and quiet.
            val level = (0.5f + 0.5f * sin(t * 2 * PI.toFloat() * 7)) * (0.35f + 0.65f * abs(sin(t * 2 * PI.toFloat() * 2)))
            val now = t * 6000f
            Canvas(Modifier.size(64.dp)) { drawLook(look, level, now, disc, mark, Color(colors.ring)) }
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

/** The listening bubble in [look], as BubbleView draws it: the red ring, the green disc and the voice. */
private fun DrawScope.drawLook(look: VoiceLook, level: Float, now: Float, disc: Color, mark: Color, ring: Color) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension / 2 / 1.25f // room for the red ring outside the disc
    drawCircle(ring, r * 78f / 68, c, style = Stroke(r * 8f / 68))
    val swell = if (look == VoiceLook.PULSE) 1f + 0.12f * level else 1f
    drawCircle(disc, r * swell, c)
    when (look) {
        VoiceLook.RING -> {
            val rr = r * 16f / 18.75f
            drawArc(
                mark, -90f, 360 * level, false, Offset(c.x - rr, c.y - rr), Size(2 * rr, 2 * rr),
                style = Stroke(r * 3f / 18.75f, cap = StrokeCap.Round),
            )
        }
        VoiceLook.BARS -> {
            val u = 2 * r / 68
            val rest = floatArrayOf(14f, 29f, 20f, 11f)
            val x0 = c.x - (4 * 6 + 3 * 5) * u / 2
            for (i in rest.indices) {
                val beat = 0.5f + 0.5f * sin(now / 120f + i * 1.9f)
                val h = 6 * u + rest[i] / 29f * 40 * u * sqrt(level).coerceAtMost(1f) * (0.55f + 0.45f * beat)
                drawRoundRect(mark, Offset(x0 + i * 11 * u, c.y - h / 2), Size(6 * u, h), CornerRadius(3 * u))
            }
        }
        VoiceLook.WAVE -> {
            val span = r * 0.72f
            val amp = r * (0.03f + 0.62f * sqrt(level).coerceAtMost(1f))
            val path = Path()
            var x = -span
            while (x <= span) {
                val fade = 1f - (x / span) * (x / span)
                val y = c.y + amp * fade * sin(x / span * 3.2f * PI.toFloat() + now / 160f)
                if (x == -span) path.moveTo(c.x + x, y) else path.lineTo(c.x + x, y)
                x += span / 24
            }
            drawPath(path, mark, style = Stroke(r * 0.11f, cap = StrokeCap.Round))
        }
        VoiceLook.BLOB -> {
            // As the bubble: the orb, breathing and swelling with the made-up voice.
            val loud = sqrt(level).coerceAtMost(1f)
            val t = now / 1000f
            val breath = 0.5f + 0.5f * sin(t * 1.6f)
            val size = r * (0.36f + 0.05f * breath + 0.3f * loud)
            fun shape(base: Float, wob: Float, tt: Float, dx: Float, dy: Float) = Path().apply {
                val n = 16
                val xs = FloatArray(n); val ys = FloatArray(n)
                for (k in 0 until n) {
                    val a = k * 2 * PI.toFloat() / n
                    val rr = base + wob * (sin(2 * a + tt) + 0.7f * sin(3 * a - tt * 1.3f + 1f))
                    xs[k] = c.x + dx + rr * kotlin.math.cos(a); ys[k] = c.y + dy + rr * sin(a)
                }
                moveTo((xs[n - 1] + xs[0]) / 2, (ys[n - 1] + ys[0]) / 2)
                for (k in 0 until n) {
                    val j = (k + 1) % n
                    quadraticTo(xs[k], ys[k], (xs[k] + xs[j]) / 2, (ys[k] + ys[j]) / 2)
                }
                close()
            }
            drawCircle(
                Brush.radialGradient(0.55f to mark.copy(alpha = 0.35f + 0.25f * loud), 1f to Color.Transparent, center = c, radius = size * 1.45f),
                size * 1.45f, c,
            )
            drawPath(
                shape(size, r * (0.012f + 0.09f * loud), t * 0.9f, 0f, 0f),
                Brush.radialGradient(0f to mark, 0.6f to mark.copy(alpha = 0.85f), 1f to mark.copy(alpha = 0.55f), center = c, radius = size * 1.1f),
            )
            val hx = r * 0.1f * kotlin.math.cos(t * 0.7f)
            val hy = r * 0.1f * sin(t * 0.9f) - size * 0.15f
            drawPath(
                shape(size * 0.5f, r * (0.01f + 0.05f * loud), t * 1.1f + 2f, hx, hy),
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent), Offset(c.x + hx, c.y + hy), size * 0.55f),
            )
        }
        VoiceLook.PULSE -> {
            drawCircle(Brush.radialGradient(listOf(mark.copy(alpha = 0.9f * level), Color.Transparent), c, r), r * (0.7f + 0.3f * level), c)
            val w = r * (0.04f + 0.14f * level)
            drawCircle(mark, r * (1f + 0.12f * level) - w / 2, c, style = Stroke(w))
        }
        VoiceLook.NONE -> Unit
    }
}
