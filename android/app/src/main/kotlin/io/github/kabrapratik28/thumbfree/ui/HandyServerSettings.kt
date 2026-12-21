package io.github.kabrapratik28.thumbfree.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.LaunchedEffect
import io.github.kabrapratik28.thumbfree.data.DeviceLooks
import io.github.kabrapratik28.thumbfree.engine.Hub
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import android.content.ComponentName
import io.github.kabrapratik28.thumbfree.a11y.DictationAccessibilityService
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kabrapratik28.thumbfree.R
import io.github.kabrapratik28.thumbfree.app.AppGraph
import io.github.kabrapratik28.thumbfree.engine.ServerConfig
import io.github.kabrapratik28.thumbfree.engine.ServerEngine
import kotlinx.coroutines.launch

/**
 * Settings for the owner's Handy server: its address and this phone's device key. Empty address: every take runs on
 * the phone, as before. Reads and writes [AppGraph.settings] directly, so the settings screen needs one line for it.
 */
@Composable
fun HandyServerSection() {
    if (!AppGraph.initialized) return // host tests draw the screen without the app graph
    val settings = AppGraph.settings
    var url by remember { mutableStateOf(settings.serverUrl) }
    var key by remember { mutableStateOf(settings.serverKey) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val savedText = stringResource(R.string.handy_server_saved)
    val okText = stringResource(R.string.handy_server_ok)
    val failText = stringResource(R.string.handy_server_failed)

    SectionLabel(R.string.handy_server_title, note = stringResource(R.string.handy_server_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; result = null },
                label = { Text(stringResource(R.string.handy_server_address)) },
                placeholder = { Text("http://10.69.1.164:8350") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; result = null },
                label = { Text(stringResource(R.string.handy_server_key)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = {
                    settings.serverUrl = url.trim()
                    settings.serverKey = key.trim()
                    result = savedText
                }) { Text(stringResource(R.string.handy_server_save)) }
                OutlinedButton(onClick = {
                    val config = ServerConfig(url.trim(), key.trim())
                    scope.launch {
                        val model = ServerEngine.check(config)
                        result = if (model != null) okText.format(model) else failText
                    }
                }) { Text(stringResource(R.string.handy_server_test)) }
            }
            result?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    DevicesSection()
    AccessibilityShortcut()
}

/**
 * Each target's icon and label: the phone, and the computers the Handy server knows now. The bubble shows the target's
 * icon, and a hold lists the targets by icon and label.
 */
@Composable
private fun DevicesSection() {
    val looks = remember { DeviceLooks(AppGraph.settings) }
    var names by remember { mutableStateOf(listOf(DeviceLooks.PHONE) + Hub.devices) }
    LaunchedEffect(Unit) {
        Hub.refresh(everyMs = 0)
        names = listOf(DeviceLooks.PHONE) + Hub.devices
    }
    SectionLabel(R.string.handy_devices_title, note = stringResource(R.string.handy_devices_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (name in names) DeviceRow(name, looks)
        }
    }
}

@Composable
private fun DeviceRow(name: String, looks: DeviceLooks) {
    var look by remember(name) { mutableStateOf(looks.of(name)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = look.label,
            onValueChange = { label ->
                look = look.copy(label = label)
                looks.set(name, look)
            },
            label = { Text(if (name == DeviceLooks.PHONE) stringResource(R.string.handy_devices_phone) else name) },
            leadingIcon = { Icon(painterResource(DeviceLooks.drawable(look.icon)), contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((icon, drawable) in DeviceLooks.ICONS) {
                FilterChip(
                    selected = icon == look.icon,
                    onClick = {
                        look = look.copy(icon = icon)
                        looks.set(name, look)
                    },
                    label = { Icon(painterResource(drawable), contentDescription = icon) },
                )
            }
        }
    }
}

/** A shortcut to Android's Accessibility settings, where the bubble's switch lives, at any time and not only on first run. */
@Composable
private fun AccessibilityShortcut() {
    val context = LocalContext.current
    SectionLabel(R.string.handy_server_bubble_title, note = stringResource(R.string.handy_server_bubble_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            var always by remember { mutableStateOf(AppGraph.settings.bubbleAlways) }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.handy_bubble_always), Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = always, onCheckedChange = {
                    always = it
                    AppGraph.settings.bubbleAlways = it
                })
            }
            OutlinedButton(onClick = {
                val service = ComponentName(context, DictationAccessibilityService::class.java)
                openAccessibilitySettings(service) { intent ->
                    runCatching { context.startActivity(intent) }.isSuccess
                }
            }) { Text(stringResource(R.string.handy_server_bubble_open)) }
        }
    }
}
