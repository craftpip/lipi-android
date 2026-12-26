package pe.boniface.lipi.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import pe.boniface.lipi.a11y.PhoneCamera
import pe.boniface.lipi.a11y.PointerWay
import pe.boniface.lipi.app.AppGraph

/** Settings > Devices > Mouse: what moves the computer's pointer. The camera is asked for when it is picked, not before. */
@Composable
fun MouseSection() {
    if (!AppGraph.initialized) return // host tests draw the screen without the app graph
    val context = LocalContext.current
    val settings = AppGraph.settings
    var way by remember { mutableStateOf(PointerWay.chosen(settings.pointerWay, context)) }
    var denied by remember { mutableStateOf(way == PointerWay.CAMERA && !PhoneCamera.allowed(context)) }
    fun pick(picked: PointerWay) {
        way = picked
        settings.pointerWay = picked.name
        settings.airMouse = picked != PointerWay.TOUCHPAD // picked to be used: the Air button starts lit
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) pick(PointerWay.CAMERA)
    }
    SectionLabel(R.string.ui_mouse_title, note = stringResource(R.string.ui_mouse_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (each in PointerWay.entries) {
                val works = remember(each) { each.works(context) }
                Way(each, works, chosen = each == way) {
                    if (each == PointerWay.CAMERA && !PhoneCamera.allowed(context)) ask.launch(Manifest.permission.CAMERA)
                    else {
                        denied = false
                        pick(each)
                    }
                }
            }
            if (denied) {
                Text(stringResource(R.string.ui_mouse_camera_denied), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = {
                    val page = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    runCatching { context.startActivity(page) }
                }) { Text(stringResource(R.string.ui_mouse_camera_settings)) }
            }
        }
    }
}

@Composable
private fun Way(way: PointerWay, works: Boolean, chosen: Boolean, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().alpha(if (works) 1f else 0.5f)
            .selectable(selected = chosen, enabled = works, role = Role.RadioButton, onClick = onPick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = chosen, onClick = null, enabled = works)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(stringResource(title(way)), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (works) note(way) else missing(way)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@StringRes
private fun title(way: PointerWay) = when (way) {
    PointerWay.TOUCHPAD -> R.string.ui_mouse_touchpad
    PointerWay.GYRO -> R.string.ui_mouse_gyro
    PointerWay.ACCEL -> R.string.ui_mouse_accel
    PointerWay.GYRO_ACCEL -> R.string.ui_mouse_both
    PointerWay.CAMERA -> R.string.ui_mouse_camera
}

@StringRes
private fun note(way: PointerWay) = when (way) {
    PointerWay.TOUCHPAD -> R.string.ui_mouse_touchpad_note
    PointerWay.GYRO -> R.string.ui_mouse_gyro_note
    PointerWay.ACCEL -> R.string.ui_mouse_accel_note
    PointerWay.GYRO_ACCEL -> R.string.ui_mouse_both_note
    PointerWay.CAMERA -> R.string.ui_mouse_camera_note
}

@StringRes
private fun missing(way: PointerWay) = when (way) {
    PointerWay.GYRO, PointerWay.GYRO_ACCEL -> R.string.ui_mouse_no_gyro
    else -> R.string.ui_mouse_missing
}
