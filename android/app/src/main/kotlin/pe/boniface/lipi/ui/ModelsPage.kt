package pe.boniface.lipi.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.ConnectivityManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pe.boniface.lipi.R
import pe.boniface.lipi.app.AppGraph
import pe.boniface.lipi.core.models.Catalog
import pe.boniface.lipi.core.models.ModelFile
import pe.boniface.lipi.engine.Hub
import pe.boniface.lipi.engine.ServerConfig
import pe.boniface.lipi.engine.ServerEngine
import pe.boniface.lipi.engine.ServerModelInfo
import pe.boniface.lipi.engine.ServerModelInfo.Place
import pe.boniface.lipi.engine.ServerModelList
import pe.boniface.lipi.engine.ServerModels
import pe.boniface.lipi.engine.ServerMode
import pe.boniface.lipi.engine.SpeechSource
import pe.boniface.lipi.models.DownloadState
import pe.boniface.lipi.models.FailReason
import pe.boniface.lipi.models.ModelDownloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whose models the page shows. */
data class ModelsOn(val phone: Boolean = false, /** A computer, through the server; the server itself when empty. */ val computer: String = "") {
    companion object {
        val SERVER = ModelsOn()
        val PHONE = ModelsOn(phone = true)
    }
}

/** What the server's side of the page knows: the list, null before the first answer; [reached] false when none came. */
data class ServerSide(
    val set: Boolean = true,
    val list: ServerModelList? = null,
    val reached: Boolean = true,
    /** The model a switch is loading now. */
    val switching: String? = null,
    /** What the last action said went wrong. */
    val problem: String? = null,
)

/** The server's models in the desktop page's groups: every one it has or can download. */
internal data class ServerGroups(val yours: List<ServerModelInfo>, val fits: List<ServerModelInfo>, val untested: List<ServerModelInfo>)

internal fun groupServerModels(models: List<ServerModelInfo>, query: String): ServerGroups {
    val words = query.trim().split(' ').filter { it.isNotEmpty() }
    val found = models.filter { m -> words.all { m.name.contains(it, ignoreCase = true) } }
    val yours = found.filter { it.place != Place.REMOTE }
    // Those that hear every language of the server's first, the recommended ones on top, then the most accurate.
    val fits = found.filter { it.place == Place.REMOTE && it.curated }
        .sortedWith(compareBy({ it.missing.size }, { !it.recommended }, { it.error ?: 99.0 }))
    return ServerGroups(yours, fits, found.filter { it.place == Place.REMOTE && !it.curated })
}

/**
 * How many English words a phone model gets wrong, in percent: the server's list has the same numbers for the same models
 * (the desktop app's catalog.json). Its speeds are a laptop's and order these models differently from a phone, so the
 * phone's rows show none.
 */
internal fun phoneError(model: ModelFile): Double? = when (model) {
    Catalog.PARAKEET_UNIFIED_Q8 -> 3.99
    Catalog.PARAKEET_TDT_V3_Q8 -> 4.83
    Catalog.CANARY_180M_FLASH_Q8 -> 5.98
    else -> null
}

/** One row of the page: [mark], [name] over [line], [grade] and, with [speed], bars for [wait], then [end] (stop or delete); [below] under it. */
@Composable
private fun ModelLine(
    name: String,
    line: String,
    lineColor: Color,
    grade: String,
    wait: Double?,
    speed: Boolean,
    selected: Boolean,
    onClick: (() -> Unit)?,
    mark: @Composable () -> Unit,
    end: @Composable () -> Unit,
    below: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(if (selected) colors.surfaceContainerHigh else Color.Transparent)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .then(if (onClick != null) Modifier.clickable(role = Role.RadioButton, onClick = onClick) else Modifier)
                .semantics { this.selected = selected }
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { mark() }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.SemiBold else null)
                Text(line, style = MaterialTheme.typography.bodySmall, color = lineColor)
            }
            GradeChip(grade)
            if (speed) SpeedBars(speedLevel(wait), measured = wait != null)
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { end() }
        }
        if (below != null) Column(Modifier.fillMaxWidth().padding(start = 46.dp, end = 12.dp, bottom = 10.dp)) { below() }
    }
}

