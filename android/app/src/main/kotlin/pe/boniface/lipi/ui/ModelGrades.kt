package pe.boniface.lipi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import kotlin.math.pow

// The desktop app's grade chip and speed bars (its GradeChip, SpeedBars and @handy-computer/models' accuracyGrade), on
// the same scale, so a model reads the same on both.

/** The words a model may get wrong, in percent, for each letter; F beyond the last. */
private val CEILINGS = listOf('A' to 5.0, 'B' to 10.0, 'C' to 20.0, 'D' to 30.0)
private val SUB_GRADE_STEP = Math.cbrt(2.0) // a letter's three thirds, evenly spaced by ratio

/** "A+", "B", "C−"; "?" when it isn't measured. */
internal fun gradeLabel(error: Double?): String {
    if (error == null) return "?"
    val (letter, ceiling) = CEILINGS.firstOrNull { error < it.second } ?: return "F"
    if (letter == 'D') return "D"
    return letter + when {
        error < ceiling / SUB_GRADE_STEP.pow(2) -> "+"
        error < ceiling / SUB_GRADE_STEP -> ""
        else -> "−"
    }
}

/** How many of the four bars a wait earns: four under 2 seconds, three under 3.5, two under 7.5, one under 20. */
internal fun speedLevel(wait: Double?): Int = if (wait == null) 0 else listOf(2.0, 3.5, 7.5, 20.0).count { wait < it }

/** A model's accuracy: [label] in a chip, filled for A, lighter for B, outlined below. "—" misses a language. */
@Composable
internal fun GradeChip(label: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(7.dp)
    val (fill, line, ink) = when (label.first()) {
        'A' -> Triple(colors.onSurface, Color.Transparent, colors.surface)
        'B' -> Triple(colors.outlineVariant, Color.Transparent, colors.onSurface)
        'C', 'D' -> Triple(Color.Transparent, colors.outline, colors.onSurface)
        'F' -> Triple(Color.Transparent, Color.Transparent, colors.onSurface)
        else -> Triple(Color.Transparent, Color.Transparent, colors.onSurfaceVariant)
    }
    val spoken = when (label) {
        "?" -> stringResource(R.string.models_not_measured)
        "—" -> stringResource(R.string.models_misses_language)
        else -> stringResource(R.string.models_accuracy_is, label)
    }
    Box(
        modifier.widthIn(min = 32.dp).background(fill, shape).border(1.dp, line, shape).padding(horizontal = 6.dp, vertical = 3.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = ink, maxLines = 1)
    }
}

/** A model's speed: four rising bars, [level] of them filled. */
@Composable
internal fun SpeedBars(level: Int, modifier: Modifier = Modifier, measured: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val spoken = if (measured) stringArrayResource(R.array.models_speed_words)[level] else stringResource(R.string.models_speed_not_measured)
    Row(
        modifier.height(14.dp).clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom,
    ) {
        for (bar in 0 until 4) {
            Box(
                Modifier.width(4.dp).height((5 + 3 * bar).dp)
                    .background(if (bar < level) colors.onSurfaceVariant else colors.outlineVariant, RoundedCornerShape(1.dp)),
            )
        }
    }
}

/** The "?" beside the list: the whole grade and speed scale. */
@Composable
internal fun GradeLegend(onDismiss: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.models_legend_close)) } },
        title = { Text(stringResource(R.string.models_legend)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.models_accuracy), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.models_accuracy_note), color = quiet)
                LegendLine("A", stringResource(R.string.models_band_under_percent, 5))
                LegendLine("B", stringResource(R.string.models_band_percent, 5, 10))
                LegendLine("C", stringResource(R.string.models_band_percent, 10, 20))
                LegendLine("D", stringResource(R.string.models_band_percent, 20, 30))
                LegendLine("F", stringResource(R.string.models_band_over_percent, 30))
                Text(stringResource(R.string.models_speed), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.models_speed_note), color = quiet)
                val bands = stringArrayResource(R.array.models_speed_bands)
                for (level in 4 downTo 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) { SpeedBars(level) }
                        Text(bands[4 - level], color = quiet)
                    }
                }
                Text(stringResource(R.string.models_marks), Modifier.padding(top = 8.dp), color = quiet)
            }
        },
    )
}

@Composable
private fun LegendLine(letter: String, band: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GradeChip(letter, Modifier.width(36.dp))
        Text(band, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
