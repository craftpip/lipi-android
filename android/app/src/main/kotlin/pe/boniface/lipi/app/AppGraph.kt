package pe.boniface.lipi.app

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import pe.boniface.lipi.a11y.DictationAccessibilityService
import pe.boniface.lipi.audio.AudioRecordSource
import pe.boniface.lipi.audio.AudioSource
import pe.boniface.lipi.audio.ForegroundHooks
import pe.boniface.lipi.audio.SoundPlayer
import pe.boniface.lipi.core.models.ModelLeases
import pe.boniface.lipi.core.models.ModelStore
import pe.boniface.lipi.core.models.ThreadPolicy
import pe.boniface.lipi.data.HistoryDb
import pe.boniface.lipi.data.Recovery
import pe.boniface.lipi.data.Settings
import pe.boniface.lipi.engine.Engine
import pe.boniface.lipi.engine.RemoteEngine
import pe.boniface.lipi.engine.ServerConfig
import pe.boniface.lipi.engine.ServerEngine
import pe.boniface.lipi.engine.ServerLink
import pe.boniface.lipi.engine.ServerMode
import pe.boniface.lipi.engine.TranscriptionQueue
import pe.boniface.lipi.models.ModelDownloads
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The main process's objects, built once by LipiApp. The home screen reads controller, history, modelStore and settings. */
object AppGraph {
    lateinit var controller: DictationController
    lateinit var history: HistoryDb
    lateinit var modelStore: ModelStore
    lateinit var settings: Settings
    lateinit var queue: TranscriptionQueue
    lateinit var ports: AndroidPorts

    /** The process's one RemoteEngine (one per process): the queue's transcribes and the live preview's stream. */
    lateinit var engine: Engine

    /** The start and stop sounds: the ports play each Sound effect through it, from the saved settings. */
    lateinit var sounds: SoundPlayer

    /** Takes hold the model they use, and a delete must have it free. */
    var leases = ModelLeases()

    private val version = MutableStateFlow(0)

    /** Bumped after every committed history write; the home screen collects it and reloads. */
    val historyVersion: StateFlow<Int> = version.asStateFlow()

    private val moves = MutableStateFlow(0)

    /** Bumped when the owner drops the bubble somewhere new; Settings > Bubble collects it for Reset position. */
    val bubbleMoves: StateFlow<Int> = moves.asStateFlow()

    internal fun bubbleMoved() = moves.update { it + 1 }

    /** Tests replace it before a take starts. */
    @Volatile var audioSourceFactory: (Context) -> AudioSource = { AudioRecordSource(it) }

    var initialized = false
        private set

    /** Main process only (LipiApp); a second call does nothing. */
    fun init(app: Application) {
        if (initialized) return
        history = HistoryDb(app)
        modelStore = ModelStore(File(app.filesDir, "models"))
        // Finishes a model cancel or delete that the last process accepted but died before finishing.
        ModelDownloads.reconcile(app)
        // Starts loading the file in the background. Nothing in init reads it on main, which would wait for the disk.
        settings = Settings(app.getSharedPreferences("settings", Context.MODE_PRIVATE))
        // The Application, not an activity: the player keeps its context for the life of the process.
        sounds = SoundPlayer(app) { settings.soundCues }
        // With the sounds on, their two files load once init is done, so the first take's sounds don't wait for a
        // decode. Posted, so its read of the settings comes after their load has had a head start.
        Handler(Looper.getMainLooper()).post { sounds.prepare(settings.soundCues) }
        // The owner's Lipi server first, when set; the phone's own engine otherwise and as the fallback.
        ServerMode.isSet = { ServerConfig(settings.serverUrl.trim(), settings.serverKey).usable }
        ServerMode.source = { settings.speechSource }
        ServerMode.liveWords = { settings.serverLiveWords }
        engine = ServerEngine(RemoteEngine(app), onlyServer = { settings.speechSource == pe.boniface.lipi.engine.SpeechSource.SERVER_ONLY }) {
            speechServer.takeIf { ServerMode.transcribes() }
        }
        ServerLink.onMobile = {
            val net = app.getSystemService(android.net.ConnectivityManager::class.java)
            // A VPN counts as what it runs over.
            net.getNetworkCapabilities(net.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }
        ports = AndroidPorts(app)
        controller = DictationController(ports, SystemClock::elapsedRealtime, customWords = { settings.customWords })
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        // A new model file takes seconds to hash. That happens here, ahead of the first take and on the queue's own
        // thread, not on the history thread: a take waits at most 500 ms for its row.
        worker.launch { runCatching { modelStore.status(settings.model) } }
        queue = TranscriptionQueue(
            engine,
            worker,
            modelPath = ports::modelPath,
            // A cap: :engine counts the fast CPUs its own cpuset allows (EngineService.load), since this process's can
            // differ.
            threads = { ThreadPolicy.MAX_THREADS },
            listener = ports,
            language = ports::language,
            beforeTranscribe = ports::awaitPreviewEnded,
        )
        DictationAccessibilityService.listener = ports
        ForegroundHooks.listener = ports
        // First on the history thread, so the first take and the first history load (which waits on db.barrier())
        // come after it: a take the process died in shows INTERRUPTED, never "In progress".
        ports.db.write { Recovery.run(history, app.filesDir) }
        ports.db.write { history.applyRetention(settings.retention, System.currentTimeMillis(), app.filesDir) }
        initialized = true
    }

    /** Where takes are transcribed off the phone: the server, or the computer picked, through it. */
    val speechServer: ServerConfig
        get() = ServerConfig(settings.serverUrl.trim(), settings.serverKey).on(settings.speechComputer)

    internal fun historyWritten() = version.update { it + 1 }
}
