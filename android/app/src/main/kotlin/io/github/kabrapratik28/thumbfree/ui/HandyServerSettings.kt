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
import io.github.kabrapratik28.thumbfree.engine.SpeechSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch

/**
 * Settings > Speech: where takes are transcribed (the server with the phone as backup, the server alone, or the phone
 * alone), the server's address and this phone's device key with a test, the model the server runs (picked here, it
 * changes the server for every device), and the live words. Reads and writes [AppGraph.settings] directly.
 */
@Composable
fun HandyServerSection() {
    if (!AppGraph.initialized) return // host tests draw the screen without the app graph
    val settings = AppGraph.settings
    var source by remember { mutableStateOf(settings.speechSource) }
    var url by remember { mutableStateOf(settings.serverUrl) }
    var key by remember { mutableStateOf(settings.serverKey) }
    var live by remember { mutableStateOf(settings.serverLiveWords) }
    var result by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf<List<ServerEngine.Companion.ServerModel>?>(null) }
    var switching by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val okText = stringResource(R.string.handy_server_ok)
    val failText = stringResource(R.string.handy_server_failed)
    val switchFailText = stringResource(R.string.handy_server_model_failed)

    fun saved() = ServerConfig(settings.serverUrl.trim(), settings.serverKey.trim())
    suspend fun refresh() {
        models = ServerEngine.models(saved())
        result = models?.firstOrNull { it.selected }?.let { okText.format(it.name) } ?: failText
    }
    LaunchedEffect(Unit) { if (saved().usable) refresh() }

    SectionLabel(R.string.handy_speech_title, note = stringResource(R.string.handy_speech_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.handy_source_title), style = MaterialTheme.typography.titleMedium)
            for (option in SpeechSource.entries) {
                Row(
                    Modifier.fillMaxWidth().selectable(selected = option == source, role = Role.RadioButton, onClick = {
                        source = option
                        settings.speechSource = option
                    }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = option == source, onClick = null)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(stringResource(sourceName(option)), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(sourceNote(option)), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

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
                placeholder = { Text("http://192.168.1.10:8350") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; result = null },
                label = { Text(stringResource(R.string.handy_server_key)) },
                supportingText = { Text(stringResource(R.string.handy_server_key_note)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = {
                // One step: save, then check it, which also fetches the server's models.
                settings.serverUrl = url.trim()
                settings.serverKey = key.trim()
                result = null
                scope.launch { refresh() }
            }) { Text(stringResource(R.string.handy_server_connect)) }
            result?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    val list = models
    if (list != null && list.isNotEmpty()) {
        SectionLabel(R.string.handy_server_model_title, note = stringResource(R.string.handy_server_model_note))
        Card(
            Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (model in list) {
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            selected = model.selected, enabled = switching == null, role = Role.RadioButton,
                            onClick = {
                                if (model.selected) return@selectable
                                switching = model.id
                                scope.launch {
                                    val ok = ServerEngine.selectModel(saved(), model.id)
                                    switching = null
                                    if (ok) refresh() else result = switchFailText
                                }
                            },
                        ).padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (switching == model.id) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else RadioButton(selected = model.selected, onClick = null)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(model.name, style = MaterialTheme.typography.bodyLarge)
                            if (model.streaming) Text(
                                stringResource(R.string.handy_server_model_live), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.handy_live_words), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.handy_live_words_note), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    androidx.compose.material3.Switch(checked = live, onCheckedChange = {
                        live = it
                        settings.serverLiveWords = it
                    })
                }
            }
        }
    }
}

/** The computers the bubble types on, and the bubble's permission; after the phone's model in Settings. */
@Composable
fun ComputersSection() {
    if (!AppGraph.initialized) return
    DevicesSection()
    AccessibilityShortcut()
}

private fun sourceName(source: SpeechSource) = when (source) {
    SpeechSource.SERVER_FIRST -> R.string.handy_source_server_first
    SpeechSource.SERVER_ONLY -> R.string.handy_source_server_only
    SpeechSource.PHONE -> R.string.handy_source_phone
}

private fun sourceNote(source: SpeechSource) = when (source) {
    SpeechSource.SERVER_FIRST -> R.string.handy_source_server_first_note
    SpeechSource.SERVER_ONLY -> R.string.handy_source_server_only_note
    SpeechSource.PHONE -> R.string.handy_source_phone_note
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
            var buzz by remember { mutableStateOf(AppGraph.settings.buttonVibration) }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.handy_button_vibration), Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = buzz, onCheckedChange = {
                    buzz = it
                    AppGraph.settings.buttonVibration = it
                })
            }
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
