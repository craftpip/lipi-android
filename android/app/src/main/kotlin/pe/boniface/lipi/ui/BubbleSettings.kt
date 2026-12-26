package pe.boniface.lipi.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import pe.boniface.lipi.app.AppGraph
import pe.boniface.lipi.core.session.BubbleStyle
import pe.boniface.lipi.core.session.PreviewPlace
import kotlin.math.roundToInt

/**
 * Settings > Appearance > Bubble: a preview of the bubble idle and listening at [style], its colours, outline, size,
 * how transparent it is while idle, Reset to recommended, and how it shows the voice. Each change reaches the floating
 * bubble at once.
 */
@Composable
fun BubbleLookSection(
    style: BubbleStyle, onStyle: (BubbleStyle) -> Unit,
    voiceLook: pe.boniface.lipi.core.session.VoiceLook = pe.boniface.lipi.core.session.VoiceLook.DEFAULT,
    onVoiceLook: (pe.boniface.lipi.core.session.VoiceLook) -> Unit = {},
    colors: pe.boniface.lipi.core.session.Palette = pe.boniface.lipi.core.session.Palette.DEFAULT,
    onColors: (pe.boniface.lipi.core.session.Palette) -> Unit = {},
    outline: Boolean = false,
    onOutline: (Boolean) -> Unit = {},
) {
    BubblePreview(style, colors, outline)
    PaletteChooser(colors, onColors)
    // An outline keeps the bubble and its buttons apart from the content behind them.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(outline, role = Role.Switch, onValueChange = onOutline).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ui_bubble_outline), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.ui_bubble_outline_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(outline, onCheckedChange = null)
    }
    Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ui_bubble_size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.ui_bubble_size_value, style.artDp), style = MaterialTheme.typography.titleMedium)
    }
    // Any size in 2 dp steps; the bubble on screen follows the thumb.
    Slider(
        value = style.artDp.toFloat(),
        onValueChange = { value ->
            val dp = ((value / BubbleStyle.STEP_DP).roundToInt() * BubbleStyle.STEP_DP).coerceIn(BubbleStyle.MIN_DP, BubbleStyle.MAX_DP)
            if (dp != style.artDp) onStyle(style.copy(size = BubbleStyle.sizeFor(dp), dp = dp))
        },
        valueRange = BubbleStyle.MIN_DP.toFloat()..BubbleStyle.MAX_DP.toFloat(),
    )

    // Shown as transparency: 0% (solid) to 70%, the other way round from the stored opacity (100 to 30%).
    val transparency = BubbleStyle.MAX_OPACITY - style.opacity
    Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.ui_bubble_transparency), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.ui_bubble_transparency_value, transparency), style = MaterialTheme.typography.titleMedium)
    }
    // Whole 5% steps, on a plain track (step marks would crowd it). TalkBack hears the percent itself, not where the thumb
    // sits in the range.
    val label = stringResource(R.string.ui_bubble_transparency)
    val spoken = stringResource(R.string.ui_bubble_transparency_spoken, transparency)
    Slider(
        value = transparency.toFloat(),
        onValueChange = { value ->
            (BubbleStyle.MAX_OPACITY - (value / 5).roundToInt() * 5).let { if (it != style.opacity) onStyle(style.copy(opacity = it)) }
        },
        modifier = Modifier.semantics { contentDescription = label; stateDescription = spoken },
        valueRange = 0f..(BubbleStyle.MAX_OPACITY - BubbleStyle.MIN_OPACITY).toFloat(),
    )
    Text(
        stringResource(R.string.ui_bubble_transparency_note, BubbleStyle.MAX_OPACITY - BubbleStyle.RECOMMENDED.opacity),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton({ onStyle(BubbleStyle.RECOMMENDED) }, Modifier.padding(top = 4.dp), enabled = style != BubbleStyle.RECOMMENDED) {
        Icon(AppIcons.Refresh, contentDescription = null, Modifier.size(18.dp))
        Text(stringResource(R.string.ui_bubble_reset), Modifier.padding(start = 6.dp))
    }

    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    VoiceLookChooser(voiceLook, onVoiceLook, colors)
}

/**
 * Settings > Bubble controls: the volume keys, then its position: where it is ([placed]: dropped by the owner, else
 * beside the keyboard), Snap to screen edge, tucking away and Reset position.
 */
