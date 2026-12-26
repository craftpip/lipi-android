package pe.boniface.lipi.ui

import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import pe.boniface.lipi.core.models.ModelFile
import pe.boniface.lipi.models.DownloadState
import pe.boniface.lipi.models.FailReason
import java.util.Locale

data class ModelRow(val model: ModelFile, val state: DownloadState)

/** Decimal units, rounded: under 1,000,000,000 bytes "<n> MB", else "<n.n> GB". */
fun formatSize(bytes: Long): String {
    if (bytes < 1_000_000_000L) return "${(bytes + 500_000) / 1_000_000} MB"
    return "%.1f GB".format(Locale.ROOT, bytes / 1_000_000_000.0)
}

/** "Download on Wi-Fi only", a switch row (Settings.wifiOnly). */
@Composable
fun WifiOnlyRow(wifiOnly: Boolean, onWifiOnly: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(wifiOnly, role = Role.Switch, onValueChange = onWifiOnly),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(AppIcons.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ui_wifi_only), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.ui_wifi_only_body), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(wifiOnly, onCheckedChange = null) // the row takes the tap
    }
}

/** How far a download is, 0 to 1; null while it waits or the file is checked (the bar then runs without a value). */
internal fun downloadFraction(state: DownloadState): Float? =
    (state as? DownloadState.Downloading)?.let { if (it.total > 0) (it.bytes.toFloat() / it.total).coerceIn(0f, 1f) else 0f }

@Composable
internal fun progressLabel(state: DownloadState): String = when (state) {
    is DownloadState.Queued -> stringResource(
        when {
            state.retrying -> R.string.ui_models_retrying
            state.wifiOnly -> R.string.ui_models_waiting_for_wifi
            else -> R.string.ui_models_waiting_for_network
        },
    )
    is DownloadState.Downloading -> "${if (state.total > 0) (state.bytes * 100 / state.total).coerceIn(0, 100) else 0}%"
    else -> stringResource(R.string.ui_models_verifying)
}

@StringRes
internal fun failLabel(reason: FailReason): Int = when (reason) {
    FailReason.NO_INTERNET -> R.string.ui_models_failed_no_internet
    FailReason.NOT_ENOUGH_SPACE -> R.string.ui_models_failed_no_space
    FailReason.INTERRUPTED -> R.string.ui_models_failed_interrupted
    FailReason.FILE_CHECK_FAILED -> R.string.ui_models_failed_check
}