@Composable
private fun DownloadMark() {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(24.dp).background(colors.badge, CircleShape), contentAlignment = Alignment.Center) {
        Icon(AppIcons.Download, stringResource(R.string.models_download_and_use), Modifier.size(15.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun EndButton(delete: Boolean, name: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) {
        Icon(
            if (delete) AppIcons.Delete else AppIcons.Close,
            stringResource(if (delete) R.string.models_delete_named else R.string.models_stop_named, name),
            Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The delete question, in the row itself as on the desktop. */
@Composable
private fun DeleteAsk(question: String, onCancel: () -> Unit, onDelete: () -> Unit) {
    Text(question, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onCancel) { Text(stringResource(R.string.ui_cancel)) }
        Button(onDelete, colors = destructive()) { Text(stringResource(R.string.ui_delete)) }
    }
}

@Composable
private fun sizeLabel(sizeMb: Long): String = formatSize(sizeMb * 1_048_576)

@Composable
private fun ServerRow(model: ServerModelInfo, side: ServerSide, onPick: (ServerModelInfo) -> Unit, onStop: (ServerModelInfo) -> Unit, onDelete: (ServerModelInfo) -> Unit) {
    var asking by rememberSaveable(model.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val manageable = side.list?.manageable == true
    val loading = side.switching == model.id
    val active = model.place == Place.ACTIVE
    val downloading = model.place == Place.DOWNLOADING
    val size = sizeLabel(model.sizeMb)
    val line = when {
        loading -> stringResource(R.string.models_loading)
        downloading -> stringResource(if (model.thenUse) R.string.models_downloading_then_use else R.string.models_downloading, model.percent, size)
        model.failed != null -> stringResource(R.string.models_failed, model.failed)
        else -> listOfNotNull(
            stringResource(R.string.ui_models_chosen).takeIf { active },
            stringResource(R.string.models_tag_recommended).takeIf { model.recommended && model.place == Place.REMOTE },
            stringResource(R.string.models_tag_missing).takeIf { model.missing.isNotEmpty() },
            stringResource(R.string.models_tag_live).takeIf { model.streaming },
            stringResource(R.string.models_tag_translates).takeIf { model.translates },
            size.takeIf { model.sizeMb > 0 },
        ).joinToString(" · ")
    }
    ModelLine(
        name = model.name, line = line, lineColor = if (model.failed != null && !downloading && !loading) colors.error else colors.onSurfaceVariant,
        grade = if (model.missing.isNotEmpty()) "—" else gradeLabel(model.error), wait = model.wait, speed = true, selected = active,
        onClick = { onPick(model) }.takeIf { !active && side.switching == null && !asking && !(downloading && model.thenUse) },
        mark = {
            when {
                loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                downloading -> Unit
                model.place == Place.REMOTE -> DownloadMark()
                else -> RadioButton(selected = active, onClick = null)
            }
        },
        end = {
            if (downloading) EndButton(delete = false, model.name, enabled = true) { onStop(model) }
            else if (manageable && model.place != Place.REMOTE) EndButton(delete = true, model.name, enabled = !loading) { asking = true }
        },
        below = when {
            downloading -> { { LinearProgressIndicator({ model.percent / 100f }, Modifier.fillMaxWidth()) } }
            asking -> {
                {
                    DeleteAsk(
                        stringResource(if (active) R.string.models_delete_ask_active else R.string.models_delete_ask, model.name, size),
                        onCancel = { asking = false }, onDelete = { asking = false; onDelete(model) },
                    )
                }
            }
            else -> null
        },
    )
}

@Composable
private fun PhoneRow(
    row: ModelRow, chosen: Boolean, pending: Boolean, metered: Boolean, wifiOnly: Boolean,
    onUse: (ModelFile, Boolean) -> Unit, onStop: (ModelFile) -> Unit, onDelete: (ModelFile) -> Unit, onOpenStorage: () -> Unit,
) {
    var asking by rememberSaveable(row.model.id) { mutableStateOf(false) }
    var askWifi by rememberSaveable(row.model.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val name = stringResource(modelName(row.model))
    val size = formatSize(row.model.sizeBytes)
    val state = row.state
    val ready = state == DownloadState.Ready
    val underWay = state is DownloadState.Queued || state is DownloadState.Downloading || state == DownloadState.Verifying
    val failed = state as? DownloadState.Failed
    val line = when {
        state is DownloadState.Downloading -> stringResource(R.string.models_downloading, ((downloadFraction(state) ?: 0f) * 100).toInt(), size)
        underWay -> progressLabel(state)
        failed != null -> stringResource(failLabel(failed.reason)) + " · " + stringResource(R.string.ui_models_try_again)
        else -> listOfNotNull(
            stringResource(R.string.ui_models_chosen).takeIf { chosen && ready }, modelDetail(row.model),
            stringResource(R.string.models_tag_live).takeIf { row.model.livePreview }, size,
        ).joinToString(" · ")
    }
    ModelLine(
        name = name, line = line, lineColor = if (failed != null) colors.error else colors.onSurfaceVariant,
        grade = gradeLabel(phoneError(row.model)), wait = null, speed = false, selected = chosen && ready,
        onClick = when {
            pending || asking || underWay || (chosen && ready) -> null
            ready || !(metered && wifiOnly) -> { { onUse(row.model, wifiOnly) } }
            else -> { { askWifi = true } } // a big download on mobile data asks first
        },
        mark = {
            when {
                underWay -> Unit
                ready -> RadioButton(selected = chosen, onClick = null)
                else -> DownloadMark()
            }
        },
        end = {
            if (underWay) EndButton(delete = false, name, enabled = !pending) { onStop(row.model) }
            else if (ready) EndButton(delete = true, name, enabled = !pending) { asking = true }
        },
        below = when {
            underWay -> {
                {
                    val fraction = downloadFraction(state)
                    if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                    // A Wi-Fi wait can use mobile data now instead.
                    if (state is DownloadState.Queued && state.wifiOnly && !state.retrying) {
                        FilledTonalButton({ onUse(row.model, false) }, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.ui_use_mobile_data)) }
                    }
                }
            }
            asking -> {
                {
                    DeleteAsk(
                        stringResource(if (chosen) R.string.models_delete_ask_phone else R.string.models_delete_ask, name, size),
                        onCancel = { asking = false }, onDelete = { asking = false; onDelete(row.model) },
                    )
                }
            }
            askWifi -> {
                {
                    Text(stringResource(R.string.ui_models_metered), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ askWifi = false; onUse(row.model, false) }) { Text(stringResource(R.string.ui_models_download_now)) }
                        OutlinedButton({ askWifi = false; onUse(row.model, true) }) { Text(stringResource(R.string.ui_models_wait_for_wifi)) }
                    }
                }
            }
            // No room: the remedy is outside the app.
            failed?.reason == FailReason.NOT_ENOUGH_SPACE -> { { OutlinedButton(onOpenStorage) { Text(stringResource(R.string.ui_models_open_storage)) } } }
            row.model.languages.size > 1 -> { { SupportedLanguages(row.model) } }
            else -> null
        },
    )
}

/**
 * Every speech model in one page, as on the desktop app's Models page: the server's or this phone's ([on]), each with its
 * accuracy grade and speed. A tap on one uses it, downloading it first when needed; the ✕ stops a download and the bin
 * deletes, after asking in the row.
 */
@Composable
fun ModelsPage(
    on: ModelsOn,
    onSwitch: (ModelsOn) -> Unit,
    server: ServerSide,
    onServerPick: (ServerModelInfo) -> Unit,
    onServerStop: (ServerModelInfo) -> Unit,
    onServerDelete: (ServerModelInfo) -> Unit,
    onRetry: () -> Unit,
    phone: List<ModelRow>,
    chosen: ModelFile?,
    pending: Set<ModelFile>,
    metered: Boolean,
    wifiOnly: Boolean,
    onWifiOnly: (Boolean) -> Unit,
    onPhoneUse: (ModelFile, Boolean) -> Unit,
    onPhoneStop: (ModelFile) -> Unit,
    onPhoneDelete: (ModelFile) -> Unit,
    onOpenStorage: () -> Unit,
    onBack: () -> Unit,
    /** The computers whose models can be managed, by name. */
    computers: List<String> = emptyList(),
    /** Where this phone's takes are transcribed. */
    transcribesOn: ModelsOn? = null,
    onTranscribeOn: (ModelsOn) -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    var legend by rememberSaveable { mutableStateOf(false) }
    if (legend) GradeLegend { legend = false }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = MAX_CONTENT_WIDTH),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "title") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onBack) { Icon(AppIcons.ArrowBack, stringResource(R.string.welcome_back)) }
                    Text(
                        stringResource(R.string.ui_models_title), Modifier.weight(1f).semantics { heading() }.padding(start = 4.dp),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    IconButton({ legend = true }) { Icon(AppIcons.Info, stringResource(R.string.models_legend)) }
                }
            }
            item(key = "whose") { Whose(listOf(ModelsOn.SERVER) + computers.map { ModelsOn(computer = it) } + ModelsOn.PHONE, on, onSwitch) }
            if (transcribesOn != null && (on.phone || server.set)) item(key = "here") {
                if (on == transcribesOn) Note(stringResource(R.string.models_transcribes_here), MaterialTheme.colorScheme.onSurface)
                else FilledTonalButton({ onTranscribeOn(on) }, Modifier.padding(horizontal = 12.dp)) { Text(stringResource(R.string.models_transcribe_here)) }
            }
            if (!on.phone) serverItems(on.computer, server, query, { query = it }, onServerPick, onServerStop, onServerDelete, onRetry)
            else {
                item(key = "phone-note") { Note(stringResource(R.string.models_phone_note)) }
                items(phone, key = { "phone:" + it.model.id }) { row ->
                    PhoneRow(row, row.model == chosen, row.model in pending, metered, wifiOnly, onPhoneUse, onPhoneStop, onPhoneDelete, onOpenStorage)
                }
                item(key = "wifi") { Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp)) { WifiOnlyRow(wifiOnly, onWifiOnly) } }
            }
        }
    }
}