@Composable
fun BubbleControlsSection(
    placed: Boolean, snap: Boolean, onSnap: (Boolean) -> Unit, onResetPosition: () -> Unit,
    volumeKeys: Boolean = true,
    onVolumeKeys: (Boolean) -> Unit = {},
    tuck: Boolean = true,
    onTuck: (Boolean) -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(volumeKeys, role = Role.Switch, onValueChange = onVolumeKeys).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ui_bubble_volume_keys), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.ui_bubble_volume_keys_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(volumeKeys, onCheckedChange = null)
    }

    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(R.string.ui_bubble_position), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(if (placed) R.string.ui_bubble_position_placed else R.string.ui_bubble_position_auto),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(snap, role = Role.Switch, onValueChange = onSnap).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ui_bubble_snap), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.ui_bubble_snap_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(snap, onCheckedChange = null) // the row takes the tap
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(tuck, role = Role.Switch, onValueChange = onTuck).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ui_bubble_tuck), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.ui_bubble_tuck_note), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(tuck, onCheckedChange = null)
    }
    TextButton(onResetPosition, enabled = placed) {
        Icon(AppIcons.Refresh, contentDescription = null, Modifier.size(18.dp))
        Text(stringResource(R.string.ui_bubble_position_reset), Modifier.padding(start = 6.dp))
    }
}

/** The bubble over a bit of app content, idle (at the opacity) and listening (always solid), at the chosen size. */
@Composable
private fun BubblePreview(style: BubbleStyle, colors: pe.boniface.lipi.core.session.Palette, outline: Boolean = false) {
    val description = stringResource(R.string.ui_bubble_preview, sizeName(style.size), BubbleStyle.MAX_OPACITY - style.opacity)
    Row(Modifier.clearAndSetSemantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PreviewPane(R.string.ui_bubble_idle, false, colors, outline, style, style.opacity / 100f, Modifier.weight(1f))
        PreviewPane(R.string.ui_bubble_listening, true, colors, outline, style, 1f, Modifier.weight(1f))
    }
}

@Composable
private fun PreviewPane(label: Int, listening: Boolean, bubble: pe.boniface.lipi.core.session.Palette, outline: Boolean, style: BubbleStyle, alpha: Float, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(124.dp).clip(MaterialTheme.shapes.medium).background(colors.surfaceContainerHigh)) {
            // Lines of text behind the bubble, so what the opacity lets through shows.
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                for (width in listOf(1f, 0.9f, 1f, 0.75f, 0.95f, 0.6f)) {
                    Box(Modifier.fillMaxWidth(width).height(8.dp).clip(MaterialTheme.shapes.extraLarge).background(colors.onSurfaceVariant.copy(alpha = 0.3f)))
                }
            }
            BubbleArt(listening, bubble, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).size(style.artDp.dp).alpha(alpha), outline = outline)
        }
        Text(
            stringResource(label), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun sizeName(size: BubbleStyle.Size): String = stringResource(
    when (size) {
        BubbleStyle.Size.SMALL -> R.string.ui_bubble_small
        BubbleStyle.Size.MEDIUM -> R.string.ui_bubble_medium
        BubbleStyle.Size.LARGE -> R.string.ui_bubble_large
        BubbleStyle.Size.EXTRA_LARGE -> R.string.ui_bubble_extra_large
    },
)


/**
 * The bubble as the screen draws it, in [colors]: the disc (200 of the art's 256 units) with the pencil; listening, the
 * red ring outside a thin gap.
 */
@Composable
fun BubbleArt(listening: Boolean, colors: pe.boniface.lipi.core.session.Palette, modifier: Modifier, outline: Boolean = false) {
    Box(modifier, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val r = size.minDimension * 100f / 256
            drawCircle(androidx.compose.ui.graphics.Color(colors.accent), r)
            if (outline) {
                val w = 1.dp.toPx()
                drawCircle(androidx.compose.ui.graphics.Color(colors.edge), r - w / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
            }
            if (listening) drawCircle(
                androidx.compose.ui.graphics.Color(colors.ring), r * 78f / 68, style = androidx.compose.ui.graphics.drawscope.Stroke(r * 8f / 68),
            )
        }
        Icon(
            painterResource(R.drawable.ic_bubble_pen), null, Modifier.fillMaxSize(100f / 256),
            tint = androidx.compose.ui.graphics.Color(colors.mark),
        )
    }
}

/** Settings > Bubble > Bubble theme: per theme, its bubble and a bit of its buttons; the chosen one ringed. */
@Composable
private fun PaletteChooser(chosen: pe.boniface.lipi.core.session.Palette, onChoose: (pe.boniface.lipi.core.session.Palette) -> Unit) {
    Text(stringResource(R.string.ui_bubble_colors), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
    pe.boniface.lipi.core.session.Palette.entries.chunked(5).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { c ->
                val selected = c == chosen
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.weight(1f).clip(shape)
                        .border(
                            if (selected) 2.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape,
                        )
                        .selectable(selected, role = Role.RadioButton) { onChoose(c) }
                        .semantics { contentDescription = c.name.lowercase().replaceFirstChar { it.uppercase() } }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // A bit of its buttons: the ink capsule with two glyphs in the mark.
                    Row(
                        Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color(c.buttons))
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for (glyph in listOf(R.drawable.ic_ctl_enter, R.drawable.ic_ctl_backspace)) Icon(
                            painterResource(glyph), null, Modifier.size(12.dp), tint = androidx.compose.ui.graphics.Color(c.glyph),
                        )
                    }
                    BubbleArt(false, c, Modifier.size(40.dp))
                }
            }
            repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
