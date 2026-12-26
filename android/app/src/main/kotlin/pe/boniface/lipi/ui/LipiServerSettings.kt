package pe.boniface.lipi.ui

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
import pe.boniface.lipi.data.DeviceLooks
import pe.boniface.lipi.engine.Hub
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
import pe.boniface.lipi.a11y.DictationAccessibilityService
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import pe.boniface.lipi.app.AppGraph
import pe.boniface.lipi.engine.ServerConfig
import pe.boniface.lipi.engine.ServerEngine
import pe.boniface.lipi.engine.SpeechSource
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch

/**
 * Settings > Speech: where takes are transcribed (the server with the phone as backup, the server alone, or the phone
 * alone), the live words, and the server's address and this phone's device key with a test. Its models are on [ModelsPage]. Reads and writes [AppGraph.settings] directly.
 */
@Composable
fun SpeechSourceSection() {
    if (!AppGraph.initialized) return // host tests draw the screen without the app graph
    val settings = AppGraph.settings
    var source by remember { mutableStateOf(settings.speechSource) }
    var computer by remember { mutableStateOf(settings.speechComputer) }
    var runners by remember { mutableStateOf(Hub.runners) }
    LaunchedEffect(Unit) {
        while (true) {
            Hub.refresh(everyMs = 2_000)
            runners = Hub.runners
            delay(5_000)
        }
    }
    var live by remember { mutableStateOf(settings.serverLiveWords) }
    fun saved() = ServerConfig(settings.serverUrl.trim(), settings.serverKey.trim())

    SectionLabel(R.string.lipi_speech_title, note = stringResource(R.string.lipi_speech_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.lipi_source_title), style = MaterialTheme.typography.titleMedium)
            fun pick(to: SpeechSource, on: String) {
                source = to
                computer = on
                settings.speechSource = to
                settings.speechComputer = on
            }
            // Off the phone: with it as backup or not, as last chosen.
            val away = if (source == SpeechSource.SERVER_ONLY) SpeechSource.SERVER_ONLY else SpeechSource.SERVER_FIRST
            val onPhone = source == SpeechSource.PHONE
            Place(stringResource(R.string.lipi_source_server), stringResource(R.string.lipi_source_server_note), !onPhone && computer.isEmpty()) { pick(away, "") }
            // The chosen computer stays listed while it is off.
            for (name in (runners + listOf(computer).filter { it.isNotEmpty() }).distinct().sorted()) {
                val note = if (name in runners) R.string.lipi_source_computer_note else R.string.lipi_source_computer_off
                Place(name, stringResource(note), !onPhone && computer == name) { pick(away, name) }
            }
            Place(stringResource(R.string.lipi_source_phone), stringResource(R.string.lipi_source_phone_note), onPhone) { pick(SpeechSource.PHONE, computer) }
            if (!onPhone) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(stringResource(R.string.lipi_source_backup), stringResource(R.string.lipi_source_backup_note), source == SpeechSource.SERVER_FIRST) {
                    pick(if (it) SpeechSource.SERVER_FIRST else SpeechSource.SERVER_ONLY, computer)
                }
            }
            if (saved().usable && source != SpeechSource.PHONE) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(stringResource(R.string.lipi_live_words), stringResource(R.string.lipi_live_words_note), live) {
                    live = it
                    settings.serverLiveWords = it
                }
            }
        }
    }
}

/** Settings > Server and computers: the server's address and this phone's device key, with a test. */
@Composable
fun ServerSection() {
    if (!AppGraph.initialized) return
    val settings = AppGraph.settings
    var url by remember { mutableStateOf(settings.serverUrl) }
    var key by remember { mutableStateOf(settings.serverKey) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val okText = stringResource(R.string.lipi_server_ok)
    val failText = stringResource(R.string.lipi_server_failed)

    fun saved() = ServerConfig(settings.serverUrl.trim(), settings.serverKey.trim())
    suspend fun refresh() {
        result = ServerEngine.models(saved())?.firstOrNull { it.selected }?.let { okText.format(it.name) } ?: failText
    }
    LaunchedEffect(Unit) { if (saved().usable) refresh() }

    SectionLabel(R.string.lipi_server_title, note = stringResource(R.string.lipi_server_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; result = null },
                label = { Text(stringResource(R.string.lipi_server_address)) },
                placeholder = { Text("http://192.168.1.10:8350") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; result = null },
                label = { Text(stringResource(R.string.lipi_server_key)) },
                supportingText = { Text(stringResource(R.string.lipi_server_key_note)) },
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
            }) { Text(stringResource(R.string.lipi_server_connect)) }
            result?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The phone and the computers the bubble types on: Settings > Server and computers, under the server. */
@Composable
fun ComputersSection() {
    if (!AppGraph.initialized) return
    DevicesSection()
}

/** The bubble's vibration, its always-on switch and its Android permission: Settings > Bubble, under its look. */
@Composable
fun BubblePermissionSection() {
    if (!AppGraph.initialized) return
    AccessibilityShortcut()
}

/** One place to transcribe on. */
@Composable
private fun Place(name: String, note: String, chosen: Boolean, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected = chosen, role = Role.RadioButton, onClick = onPick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = chosen, onClick = null)
        TwoLines(name, note, Modifier.padding(start = 12.dp).weight(1f))
    }
}

/** A switch whose whole row takes the tap. */
@Composable
private fun SwitchRow(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TwoLines(title, note, Modifier.weight(1f))
        Switch(on, onCheckedChange = null)
    }
}

@Composable
private fun TwoLines(title: String, note: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Each target's icon and label: the phone, and the computers the Lipi server knows now. The bubble shows the target's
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
    SectionLabel(R.string.lipi_devices_title, note = stringResource(R.string.lipi_devices_note))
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
            label = { Text(if (name == DeviceLooks.PHONE) stringResource(R.string.lipi_devices_phone) else name) },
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
    SectionLabel(R.string.lipi_server_bubble_title, note = stringResource(R.string.lipi_server_bubble_note))
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            var buzz by remember { mutableStateOf(AppGraph.settings.buttonVibration) }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.lipi_button_vibration), Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = buzz, onCheckedChange = {
                    buzz = it
                    AppGraph.settings.buttonVibration = it
                })
            }
            var always by remember { mutableStateOf(AppGraph.settings.bubbleAlways) }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.lipi_bubble_always), Modifier.weight(1f))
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
            }) { Text(stringResource(R.string.lipi_server_bubble_open)) }
        }
    }
}