private fun LazyListScope.serverItems(
    computer: String, server: ServerSide, query: String, onQuery: (String) -> Unit,
    onPick: (ServerModelInfo) -> Unit, onStop: (ServerModelInfo) -> Unit, onDelete: (ServerModelInfo) -> Unit, onRetry: () -> Unit,
) {
    val list = server.list
    when {
        !server.set -> { item(key = "unset") { Note(stringResource(R.string.models_server_unset)) }; return }
        list == null && !server.reached -> {
            item(key = "away") {
                Column {
                    Note(away(computer))
                    TextButton(onRetry, Modifier.padding(start = 4.dp)) { Text(stringResource(R.string.ui_models_try_again)) }
                }
            }
            return
        }
        list == null -> {
            item(key = "asking") { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            return
        }
    }
    item(key = "server-note") { 
        Note(
            if (computer.isNotEmpty()) stringResource(R.string.models_computer_note, computer)
            else stringResource(if (list.manageable) R.string.models_server_note else R.string.models_server_older),
        )
    }
    if (!server.reached) item(key = "lost") { Note(away(computer), MaterialTheme.colorScheme.error) }
    server.problem?.let { problem -> item(key = "problem") { Note(problem, MaterialTheme.colorScheme.error) } }
    val groups = groupServerModels(list.models, query)
    if (list.manageable) {
        item(key = "search") {
            OutlinedTextField(
                query, onQuery, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), singleLine = true,
                placeholder = { Text(stringResource(R.string.models_search)) }, leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                trailingIcon = if (query.isEmpty()) null else { { IconButton({ onQuery("") }) { Icon(AppIcons.Close, stringResource(R.string.models_search_clear)) } } },
            )
        }
    }
    fun group(title: Int, models: List<ServerModelInfo>, note: Int? = null) {
        if (models.isEmpty()) return
        item(key = "group:$title") { SectionLabel(title, Modifier.padding(start = 8.dp), note?.let { stringResource(it) }) }
        items(models, key = { "server:" + it.id }) { ServerRow(it, server, onPick, onStop, onDelete) }
    }
    if (computer.isEmpty()) group(R.string.models_on_server, groups.yours)
    else if (groups.yours.isNotEmpty()) {
        item(key = "group:computer") { SectionLabel(stringResource(R.string.models_on_computer, computer), Modifier.padding(start = 8.dp)) }
        items(groups.yours, key = { "server:" + it.id }) { ServerRow(it, server, onPick, onStop, onDelete) }
    }
    group(R.string.models_for_your_languages, groups.fits)
    group(R.string.models_untested, groups.untested, R.string.models_untested_note)
    if (query.isNotBlank() && groups.yours.isEmpty() && groups.fits.isEmpty() && groups.untested.isEmpty()) {
        item(key = "nothing") { Note(stringResource(R.string.models_no_match, query.trim())) }
    }
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = color)

@Composable
private fun away(computer: String) =
    if (computer.isEmpty()) stringResource(R.string.lipi_server_failed) else stringResource(R.string.models_computer_away, computer)

/** Server | each computer | This phone. */
@Composable
private fun Whose(options: List<ModelsOn>, on: ModelsOn, onSwitch: (ModelsOn) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().padding(12.dp).background(colors.surfaceContainerHigh, shape).padding(4.dp)) {
        for (option in options) {
            val here = option == on
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(if (here) colors.chosen else Color.Transparent)
                    .clickable(role = Role.Tab) { onSwitch(option) }.semantics { selected = here },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (option.phone) stringResource(R.string.models_tab_phone) else option.computer.ifEmpty { stringResource(R.string.models_tab_server) },
                    Modifier.padding(horizontal = 6.dp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge, color = if (here) colors.onChosen else colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** Wires [ModelsPage] to the server and to [ModelDownloads]; the phone's [chosen] model and a switch ([onUse]) are MainActivity's. */
@Composable
fun ModelsRoute(onBack: () -> Unit, chosen: ModelFile?, onUse: (ModelFile, Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)

    fun transcribes() = if (ServerMode.transcribes()) ModelsOn(computer = AppGraph.settings.speechComputer) else ModelsOn.PHONE
    var transcribesOn by remember { mutableStateOf(transcribes()) }
    var on by remember { mutableStateOf(transcribesOn) }
    var runners by remember { mutableStateOf(Hub.runners) }
    LaunchedEffect(Unit) {
        while (true) {
            Hub.refresh(everyMs = 2_000)
            runners = Hub.runners
            delay(5_000)
        }
    }
    val config = remember(on) { ServerConfig(AppGraph.settings.serverUrl.trim(), AppGraph.settings.serverKey.trim()).on(on.computer) }
    var side by remember(on) { mutableStateOf(ServerSide(set = config.usable)) }
    var asked by remember { mutableIntStateOf(0) } // counts up to ask at once
    LaunchedEffect(on, asked) {
        while (!on.phone && config.usable) {
            val list = ServerModels.list(config)
            side = side.copy(list = list ?: side.list, reached = list != null)
            // Another device may change it too; a download is followed closely.
            delay(if (list?.models?.any { it.place == Place.DOWNLOADING } == true) 1_000 else 8_000)
        }
    }
    val switchFailed = stringResource(R.string.lipi_server_model_failed)
    val actionFailed = stringResource(R.string.models_action_failed)
    fun act(call: suspend () -> String?) {
        scope.launch {
            side = side.copy(problem = null)
            val problem = call()
            side = side.copy(switching = null, problem = problem?.ifEmpty { actionFailed })
            asked++
        }
    }

    var metered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        metered = withContext(Dispatchers.IO) { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false }
    }
    var wifiOnly by remember { mutableStateOf(AppGraph.settings.wifiOnly) }
    // Catalog.all never changes, so each model's collector keeps its place in the composition.
    val rows = Catalog.all.mapNotNull { model ->
        val state = remember(model) { ModelDownloads.state(context, model) }.collectAsState(initial = null).value
        state?.let { ModelRow(model, it) }
    }
    // Cancel and delete write a tombstone before they return: off the main thread, with the model's buttons held meanwhile.
    var pending by remember { mutableStateOf(emptySet<ModelFile>()) }
    fun offMain(model: ModelFile, call: () -> Boolean) {
        if (model in pending) return
        pending = pending + model
        scope.launch {
            val done = withContext(Dispatchers.IO) { call() }
            pending = pending - model
            if (!done) Toast.makeText(context, R.string.ui_models_in_use, Toast.LENGTH_SHORT).show()
        }
    }

    ModelsPage(
        on = on, onSwitch = { on = it },
        server = side,
        onServerPick = { model ->
            if (model.place == Place.READY) {
                side = side.copy(switching = model.id)
                act { if (ServerEngine.selectModel(config, model.id)) null else switchFailed }
            } else {
                act { ServerModels.downloadAndUse(config, model.id) }
            }
        },
        onServerStop = { model -> act { ServerModels.cancel(config, model.id) } },
        onServerDelete = { model -> act { ServerModels.delete(config, model.id) } },
        onRetry = { side = side.copy(reached = true); asked++ },
        phone = rows, chosen = chosen, pending = pending, metered = metered, wifiOnly = wifiOnly,
        onWifiOnly = { AppGraph.settings.wifiOnly = it; wifiOnly = it },
        onPhoneUse = onUse,
        onPhoneStop = { model -> offMain(model) { ModelDownloads.cancel(context, model); true } },
        onPhoneDelete = { model -> offMain(model) { ModelDownloads.delete(context, model) } },
        onOpenStorage = {
            try {
                context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                Log.w("Lipi", "no_activity storage")
            }
        },
        onBack = onBack,
        // The computers shown or chosen stay while they are off.
        computers = (runners + on.computer + transcribesOn.computer).filter { it.isNotEmpty() }.distinct().sorted(),
        transcribesOn = transcribesOn,
        onTranscribeOn = { place ->
            val settings = AppGraph.settings
            if (place.phone) settings.speechSource = SpeechSource.PHONE
            else {
                if (settings.speechSource == SpeechSource.PHONE) settings.speechSource = SpeechSource.SERVER_FIRST
                settings.speechComputer = place.computer
            }
            transcribesOn = transcribes()
        },
    )
}
