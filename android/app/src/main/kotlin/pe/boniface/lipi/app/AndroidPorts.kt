package pe.boniface.lipi.app

import pe.boniface.lipi.engine.Hub
import pe.boniface.lipi.core.session.Mode
import pe.boniface.lipi.a11y.PickWindows
import pe.boniface.lipi.a11y.BubbleControls
import pe.boniface.lipi.a11y.DismissTarget
import pe.boniface.lipi.engine.ServerConfig
import pe.boniface.lipi.engine.ServerLink
import pe.boniface.lipi.engine.ServerMode
import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowMetrics
import pe.boniface.lipi.a11y.AccessibilityEditorPort
import pe.boniface.lipi.a11y.BubbleWindow
import pe.boniface.lipi.a11y.DictationAccessibilityService
import pe.boniface.lipi.a11y.EditorPort
import pe.boniface.lipi.a11y.FocusTracker
import pe.boniface.lipi.a11y.InsertResult
import pe.boniface.lipi.a11y.Inserter
import pe.boniface.lipi.a11y.Pin
import pe.boniface.lipi.a11y.ServiceListener
import pe.boniface.lipi.audio.AudioFocus
import pe.boniface.lipi.audio.ForegroundHooks
import pe.boniface.lipi.audio.ForegroundListener
import pe.boniface.lipi.audio.PcmRing
import pe.boniface.lipi.audio.Recorder
import pe.boniface.lipi.audio.RecordingResult
import pe.boniface.lipi.audio.RecordingService
import pe.boniface.lipi.core.audio.Chunk
import pe.boniface.lipi.core.audio.WavChunks
import pe.boniface.lipi.core.audio.WavWriter
import pe.boniface.lipi.core.models.ModelFile
import pe.boniface.lipi.a11y.Buzz
import pe.boniface.lipi.core.session.BubblePlacement
import pe.boniface.lipi.core.session.BubbleUi
import pe.boniface.lipi.core.session.ChipAction
import pe.boniface.lipi.core.session.Code
import pe.boniface.lipi.core.session.Event
import pe.boniface.lipi.core.session.Gesture
import pe.boniface.lipi.core.session.Grey
import pe.boniface.lipi.core.session.HapticKind
import pe.boniface.lipi.core.session.Outcome
import pe.boniface.lipi.core.session.Preview
import pe.boniface.lipi.core.session.PreviewUi
import pe.boniface.lipi.core.session.Session
import pe.boniface.lipi.core.session.SoundKind
import pe.boniface.lipi.core.session.State
import pe.boniface.lipi.core.session.TouchOutput
import pe.boniface.lipi.core.text.joinChunks
import pe.boniface.lipi.data.HistoryWriteException
import pe.boniface.lipi.data.Settings
import pe.boniface.lipi.data.Status
import pe.boniface.lipi.data.TRIAL_DIR
import pe.boniface.lipi.engine.PreviewFeed
import pe.boniface.lipi.engine.TranscriptionQueue
import pe.boniface.lipi.models.DownloadState
import pe.boniface.lipi.models.ModelDownloads
import pe.boniface.lipi.models.Readiness
import java.io.File
import java.io.IOException
import java.util.SortedMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The controller's Android side, and the listener of the queue, the accessibility service and the recording service.
 * Port methods run on the main thread and never call the controller back: every recorder, queue, service and
 * foreground callback is posted to the main thread first, because the controller may be in the middle of an effect
 * batch. The per-take maps are touched on the main thread only.
 */
class AndroidPorts(private val app: Application, private val editorPort: EditorPort = AccessibilityEditorPort(app)) :
    DictationPorts, TranscriptionQueue.Listener, ServiceListener, ForegroundListener {
    companion object {
        private const val TAG = "Lipi"
        private const val GEOMETRY_MS = 500L // live preview: the geometry's refresh, at most this often

        /** On the intent [returnToApp] brings MainActivity back with: its resume is the return from Android's settings. */
        const val EXTRA_BACK_FROM_ACCESSIBILITY = "back_from_accessibility"

        /** On the intent the not-ready panel's Open starts MainActivity with: it opens on the speech models. */
        const val EXTRA_OPEN_SPEECH_MODELS = "open_speech_models"

        fun statusOf(outcome: Outcome): Status = Status.valueOf(outcome.name)

        /** One light tick as listening starts and the same as it stops, through the phone's own haptic setting. */
        fun hapticConstant(kind: HapticKind): Int = when (kind) {
            HapticKind.TICK -> HapticFeedbackConstants.CLOCK_TICK
            HapticKind.STOP -> HapticFeedbackConstants.CLOCK_TICK
            HapticKind.CONFIRM -> HapticFeedbackConstants.CONFIRM
            HapticKind.REJECT -> HapticFeedbackConstants.REJECT
        }
    }

    internal val db = DbThread(AppGraph::historyWritten)
    private var answeredWait: Long? = null // the accessibility wait returnToApp last answered, in this process
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val filesDir = app.filesDir // read once, at process start: getFilesDir() touches the disk
    // Field writes sent so far (commit, paste): an insert that throws tells from it whether its text may have landed.
    @Volatile private var writes = 0
    private val inserter = Inserter(object : EditorPort by editorPort {
        override fun commit(pin: Pin, text: String): Boolean {
            writes++ // before the call: a write that throws may still have reached the field
            return editorPort.commit(pin, text).also { if (it) sentSound(SoundKind.INSERT) }
        }

        override fun paste(): Boolean {
            writes++
            return editorPort.paste().also { if (it) sentSound(SoundKind.INSERT) }
        }

        override fun setTextAtCursor(text: String): Boolean =
            editorPort.setTextAtCursor(text).also { if (it) sentSound(SoundKind.INSERT) }
    }, Dispatchers.IO.limitedParallelism(1))
    private val focus = FocusTracker()
    // A take holds focus until TailDone, so a loss in the stop tail counts too.
    private val audioFocus = AudioFocus(app.getSystemService(AudioManager::class.java)) {
        post {
            when (val state = controller.state) {
                is State.Recording -> state.id
                is State.Stopping -> state.id
                else -> null
            }?.let { controller.onEvent(Event.StopRequested(it, Code.CALL)) }
        }
    }
    private val controller: DictationController get() = AppGraph.controller
    private val history get() = AppGraph.history
    private val queue get() = AppGraph.queue

    // A take's entries go when its outcome is saved or its session is deleted (see ended). Its pin stays for an Undo
    // or Retry on its chip: until the next take starts, or while that Undo or Retry runs. pins, chunkTexts and
    // insertedText are internal for tests.
    private val recorders = HashMap<String, Recorder>()
    private val finishing = HashMap<String, Recorder>() // stopped by stopCapture, still finishing the WAV until onStopped
    internal val pins = HashMap<String, Pin?>()
    private val downAt = HashMap<String, Long>()
    private val samples = HashMap<String, Long>()
    private val chunkCount = HashMap<String, Int>()
    private val totals = HashMap<String, Int>()
    internal val chunkTexts = HashMap<String, SortedMap<Int, String>>() // final texts by chunk index
    internal val insertedText = HashMap<String, String?>()
    private val markFailed = ConcurrentHashMap.newKeySet<String>() // written on the history thread
    private val redoing = HashSet<String>() // ended takes whose Undo, Retry or history Transcribe still runs
    private var serviceTake: String? = null // the take RecordingService was started for
    // The welcome's try (TrialHost), while its screen shows. Its takes, until each ends, run the same machine, microphone
    // and model as any other but keep nothing: no row, a recording in filesDir/trial only until the take ends, and the
    // words only on the try's screen. trialShown: the latest take came from the try, so the bubble's drawing goes there.
    private var trial: TrialHost? = null
    private val trialTakes = HashSet<String>()
    private var trialShown = false
    private var trialPress = false // the press being dispatched came from the try's bubble
    // The model of each take and each Retry or history Transcribe, fixed when it starts and read by the queue's worker
    // (modelPath): a switch while it runs, even before the queue reaches it, applies from the next one. The stage writes
    // it to the row with the text it made.
    private val models = ConcurrentHashMap<String, ModelFile>()
    private val leases = ConcurrentHashMap<String, Pair<ModelFile, Long>>() // each one's lease on that model
    private val requests = HashMap<String, Any>() // the Retry or history Transcribe whose WAV is being planned, by take

    // Live preview of the current take (Settings.livePreview and the take's model, read at each start): its state
    // (Preview.reduce), what the panel shows, and the feed that streams its audio to :engine, made at the first preview.
    // Main thread; the feed posts its events here.
    private var preview = Preview.State()
    private var previewUi: PreviewUi = PreviewUi.Hidden
    @Volatile private var feed: PreviewFeed? = null

    // Live preview through the Lipi server, when one is set: the words come from the server's live decode.
    @Volatile private var serverFeed: pe.boniface.lipi.engine.ServerPreviewFeed? = null

    private fun serverFeed() = serverFeed ?: pe.boniface.lipi.engine.ServerPreviewFeed(
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
    ) { event -> post { onPreview(event) } }.also { serverFeed = it }

    private fun feed() = feed ?: PreviewFeed(
        AppGraph.engine, CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
    ) { event -> post { onPreview(event) } }.also { feed = it }

    /**
     * Live preview: returns once the last preview stream that ended is freed in :engine: the queue waits for it before
     * each transcribe, so a take's final chunk never runs behind preview work. At once with the preview off.
     */
    suspend fun awaitPreviewEnded() {
        feed?.awaitEnded()
        serverFeed?.awaitEnded()
    }

    /** Live preview: what the panel keeps clear of, in screen pixels: the cursor's line (or field) and the keyboard. */
    class PreviewGeometry(val line: BubblePlacement.Box?, val imeTop: Int?)

    // Live preview: the panel is laid out from this cached geometry only, so a preview update never makes the target
    // app answer on the main thread. A worker refreshes it at most every GEOMETRY_MS while a preview is live, on focus
    // reports and on updates. It belongs to one focus, geometryFocus (the window, node and editor generation, not the
    // field's look: two plain fields in one window look the same): another focus drops it, and the panel hides until
    // the new focus's answer comes.
    @Volatile private var geometry: PreviewGeometry? = null
    private var geometryFocus: DictationAccessibilityService.FocusKey? = null
    private var geometryAskedAt = -GEOMETRY_MS
    private var geometryBusy = false
    private val geometryWorker by lazy { Executors.newSingleThreadExecutor { Thread(it, "preview-geometry").apply { isDaemon = true } } }

    /**
     * Live preview: the geometry the worker reads: the cursor's line, or the whole focused field when the app gives no
     * line (DictationAccessibilityService.cursorLine), and the keyboard's top. Tests replace it; it may block.
     */
    internal var geometrySource: () -> PreviewGeometry? = {
        service?.let { s -> PreviewGeometry(s.cursorLine()?.let { BubblePlacement.Box(it.left, it.top, it.right, it.bottom) }, s.imeBounds()?.top) }
    }

    /**
     * Live preview: asks the worker for fresh geometry, unless it was asked less than GEOMETRY_MS ago or is still busy.
     * The answer counts only for the focus it was asked for; one that comes after the focus moved is dropped, and the
     * new focus's is asked for at once. Main thread.
     */
    private fun refreshGeometry() {
        if (preview.take == null) return
        val now = SystemClock.uptimeMillis()
        if (geometryBusy || now - geometryAskedAt < GEOMETRY_MS) return
        geometryAskedAt = now
        geometryBusy = true
        val source = geometrySource
        val asked = geometryFocus
        geometryWorker.execute {
            val fresh = runCatching { source() }.getOrNull()
            post {
                geometryBusy = false
                if (asked == geometryFocus) geometry = fresh else refreshGeometry()
                if (previewUi != PreviewUi.Hidden) showPreview()
            }
        }
    }

    /** Live preview: the take whose preview is live or finishing (null once it has ended), for tests. */
    internal val previewTake: String? get() = preview.take

    override fun liveWords(id: String): String {
        if (preview.take != id) return ""
        val words = listOf(preview.committed, preview.tentative).filter { it.isNotBlank() }.joinToString(" ")
        if (words.isNotBlank()) Log.i(TAG, "take_text_from_live_words chars=${words.length}") // the final text was empty
        return words
    }

    /** Live preview: whether the preview has words to show (the panel shows them once it has geometry), for tests. */
    internal val previewHasWords: Boolean get() = previewUi != PreviewUi.Hidden

    /** Every take id the per-take maps above still hold, the live preview's and the try's too, for tests. */
    internal fun heldTakes(): Set<String> = listOf(
        recorders.keys, finishing.keys, pins.keys, downAt.keys, samples.keys, chunkCount.keys, totals.keys,
        chunkTexts.keys, insertedText.keys, markFailed, redoing, models.keys, leases.keys, requests.keys,
        listOfNotNull(preview.take), trialTakes,
    ).flatten().toSet()

    /** The take has ended: nothing reads these entries again. Its pin is up to the caller. */
    private fun ended(id: String) {
        downAt -= id
        samples -= id
        chunkCount -= id
        totals -= id
        chunkTexts -= id
        markFailed -= id
        wentOn -= id
        models -= id
        release(id)
        requests -= id
    }

    /**
     * [id] starts with [model]: it holds that model until its queue result, so a delete can't take it meanwhile.
     * False while a delete has the model: the take or Transcribe then gets no model path.
     */
    private fun use(id: String, model: ModelFile): Boolean {
        models[id] = model
        val lease = AppGraph.leases.hold(model)
        leases.put(id, model to lease)?.let { (old, stamp) -> AppGraph.leases.release(old, stamp) }
        return lease != 0L
    }

    /** Gives [id]'s model back; again is a no-op. At the queue's result, or when the take ends without one. */
    private fun release(id: String) {
        leases.remove(id)?.let { (model, lease) -> AppGraph.leases.release(model, lease) }
    }

    /**
     * For the queue, once per session: the verified file of the model that take, Retry or history Transcribe [id] started
     * with. Null when that model is not verified. May hash.
     */
    fun modelPath(id: String): String? {
        // One that got no lease, because a delete had its model, gets no path even while the file is still there: the
        // queue's existing NO_MODEL, before any engine work.
        if (leases[id]?.second == 0L) return null
        return AppGraph.modelStore.verifiedPath(models[id] ?: AppGraph.settings.model)?.path
            ?: ServerMode.NO_LOCAL_MODEL.takeIf { ServerMode.transcribes() } // the server does the take
    }

    /**
     * The language hint of the model [id] started with (ModelFile.languageHint): what the queue tells the engine, and,
     * through its result, what the controller cleans the text in. Null for the multilingual model, which hears the
     * language itself.
     */
    fun language(id: String): String? = (models[id] ?: AppGraph.settings.model).languageHint


    // The bubble, while the accessibility service is connected.
    private var service: DictationAccessibilityService? = null
    private var windowManager: WindowManager? = null
    private var bubble: BubbleWindow? = null
    private var relay: TouchRelay? = null
    private var shownAt: Pair<Int, Int>? = null // the spot the last placement applied; null while hidden or after a drag
    private var touching = false
    private var dragOrigin: Rect? = null
    private var dragX = 0 // the circle's top-left during a drag
    private var dragY = 0
    // The press context, taken at ACTION_DOWN before the touch reaches the classifier and the controller.
    private var downPin: Pin? = null
    // Hold and slide: holding the bubble shows the owner's computers (Hub.devices) above it; letting go on one starts a
    // take that is typed there. A take started by the Enter button goes on where the last one went.
    private var picks: PickWindows? = null
    private var notice: pe.boniface.lipi.a11y.Notice? = null
    private var controls: BubbleControls? = null
    private var touchpad: pe.boniface.lipi.a11y.Touchpad? = null // open beside the bubble
    private var pointer: pe.boniface.lipi.engine.PointerLink? = null
    private var pointsAt: String? = null // the computer it moves the mouse of
    private var touchSlop = 24f
    private var heldDown: Triple<Float, Float, Long>? = null // a touch-down kept back until it is a tap, a drag or a hold
    private var picking = false
    private var picked = -1
    private val openPicker = Runnable { openPicker() }
    private var nextComputer: String? = null      // the computer the next take is typed on; null for the phone
    // Where takes go until another is picked: a computer, or null for the phone. With a computer the bubble shows
    // everywhere, not only on text boxes.
    private var stickyComputer: String?
        get() = AppGraph.settings.lipiTarget.ifEmpty { null }
        set(value) { AppGraph.settings.lipiTarget = value.orEmpty() }
    // Active (a double tap switches): Backspace and Enter show around the bubble all the time.
    private var active: Boolean
        get() = AppGraph.settings.bubbleActive
        set(value) { AppGraph.settings.bubbleActive = value }
    private var pendingTap: Pair<Triple<Float, Float, Long>, Long>? = null // a tap held back to tell it from a double tap
    private var woke = false // the held-back tap found the bubble tucked away, and brought it out
    private var swallowing = false // the second tap of a double tap: its moves and UP are not the bubble's
    private val replayTap = Runnable { replayTap() }
    private val toComputer = HashMap<String, String>()
    private var dismiss: DismissTarget? = null
    private var hiddenIn: Int? = null // the input session the bubble was put away in
    private var imeWasUp = false

    /** The bubble was put away now: the box and keyboard up now don't bring it back, the next ones do. */
    fun markHidden() {
        hiddenIn = editorPort.cachedPin()?.generation
        imeWasUp = service?.imeBounds() != null
    }
    private val enterAfter = HashSet<String>()
    private var goingOn = false // from Enter or Write until the next take listens
    private val wentOn = HashSet<String>() // takes after which listening already went on, or isn't to
    private val typing = kotlinx.coroutines.sync.Mutex() // one take's text, and its Enter, at a time, in their order
    private val writeAfter = HashSet<String>()    // takes typed by the Write button: a new take follows, no Enter    // takes whose text gets an Enter after it, and a new take after that
    private var downAtMs = 0L
    private val recheck = Runnable { place() }

    /**
     * Every catalog model's download, collected while the service is connected: the source the screens read too. Before
     * the chosen model is usable, a tap on the bubble shows why (the not-ready [panel]) instead of listening. Tests
     * replace it; a new one is collected at once.
     */
    internal var downloadStates: () -> Flow<Map<ModelFile, DownloadState>> = { ModelDownloads.states(app) }
        set(value) {
            field = value
            if (service != null) collectDownloads()
        }
    private var downloads: Map<ModelFile, DownloadState> = emptyMap()
    private var downloadsJob: Job? = null
    private var panel: BubbleUi.NotReady? = null // the not-ready panel on the bubble, until it goes
    private var panelAt = 0L // when the panel last changed, so a new percentage shows at most once a second
    private var held = false // a touch the panel took: its tap shows the panel, a drag only moves the bubble

    private fun post(block: () -> Unit) {
        main.post(block)
    }

    /** The end sound, or its click for words or for Enter, as they are sent. Any thread. */
    private fun sentSound(kind: SoundKind) = post { AppGraph.sounds.play(kind) }

    private fun wavOf(id: String) = File(filesDir, if (id in trialTakes) "$TRIAL_DIR/$id.wav" else "recordings/$id.wav")

    /** The try's screen shows: the takes its bubble starts (trialTouch) draw and type there. */
    fun attachTrial(host: TrialHost) {
        trial = host
    }

    /**
     * The try's screen goes: a take it started that still records or transcribes is cancelled, which deletes its
     * recording, and nothing of it is drawn there any more.
     */
    fun detachTrial(host: TrialHost) {
        if (trial !== host) return
        if (Session.sessionId(controller.state) in trialTakes) controller.onEvent(Event.Cancel)
        trial = null
    }

    /**
     * A touch on the try's bubble, through its own classifier, into the same machine as the floating bubble's. While a
     * take from the floating bubble still runs (a locked take in another app) it does nothing: that take keeps its stop.
     */
    fun trialTouch(output: TouchOutput) {
        val live = Session.sessionId(controller.state)
        if (live != null && live !in trialTakes) return
        trialPress = output == TouchOutput.Press
        try {
            controller.onTouch(output)
        } finally {
            trialPress = false
        }
    }

    private fun px(dp: Int) = (dp * app.resources.displayMetrics.density).toInt()

    // DictationPorts

    override fun newSessionId(): String = UUID.randomUUID().toString()

    override fun createRow(id: String): Boolean {
        trialShown = trialPress
        if (trialPress) {
            trialTakes += id
            use(id, AppGraph.settings.model)
            return true // no row: the try keeps nothing
        }
        val pkg = focus.current?.packageName
        val model = AppGraph.settings.model
        val created = db.writeAndWait(500) {
            history.create(id, System.currentTimeMillis(), "recordings/$id.wav", model.id, pkg)
        } != null
        if (created) use(id, model) // before ensureEngineLoaded, which the controller sends next
        return created
    }

    // A discarded take, or a take deleted from history (which has deleted the row and WAV already): its queue work stops,
    // a history Transcribe of it included, and nothing it kept stays.
    override fun deleteSession(id: String) {
        onPreview(Preview.Event.Cancel(id))
        keyWithoutWords(id) // a moment of silence ended by Enter or Write
        queue.cancel(id) // a leftover queue session ends and skips its chunks
        ended(id)
        pins -= id
        redoing -= id
        insertedText -= id
        val wav = wavOf(id)
        trialTakes -= id
        db.write {
            wav.delete()
            history.delete(id, filesDir) // a missing row is fine
        }
    }

    override fun startForeground(id: String) {
        // Without the grant, Android 14 and later refuse a microphone service: the user would see FOREGROUND_DENIED.
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            post { controller.onEvent(Event.CaptureFailed(id, Code.MIC_PERMISSION)) }
            return
        }
        ForegroundHooks.takeActive = true
        if (RecordingService.start(app)) serviceTake = id // a refusal has already reported onForegroundDenied
    }

    override fun stopForeground(id: String) {
        ForegroundHooks.takeActive = false
        // Once per start. A take can end in Arming before the service's onStartCommand; stop then waits for it.
        if (serviceTake == id) {
            serviceTake = null
            RecordingService.stop(app)
        }
    }

    override fun startCapture(id: String) {
        val source = AppGraph.audioSourceFactory(app)
        val wav = wavOf(id)
        lateinit var recorder: Recorder
        val listener = object : Recorder.Listener {
            override fun onFirstBuffer() { // capture thread, once
                val at = SystemClock.uptimeMillis()
                val fgs = ForegroundHooks.isForeground
                val silenced = source.silenced
                post {
                    // From touch-down, so the service start and the row write count.
                    Log.i(TAG, "take_capture fgs=$fgs silenced=$silenced first_buffer_ms=${at - (downAt[id] ?: at)}")
                    controller.onEvent(Event.FirstBuffer(id))
                }
            }

            override fun onVoice(voice: pe.boniface.lipi.core.audio.Voice) = post { controller.onVoice(id, voice) }

            override fun onChunk(chunk: Chunk) = post {
                // A chunk after stopCapture is dropped: a submit after queue.cancel(id) would start a fresh session.
                if (recorders[id] !== recorder) return@post
                chunkCount[id] = (chunkCount[id] ?: 0) + 1
                queue.submit(id, wav.path, chunk)
            }

            override fun onSilentMic() = post { controller.onWarning(id, Code.MIC_SILENT) }

            override fun onError(code: Code) = post {
                // A mic silenced from its first read never reports a first buffer, so this is that take's only line.
                Log.w(TAG, "take_capture_failed code=$code")
                onPreview(Preview.Event.Stop(id)) // the take stops here too: its stream ends before its last chunk runs
                controller.onEvent(Event.CaptureFailed(id, code))
            }

            override fun onStopped(result: RecordingResult) = post {
                result.tail?.let { Log.i(TAG, "take_tail ms=${result.tailMs} end=${it.name.lowercase()}") }
                // A try's take that ended while this recorder still wrote (a cancel): its file goes now it is let go.
                if (wav.parentFile?.name == TRIAL_DIR && id !in trialTakes) db.write { wav.delete() }
                if (finishing.remove(id) == null) {
                    if (recorders[id] === recorder) recorders.remove(id) // its last call: the ring buffer can go
                    samples[id] = result.samples
                } else {
                    // Stopped by a Cancel, whose outcome is already saved, or by a discard, whose row is gone: the
                    // length goes to the row, if any, with the rest of it as it is now.
                    val ms = result.samples * 1000 / 16_000
                    db.write { history.get(id)?.let { history.finish(id, it.status, it.error, it.insertedText, ms) } }
                }
                controller.onEvent(Event.TailDone(id, result.hasSpeech, result.samples))
            }
        }
        val open = { WavWriter.create(wav.apply { parentFile!!.mkdirs() }) } // on the writer thread
        // With the live preview on and a model that can show it, the Recorder puts the take's audio in a ring the feed
        // streams to :engine. Off, or on a model without it, nothing of the preview runs.
        // With a Lipi server set, the preview always runs, on the server's live decode.
        val viaServer = ServerMode.transcribes() && ServerMode.liveWords() && id !in trialTakes
        val model = models[id]?.takeIf { AppGraph.settings.livePreview && it.livePreview && id !in trialTakes }
        val ring = if (viaServer || model != null) PcmRing(PreviewFeed.RING_SAMPLES) else null
        recorder = Recorder(source, open, listener, SystemClock::elapsedRealtime, preview = ring)
        recorders[id] = recorder
        if (viaServer && ring != null) {
            serverFeed().start(id, ring)
            onPreview(Preview.Event.Start(id))
        } else if (model != null && ring != null) {
            feed().start(id, model.fileName, ring)
            onPreview(Preview.Event.Start(id))
        }
        // Before the mic opens: the last take's stop sound or a preview still playing would be recorded.
        AppGraph.sounds.hush()
        recorder.start()
    }

    override fun startTail(id: String) {
        onPreview(Preview.Event.Stop(id)) // the panel keeps the words so far while today's path transcribes
        recorders[id]?.requestStop()
    }

    override fun stopCapture(id: String, keepAudio: Boolean) {
        onPreview(Preview.Event.Cancel(id))
        val recorder = recorders.remove(id) ?: return // the WAV stays until DeleteSession
        recorder.cancel()
        finishing[id] = recorder
    }

    override fun msSinceLastSpeech(id: String): Long = recorders[id]?.msSinceSpeech ?: 0

    override fun requestAudioFocus() {
        if (quietHold) { quietSigns += ::requestAudioFocus; return }
        audioFocus.request()
    }

    override fun abandonAudioFocus() = audioFocus.abandon()

    override fun ensureEngineLoaded(id: String) = queue.ensureLoaded(id)

    override fun finishTranscription(id: String) {
        val total = chunkCount[id] ?: 0
        totals[id] = total
        queue.finish(id, total)
        // Enter or Write: the next take listens now, while this one's words are worked out and typed.
        if ((id in enterAfter || id in writeAfter) && wentOn.add(id)) goOn(toComputer[id])
    }

    override fun abortEngine(id: String) = queue.cancel(id)

    override fun pinTarget(id: String) {
        if (id in trialTakes) return // the try types into no field
        // The new take replaces any chip: only a running Undo or Retry, and the takes still to be typed, need their pin.
        pins.keys.retainAll { it in redoing || controller.holds(it) }
        pins[id] = downPin
        downAt[id] = downAtMs
        toComputer.remove(id)
        (nextComputer ?: stickyComputer)?.let { toComputer[id] = it }
        nextComputer = null
    }

    override fun saveStaged(id: String, raw: String, text: String): Boolean {
        if (id in trialTakes) return true // nothing to save: the try only shows the words
        val durationMs = samples[id]?.let { it * 1000 / 16_000 }
        val model = models[id]?.id // made this text; a retranscription's may differ from the row's
        val saved = db.writeAndWait(500) {
            // A retranscription after a restart has no sample count here: the row keeps its duration.
            history.stage(id, raw, text, durationMs ?: history.get(id)?.durationMs ?: 0, model)
        } != null
        // A stage that timed out still runs. Landing late, it must not leave the row live (no Delete, no Transcribe)
        // until the next start, as a history Transcribe saves no outcome after it: the row ends NOT_INSERTED with its
        // text. A stage that failed leaves the row as it was.
        if (!saved) db.write {
            history.get(id)?.takeIf { it.status == Status.STAGED }?.let { history.finish(id, Status.NOT_INSERTED, it.error) }
        }
        return saved
    }

    // Ends the request as saveOutcome ends a take: its entries go, and so does its model lease.
    override fun saveRetranscription(id: String, raw: String, text: String): Boolean {
        val model = models[id]?.id // made this text; it may differ from the row's
        ended(id)
        redoing -= id
        return db.writeAndWait(500) {
            history.saveRetranscription(id, raw, text, model)
            history.applyRetention(AppGraph.settings.retention, System.currentTimeMillis(), filesDir)
        } != null
    }

    override fun markInserting(id: String) {
        if (id in trialTakes) return
        markFailed -= id
        db.write {
            try {
                history.markInserting(id)
            } catch (e: HistoryWriteException) {
                markFailed += id
                throw e
            }
        }
    }

    override fun insert(id: String, text: String, autoInsert: Boolean) {
        if (id in trialTakes) return showTrialWords(id, text)
        onlyWithWords -= id
        val enter = enterAfter.remove(id)
        val pressed = writeAfter.remove(id) || enter
        val again = pressed && id !in wentOn // Write and Enter both listen again, if that didn't happen yet
        toComputer.remove(id)?.let { computer ->
            return launchInsert(id, then = { ok -> if (ok && again) goOn(computer) }) {
                typeOn(computer, text, enter)
            }
        }
        if (pressed) return launchInsert(id, then = { ok -> if (ok && again) goOn(null) }) {
            refreshPin(id)
            db.barrier()
            insertOrHere(id, text, autoInsert && id !in markFailed).also { result ->
                if (enter && result.outcome == Outcome.INSERTED) {
                    delay(if (AppGraph.settings.soundCues.on) ENTER_SOUND_GAP_MS else ENTER_GAP_MS)
                    pressEnterAfter(pins[id] ?: editorPort.cachedPin())
                    if (controller.latestUntyped() != null) delay(SENT_GAP_MS) // the next take's text finds the field as the app leaves it
                }
            }
        }
        launchInsert(id) {
            refreshPin(id)
            db.barrier() // the INSERTING row is on disk before any commit
            // Without that row a crash during the insert could not be told apart later: the text waits on the chip.
            insertOrHere(id, text, autoInsert && id !in markFailed)
        }
    }

    /**
     * A web page or chat app often builds its text box again after Enter sends: the box looks the same, but its input
     * session is new, and the take's pin (taken at its start) no longer matches. When the pin went stale and the field
     * focused now is in the same app and not a password, the take types there instead of asking for Insert here.
     * Another app's field is never taken.
     */
    /**
     * Types a take where it was started. When that field can't be confirmed (rebuilt, its node gone stale, or no input
     * session to write through) but the owner is still in the same app, it does what the chip's Insert here would: types
     * into the field focused now, by paste when there is no session. Never into a password field, never in another app,
     * and never for a take held back (autoInsert false), whose text belongs on the chip. With no field focused at all, a
     * text field on the screen gets the focus first (EditorPort.focusFieldOnScreen).
     */
    private suspend fun insertOrHere(id: String, text: String, autoInsert: Boolean): InsertResult {
        if (autoInsert) withContext(Dispatchers.IO) { editorPort.focusFieldOnScreen(pins[id]?.packageName) }
        val first = inserter.insert(text, pins[id], autoInsert)
        if (!autoInsert || first.outcome != Outcome.NOT_INSERTED) return first
        if (first.code != Code.TARGET_CHANGED && first.code != Code.NO_SESSION && first.code != Code.NO_TARGET) return first
        return typeHere(id, text, first)
    }

    /**
     * Types into the field focused now, after [first] sent nothing: through its session, else by what reaches a field
     * without one. Each try that sent nothing may be followed by another; one that may have landed never is.
     */
    private suspend fun typeHere(id: String, text: String, first: InsertResult?): InsertResult {
        val started = pins[id]?.packageName
        val nowhere = first ?: InsertResult(Outcome.NOT_INSERTED, null, Code.NO_TARGET)
        /** The field's app, or null when the take may not go there: another app than the take's, or a password field. */
        fun target(): String? = (editorPort.cachedPin()?.packageName ?: editorPort.focusedFieldPackage())
            ?.takeIf { (first == null || started == null || it == started) && !editorPort.isPasswordTarget() }
        var last = nowhere
        repeat(3) { attempt ->
            if (target() == null) return last
            if (!editorPort.connected()) return withoutConnection(id, text, ::target) ?: last
            Log.i(TAG, "insert: here try=${attempt + 1} code=${last.code}")
            pins[id] = editorPort.cachedPin() ?: return last
            last = inserter.insertHere(text)
            // A focus event of the same field that came during the reads refuses the write: nothing was sent.
            if (last.outcome != Outcome.NOT_INSERTED || last.insertedText != null) return last
            if (last.code != Code.TARGET_CHANGED && last.code != Code.NO_SESSION) return last
            delay(150)
        }
        return last
    }

    /**
     * Types into a focused field that gives no connection: the keyboard is closed, its page has just loaded, or Android
     * started its session without one. Text set through a web field's node may never reach the page's own code (a web
     * terminal reads only keys and pastes), though the node then shows it: so that field gets its focus again for a
     * session, else a paste. Any other field is written through its node: no clipboard, no Copied pop-up.
     */
    private suspend fun withoutConnection(id: String, text: String, target: () -> String?): InsertResult? {
        val web = withContext(Dispatchers.IO) { editorPort.webField() }
        Log.i(TAG, "insert: no connection, session=${editorPort.cachedPin() != null} web=$web")
        if (!web) return inserter.insertWithoutSession(text)
        withContext(Dispatchers.IO) { editorPort.wakeField() }
        if (target() == null) return null
        if (!editorPort.connected()) return inserter.insertHere(text, paste = true)
        editorPort.cachedPin()?.let { pins[id] = it }
        return inserter.insertHere(text)
    }

    /**
     * Presses Enter after a take's text went into [pin]. Some apps rebuild the field as the
     * text lands, which ends the pin's session: the key then goes to the field focused now in the same app, never a
     * password field, instead of nowhere.
     */
    private fun pressEnterAfter(pin: Pin?) {
        if (sendEnter(pin)) sentSound(SoundKind.ENTER)
    }

    private fun sendEnter(pin: Pin?): Boolean {
        if (editorPort.pressSend(pin?.packageName)) return true // an app that only its send button sends in
        if (pin != null && editorPort.pressEnter(pin)) { Log.i("Lipi", "enter: sent"); return true }
        val now = editorPort.cachedPin()
        val app = pin?.packageName
        if (now != null && (app == null || now.packageName == app) && !editorPort.isPasswordTarget() && editorPort.pressEnter(now)) {
            Log.i("Lipi", "enter: sent to the field focused now")
            return true
        }
        // No input session (the keyboard closed): the field's own Enter action through its node.
        val sent = (app == null || editorPort.focusedFieldPackage() == app) && editorPort.imeEnter()
        Log.i("Lipi", "enter: no session, ime action sent=$sent")
        return sent
    }

    private fun refreshPin(id: String) {
        val pin = pins[id] ?: run {
            // No field at the take's start (one being rebuilt): the field focused now, if there is one.
            val now = editorPort.cachedPin()?.takeIf { !editorPort.isPasswordTarget() } ?: return
            Log.i("Lipi", "insert: no field at the start, typing into the field focused now")
            pins[id] = now
            return
        }
        if (editorPort.samePin(pin)) return
        val now = editorPort.cachedPin() ?: return
        if (now.packageName != pin.packageName || editorPort.isPasswordTarget()) return
        Log.i("Lipi", "insert: the field's session changed in the same app, typing into the field focused now")
        pins[id] = now
    }

    override fun insertHere(id: String, text: String) {
        if (id in trialTakes) return showTrialWords(id, text)
        launchInsert(id) {
            withContext(Dispatchers.IO) { editorPort.focusFieldOnScreen(null) }
            // Asked for by hand: any app's field will do. With no field to be seen, a paste to whatever has focus.
            if (editorPort.cachedPin() == null && editorPort.focusedFieldPackage() == null) inserter.insertHere(text)
            else typeHere(id, text, first = null)
        }
    }

    /** Types a take on one of the owner's computers through the hub, and says so on screen either way. */
    private suspend fun typeOn(computer: String, text: String, enter: Boolean): InsertResult {
        val failure = Hub.type(computer, text, enter)
        // The computer types the words and presses Enter in one go: both clicks together.
        if (failure == null) sentSound(if (enter) SoundKind.STOP else SoundKind.INSERT)
        val message = when (failure) {
            null -> app.getString(pe.boniface.lipi.R.string.lipi_typed_on, computer)
            Hub.Failure.UNREACHABLE -> app.getString(pe.boniface.lipi.R.string.lipi_type_unreachable, computer)
            Hub.Failure.OFFLINE -> app.getString(pe.boniface.lipi.R.string.lipi_type_offline, computer)
            Hub.Failure.TYPING_OFF -> app.getString(pe.boniface.lipi.R.string.lipi_type_off, computer)
            Hub.Failure.REFUSED -> app.getString(pe.boniface.lipi.R.string.lipi_type_refused, computer)
        }
        post { notify(message, if (failure == null) 2_000 else 4_000) }
        return if (failure == null) InsertResult(Outcome.INSERTED, text, null)
        else InsertResult(Outcome.NOT_INSERTED, null, Code.NO_TARGET) // the chip keeps the text for Copy
    }

    /** Presses only Enter on one of the owner's computers. */
    private suspend fun enterOn(computer: String) {
        if (Hub.type(computer, "", enter = true) == null) sentSound(SoundKind.ENTER)
    }

    /** [message] for [ms] in the bubble's look, or as a toast when the service can't show it. */
    private fun notify(message: String, ms: Long) {
        val shown = notice?.show(message, service?.imeBounds()?.top, ms) == true
        if (!shown) android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** After an Enter: a new take starts by itself, typed where the last one went. */
    private fun goOn(computer: String?) = post {
        if (!controller.canStart) return@post
        nextComputer = computer
        // No finger came down for this take: it goes to the field focused now. The tap's pin is stale after an Enter,
        // since chat apps rebuild their field once a message is sent.
        if (computer == null) downPin = editorPort.cachedPin()
        downAtMs = android.os.SystemClock.uptimeMillis() // this take's start, not the last tap's
        startTake()
    }

    private var enterHold: String? = null       // the take that volume down, held, records
    private var enterHolding = false            // volume down is held and works as a hold on the bubble
    private val onlyWithWords = HashSet<String>() // of enterAfter: a hold on Enter in which nothing was said sends nothing

    // Volume down records from the first moment, but until ENTER_TAP_MS it may be a tap on Enter: what would show that a
    // take listens (the bubble's look, the buzz, the start sound, the media pausing) waits here until then.
    private var quietHold = false
    private var quietUi: BubbleUi? = null
    private val quietSigns = ArrayList<() -> Unit>()
    private val showHold = Runnable {
        quietHold = false
        val ui = quietUi.also { quietUi = null }
        val signs = quietSigns.toList().also { quietSigns.clear() }
        if (takeId() != null) { // a take that failed meanwhile has shown why already
            ui?.let(::render)
            signs.forEach { it() }
        }
    }

    /**
     * Volume down went down: it records at once, as volume up does, until [onEnterHoldEnd], which drops the take if it
     * was only a tap. Nothing when no take can start now, such as while one listens already: then it is Enter when it
     * comes up.
     */
    private fun onEnterHold() {
        if (!controller.canStart || touching || pendingTap != null) return
        Log.i("Lipi", "button: enter down, target=${if (stickyComputer != null) "computer" else "phone"}")
        downPin = editorPort.cachedPin()
        downAtMs = SystemClock.uptimeMillis()
        enterHolding = true
        quietHold = true
        main.postDelayed(showHold, ENTER_TAP_MS)
        onTouchOutput(TouchOutput.Press)
        enterHold = takeId()
    }

    /**
     * The held volume down is let go: what was said is typed, with an Enter after it, and listening ends. Let go soon
     * it was a tap, so the take goes and it is Enter.
     */
    private fun onEnterHoldEnd(heldMs: Long) {
        if (!enterHolding) return
        enterHolding = false
        val id = enterHold.also { enterHold = null }
        val live = id != null && id == takeId()
        main.removeCallbacks(showHold)
        when {
            heldMs < ENTER_TAP_MS -> {
                quietHold = false
                quietUi = null
                quietSigns.clear()
                held = false // the not-ready panel is for a hold
                if (live) controller.onEvent(Event.Drag) // discards it, as nothing was said yet
                onEnterTap()
            }
            else -> {
                if (quietHold) showHold.run()
                if (id != null && live && controller.state is State.Recording) {
                    enterAfter += id
                    onlyWithWords += id
                    wentOn += id // no new take after it
                }
                onTouchOutput(TouchOutput.Release(heldMs))
            }
        }
    }

    /** Enter with nothing being said while a take is still worked out: it belongs after that take's text. */
    private fun enterAfterLatest(): Boolean {
        val id = controller.latestUntyped()?.takeIf { it !in trialTakes } ?: return false
        if (id !in enterAfter && id !in writeAfter) wentOn += id // only the key: listening doesn't start by it
        enterAfter += id
        return true
    }

    /** Starts a take as a tap on the bubble does (it listens until the next tap). */
    private fun startTake() {
        controller.onTouch(TouchOutput.Press)
        controller.onTouch(TouchOutput.Release(10))
    }

    /** The Enter button: stops the take, types it with an Enter after it, and listens again. */
    private fun onEnterTap() {
        Log.i("Lipi", "button: enter, state=${controller.state::class.simpleName}, target=${if (stickyComputer != null) "computer" else "phone"}")
        val recording = controller.state as? State.Recording
        if (recording != null) {
            enterAfter += recording.id
            goingOn = true
            controller.onTouch(TouchOutput.Press) // a tap stops a take that listens until the next tap
            return
        }
        if (enterAfterLatest()) return
        // Nothing said: only the key, where takes go now.
        val computer = stickyComputer
        scope.launch {
            typing.withLock {
                if (computer != null) enterOn(computer)
                else withContext(Dispatchers.IO) { pressEnterAfter(editorPort.cachedPin()) }
            }
        }
    }

    private var volumeUpAt: Long? = null      // volume up is down and is the bubble's; when it went down
    private var closesByHold = false          // this press of volume up came while a take listened until the next tap
    private var closing = false               // volume up went down while a take listened until the next tap: held, it closes it
    private val closeHeld = Runnable {
        closing = false
        val state = controller.state
        Log.i("Lipi", "button: bubble held to close, state=${state::class.simpleName}")
        // Between an Enter and the next take the words are on their way: they go out, only listening doesn't go on.
        if (state is State.Recording || state is State.Arming) controller.onChip(ChipAction.CANCEL)
        else if (goingOn) {
            Session.sessionId(state)?.let { wentOn += it }
            goingOn = false
            updateButtons()
        }
        Buzz.click(app)
    }
    private var volumeDownTaken = false       // volume down is down and is the Enter button's
    private var volumeDownAt = 0L

    /**
     * While the bubble's buttons show (never as the small bubble alone), volume up works as the bubble, a tap or a hold,
     * and volume down as the Enter button. While a take listens until the next tap, a tap on volume up ends it and types
     * its words, and a hold closes it as the X does, so that listening can end after an Enter with nothing more said.
     * Volume down, held, it records, and sends the words when it comes up. Not while a call
     * rings or runs, where they silence the ring and set the call's volume. A key taken as it goes down is taken until it comes up, whatever changed in between.
     */
    override fun onVolumeKey(up: Boolean, pressed: Boolean, atMs: Long): Boolean {
        if (up) {
            val since = volumeUpAt
            if (since != null) {
                if (!pressed) {
                    volumeUpAt = null
                    if (!closesByHold) onTouchOutput(TouchOutput.Release(atMs - since))
                    else if (closing) { // let go before it was a hold: the tap that ends the take
                        closing = false
                        main.removeCallbacks(closeHeld)
                        if (controller.state is State.Recording || controller.state is State.Arming) {
                            onTouchOutput(TouchOutput.Press)
                            onTouchOutput(TouchOutput.Release(atMs - since))
                        }
                    }
                }
                return true
            }
            if (!pressed || !takesVolumeKeys()) return false
            if (touching || pendingTap != null) return true // a finger is on the bubble already
            volumeUpAt = atMs
            val state = controller.state
            closesByHold = (state as? State.Recording)?.mode == Mode.LOCKED || (state as? State.Arming)?.lockOnReady == true ||
                goingOn && (state is State.Stopping || state is State.Transcribing)
            if (closesByHold) {
                closing = true
                main.postDelayed(closeHeld, CLOSE_HOLD_MS)
                return true
            }
            downPin = editorPort.cachedPin()
            downAtMs = atMs
            onTouchOutput(TouchOutput.Press)
            return true
        }
        if (volumeDownTaken) {
            if (!pressed) {
                volumeDownTaken = false
                if (enterHolding) onEnterHoldEnd(atMs - volumeDownAt) else onEnterTap()
            }
            return true
        }
        if (!pressed || !takesVolumeKeys()) return false
        volumeDownTaken = true
        volumeDownAt = atMs
        onEnterHold()
        return true
    }

    private fun takesVolumeKeys(): Boolean =
        active && bubble?.shown == true && AppGraph.settings.bubbleVolumeKeys && !screenOff &&
            app.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL

    /** The Write button: types what was said so far and listens again. Nothing while not listening. */
    private fun onWriteTap() {
        Log.i("Lipi", "button: write, state=${controller.state::class.simpleName}, target=${if (stickyComputer != null) "computer" else "phone"}")
        val recording = controller.state as? State.Recording ?: return
        writeAfter += recording.id
        goingOn = true
        controller.onTouch(TouchOutput.Press) // a tap stops a take that listens until the next tap
    }

    private var deleting: kotlinx.coroutines.Job? = null

    /**
     * The Backspace button: deletes the last word where takes go, the phone's field or the computer's. While it is
     * [held] a repeat waits for the delete before it, so a slow computer never goes on deleting after the finger lifts.
     */
    private fun onBackspaceTap(held: Boolean) {
        if (held && deleting?.isActive == true) return
        Log.i("Lipi", "button: backspace, state=${controller.state::class.simpleName}, target=${if (stickyComputer != null) "computer" else "phone"}")
        val computer = (controller.state as? State.Recording)?.id?.let { toComputer[it] } ?: stickyComputer
        deleting = scope.launch {
            if (computer != null) Hub.deleteWord(computer)
            else editorPort.cachedPin()?.let { pin -> withContext(Dispatchers.IO) { editorPort.deleteWord(pin) } }
        }
    }

    /** A finger rests on the bubble: not a tap or a double tap, so it is a hold, and the bubble records while it lasts. */
    private fun openPicker() {
        comeOut()
        flushDown()
    }

    /** The touchpad button: opens the touchpad for the chosen [computer], or closes it. */
    private fun toggleTouchpad(computer: String?) {
        if (touchpad != null) closeTouchpad() else if (computer != null) openTouchpad(computer)
        updateButtons()
        showPreview() // no live words while the touchpad has their place
    }

    private fun openTouchpad(computer: String) {
        val service = service ?: return
        val windows = windowManager ?: return
        val server = Hub.server() ?: return
        Log.i(TAG, "touchpad open")
        lateinit var link: pe.boniface.lipi.engine.PointerLink
        link = pe.boniface.lipi.engine.PointerLink(server, computer) {
            post {
                if (pointer !== link) return@post
                closeTouchpad()
                updateButtons()
                showPreview()
                notify(app.getString(pe.boniface.lipi.R.string.touchpad_lost, looks.of(computer).label), 4_000)
            }
        }
        pointer = link
        pointsAt = computer
        touchpad = pe.boniface.lipi.a11y.Touchpad(service, windows, object : pe.boniface.lipi.a11y.PointerActions {
            override fun move(x: Int, y: Int) = link.move(x, y)
            override fun scroll(x: Int, y: Int) = link.scroll(x, y)
            override fun press(right: Boolean, down: Boolean) = link.press(right, down)
        })
    }

    private fun closeTouchpad() {
        if (touchpad == null) return
        Log.i(TAG, "touchpad closed")
        touchpad?.hide()
        touchpad = null
        pointer?.close()
        pointer = null
        pointsAt = null
        bubble?.pad = null
    }

    /** The switch: words go to [key] (the phone, or a computer) from now on. */
    private fun chooseTarget(key: String) {
        stickyComputer = key.takeIf { it != pe.boniface.lipi.data.DeviceLooks.PHONE }
        // A take in progress goes to the new target too.
        takeId()?.let { id -> stickyComputer?.let { toComputer[id] = it } ?: toComputer.remove(id) }
        bubble?.haptic(android.view.HapticFeedbackConstants.CLOCK_TICK)
        updateButtons()
        scope.launch { Hub.refresh(everyMs = 2_000) }
    }

    /** A held-back touch-down turned out to be a drag or a hold with nothing to pick: the bubble gets it after all. */
    private fun flushDown() {
        val down = heldDown ?: return
        heldDown = null
        relay?.down(down.first, down.second, down.third)
    }

    /** A try's words go to its screen, never into a field; the take then ends as a typed one does. */
    private fun showTrialWords(id: String, text: String) {
        trial?.words(text)
        sentSound(SoundKind.INSERT)
        post { controller.onEvent(Event.InsertDone(id, Outcome.INSERTED, null)) }
    }

    /**
     * Runs one insert and reports it. An unexpected exception (from an accessibility, clipboard or file call) ends the
     * take on its chip instead of the process. After a write the text may be in the field, so the take ends UNVERIFIED
     * (Copy only), as the Inserter does when it cannot tell: Insert here would write it twice. Before any write it ends
     * NOT_INSERTED.
     */
    private fun launchInsert(id: String, then: (Boolean) -> Unit = {}, attempt: suspend () -> InsertResult) {
        scope.launch {
            val result = typing.withLock {
                val writesBefore = writes
                try {
                    attempt()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "take_insert_error ${e.javaClass.name}") // the class only: a message can carry text
                    if (writes != writesBefore) InsertResult(Outcome.UNVERIFIED, null, Code.MAY_NOT_HAVE_LANDED)
                    else InsertResult(Outcome.NOT_INSERTED, null, Code.NO_SESSION)
                }
            }
            insertedText[id] = result.insertedText
            controller.onEvent(Event.InsertDone(id, result.outcome, result.code))
            then(result.outcome == Outcome.INSERTED)
        }
    }

    override fun saveOutcome(id: String, outcome: Outcome, code: Code?) {
        if (id in trialTakes) {
            // The try's take has ended: its recording goes (again when its recorder lets go of it, onStopped), no row.
            val wav = wavOf(id)
            trialTakes -= id
            ended(id)
            db.write { wav.delete() }
            return
        }
        if (outcome == Outcome.NO_SPEECH) {
            keyWithoutWords(id)
        }
        val inserted = insertedText.remove(id) // each insert result is saved once, right after its InsertDone
        // Unknown yet after a Cancel while recording: onStopped writes it then.
        val durationMs = samples[id]?.let { it * 1000 / 16_000 }
        // The pin stays: an Undo or Retry on the chip inserts through it, and the next take's pinTarget drops it.
        ended(id)
        redoing -= id
        db.write {
            // A null code keeps the row's error, so a history Transcribe after a restart does not blank it.
            history.finish(id, statusOf(outcome), code?.name ?: history.get(id)?.error, inserted, durationMs)
            history.applyRetention(AppGraph.settings.retention, System.currentTimeMillis(), filesDir)
        }
    }

    /** Enter or Write on a stretch with no words: nothing to type, but the key still goes and listening goes on. */
    private fun keyWithoutWords(id: String) {
        val enter = enterAfter.remove(id)
        val pressed = writeAfter.remove(id) || enter
        val again = pressed && id !in wentOn
        val computer = toComputer.remove(id)
        if (onlyWithWords.remove(id) || !pressed) return
        val pin = pins[id]
        if (again) goOn(computer)
        if (enter) scope.launch {
            typing.withLock {
                if (computer != null) enterOn(computer)
                else withContext(Dispatchers.IO) { pressEnterAfter(pin ?: editorPort.cachedPin()) }
            }
        }
    }

    override fun waiting(count: Int) {
        bubble?.waiting = count > 0
    }

    override fun haptic(kind: HapticKind) {
        if (quietHold && kind == HapticKind.TICK) { quietSigns += { haptic(kind) }; return }
        val trial = trial
        if (trialShown && trial != null) trial.haptic(kind) else bubble?.haptic(hapticConstant(kind))
    }

    // Unlike haptic, this does not go to the welcome's try: its take sounds as the bubble's does.
    override fun sound(kind: SoundKind) {
        if (quietHold && kind == SoundKind.START) quietSigns += { sound(kind) } else AppGraph.sounds.play(kind)
    }

    private var rendered: BubbleUi? = null // the last one drawn on the floating bubble

    override fun render(ui: BubbleUi) {
        val trial = trial
        if (trialShown && trial != null) return trial.render(ui)
        if (quietHold && (ui == BubbleUi.Arming || ui is BubbleUi.Recording)) { quietUi = ui; return }
        // Only the voice moved, 50 times a second: only the bubble's picture follows, so it is never late.
        val before = rendered
        rendered = ui
        if (ui is BubbleUi.Recording && before is BubbleUi.Recording && ui.locked == before.locked && !goingOn) {
            bubble?.render(ui)
            return
        }
        panel = null // the take machine's drawing replaces the not-ready panel
        // A take that has ended (typed, a chip, no speech, a failure) takes its live preview panel with it.
        if (controller.state == State.Idle) preview.take?.let { onPreview(Preview.Event.Done(it)) }
        val bubble = bubble ?: return
        // Enter or Write goes straight on to the next take: the bubble keeps its listening look until that one listens,
        // also when nothing was said.
        if (goingOn && ui is BubbleUi.Chip && ui.code == Code.NO_SPEECH) return
        val between = goingOn && (ui is BubbleUi.Processing || ui == BubbleUi.Arming)
        if (!between) goingOn = false
        bubble.render(if (between) BubbleUi.Recording(0f, locked = true, elapsedMs = 0) else ui)
        // Keyed on the take, not on the drawing: a warning chip while it records must not let the screen dim.
        bubble.keepScreenOn(controller.state.let { it is State.Arming || it is State.Recording })
        if (controller.busy && AppGraph.settings.bubbleTucked) post { comeOut() } // a take started some other way
        updateButtons()
        // A take can end away from an eligible field, and a chip stays until it goes: going idle places the bubble again,
        // which hides it then. Posted, so the placement sees the controller after this effect batch and never calls it
        // back from inside a port call.
        if (ui == BubbleUi.Idle) post(::place)
    }

    // Handler compares tokens by identity; interned, equal ids are the same token.
    override fun schedule(id: String, kind: TimerKind, delayMs: Long) {
        main.postAtTime({ controller.onTimer(id, kind) }, id.intern(), SystemClock.uptimeMillis() + delayMs)
    }

    override fun cancelTimers(id: String) = main.removeCallbacksAndMessages(id.intern())

    override fun copy(text: String): Boolean = editorPort.copyToClipboard(text)

    internal var plan: (File) -> List<Chunk> = WavChunks::plan // tests make it throw

    override fun retranscribe(id: String) {
        val held = use(id, AppGraph.settings.model) // the model chosen when it was asked for, as a take gets at its press
        redoing += id
        queue.cancel(id) // a Retry never joins an old failed session still waiting for its finish
        chunkTexts.remove(id)
        val request = Any()
        requests[id] = request
        // A delete has the model, so the existing model-unavailable path, before any queue work.
        if (!held) {
            post { if (requests[id] === request) controller.onEvent(Event.TranscriptFailed(id, Code.NO_MODEL)) }
            return
        }
        val wav = wavOf(id)
        val recorder = finishing[id]
        scope.launch(Dispatchers.IO) {
            try {
                // An Undo right after Cancel plans the finished WAV, not the prefix on disk now; after 2 s it plans
                // what is there.
                if (recorder?.awaitStopped(2_000) == false) Log.w(TAG, "take_undo_wait_timeout")
                val chunks = try {
                    if (wav.length() < WavWriter.HEADER_BYTES) null else plan(wav)
                } catch (e: IOException) {
                    null
                }
                if (chunks == null) {
                    post { controller.onEvent(Event.TranscriptFailed(id, Code.AUDIO_MISSING)) }
                    return@launch
                }
                // A deliberate manual override, still gated by Silero: the user tapped Transcribe, so when no chunk
                // has a frame above -55 dBFS every chunk still goes to the engine instead of being refused on its
                // level. Silero checks each one like any other chunk, and one it hears no speech in keeps no text.
                val asked = if (chunks.none { it.hasSpeech }) chunks.map { it.copy(hasSpeech = true) } else chunks
                // On main, where deleteSession runs: a request it dropped while the WAV was planned starts nothing.
                post {
                    if (requests[id] !== request) return@post
                    queue.ensureLoaded(id)
                    asked.forEach { queue.submit(id, wav.path, it) }
                    queue.finish(id, asked.size)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // unexpected, from a file call: the take fails on its chip instead of the process
                Log.w(TAG, "take_retranscribe_error ${e.javaClass.name}") // the class only: a message can carry text
                post { controller.onEvent(Event.TranscriptFailed(id, Code.AUDIO_MISSING)) }
            }
        }
    }

    // TranscriptionQueue.Listener: called on the queue's worker under its lock, so each one only posts.

    override fun onLoading(sessionId: String) = post { controller.onEvent(Event.ModelLoading(sessionId)) }

    override fun onLoaded(sessionId: String) = post { controller.onModelLoaded(sessionId) }

    override fun onChunkDone(sessionId: String, index: Int, text: String, rawText: String) = post {
        // Only a live take's result, or a retranscription's, counts. A silent chunk is answered at once and can arrive
        // after its take has ended: saving it would bring back chunk texts nothing removes, onto a finished row.
        if (sessionId != Session.sessionId(controller.state) && sessionId !in redoing && !controller.holds(sessionId)) return@post
        val texts = chunkTexts.getOrPut(sessionId) { sortedMapOf() }.apply { put(index, text) }
        val count = texts.size
        // A live take's truncated chunk comes here before onFailed, so its partial text is saved too. A Retry's or history
        // Transcribe's is not: its row stays terminal while it runs, and History would show and copy the text before the
        // end. Its text reaches the row when it ends (stage), and a failed one leaves the row as it was. The try's has no row.
        if (sessionId !in redoing && sessionId !in trialTakes) {
            val partial = joinChunks(texts.values.toList())
            db.write { history.saveChunk(sessionId, count, partial) }
        }
        controller.onEvent(Event.ChunkDone(sessionId, count, totals[sessionId]))
    }

    // The session has ended, so its chunk texts go: onDone brings all of them, and no chunk follows a failure.
    // Its model is no longer needed after its queue result either: the lease goes now, whatever then happens to the
    // text. A failed history save, say, never reaches saveOutcome or deleteSession.
    override fun onDone(sessionId: String, texts: List<String>, rawTexts: List<String>, speech: Boolean, language: String?) =
        post {
            chunkTexts.remove(sessionId)
            release(sessionId)
            controller.onQueueDone(sessionId, texts, rawTexts, speech, language)
        }

    override fun onFailed(sessionId: String, code: Code) = post {
        chunkTexts.remove(sessionId)
        release(sessionId)
        controller.onEvent(Event.TranscriptFailed(sessionId, code))
    }

    // ForegroundListener

    override fun onForegroundStarted() = post { controller.onForegroundStarted() }

    override fun onForegroundDenied() {
        Log.i(TAG, "take_denied")
        post { controller.onForegroundDenied() }
    }

    override fun onForegroundStopped() = post { controller.onForegroundStopped() }

    // ServiceListener

    override fun onServiceConnected(service: DictationAccessibilityService) {
        this.service = service
        val windows = service.getSystemService(WindowManager::class.java)
        windowManager = windows
        relay = TouchRelay(Gesture(ViewConfiguration.get(service).scaledTouchSlop.toFloat()), ::onTouchOutput)
        picks = PickWindows(service, windows)
        notice = pe.boniface.lipi.a11y.Notice(service, windows)
        // The lock screen hides the bubble (place). The screen going off hides it at once: after a timeout the phone
        // may lock only seconds later, and the bubble would wait on the lock screen. These broadcasts only ask for a new
        // placement: whether the screen is off is read live (screenOff), never kept, since a kept flag that missed its
        // broadcast (the service restarted while the phone slept, a broadcast held back) hid the bubble until the
        // service restarted.
        service.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                shownAt = null
                place()
            }
        }, android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_SCREEN_OFF)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
            addAction(android.content.Intent.ACTION_USER_PRESENT)
        }, android.content.Context.RECEIVER_NOT_EXPORTED)
        controls = BubbleControls(service, windows).also {
            it.onDrag = { dx, dy, first ->
                if (first) {
                    dragOrigin = bubble?.boundsOnScreen()
                    dragX = dragOrigin?.left ?: 0
                    dragY = dragOrigin?.top ?: 0
                }
                moveDragged(dx, dy)
            }
            it.onDragEnd = ::saveDrop
        }
        touchSlop = ViewConfiguration.get(service).scaledTouchSlop.toFloat()
        bubble = BubbleWindow(service, windows, ::onBubbleTouch, ::onChipAction).also {
            it.onDropped = ::place // found gone: the touch on it ends at once and the window comes back, with no focus event
            it.restyle(AppGraph.settings.bubbleStyle, AppGraph.settings.voiceLook, AppGraph.settings.palette, AppGraph.settings.bubbleOutline)
            service.bubble = it
        }
        shownAt = null
        touching = false
        collectDownloads()
        returnToApp(service)
    }

    private fun collectDownloads() {
        downloadsJob?.cancel()
        val states = downloadStates()
        // What is known already counts from now, not from the collector's first turn: a tap right after the service
        // connects reads the shared state as it is.
        if (states is StateFlow) downloads = states.value
        bubble?.grey = greyNow()
        downloadsJob = scope.launch {
            states.collect {
                downloads = it
                bubble?.grey = greyNow()
                followDownload()
            }
        }
    }

    /**
     * The panel for a tap now, or null when the take may start: only once the chosen model is known to be usable. Not
     * known yet (the first seconds after the process starts, while a file already on disk is checked) reads as being
     * prepared: the panel says so, and goes as soon as the model turns out usable (followDownload).
     */
    private fun notReady(): BubbleUi.NotReady? =
        Readiness.speech(verified = false, downloads[AppGraph.settings.model])?.let { BubbleUi.NotReady(it.wait, it.percent) }

    /**
     * The floating bubble's grey look: the microphone off, or the chosen model not usable yet (as its panel would say);
     * null once a tap listens. Read again whenever the bubble shows and whenever a download changes.
     */
    private fun greyNow(): Grey? = when {
        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> Grey.MIC_OFF
        else -> notReady()?.let { Grey.of(it.wait, it.percent) }
    }

    private fun showPanel(ui: BubbleUi.NotReady) {
        val bubble = bubble ?: return
        panel = ui
        panelAt = SystemClock.uptimeMillis()
        bubble.render(ui)
    }

    /** The panel goes; the bubble draws what the take machine last asked for, which is idle while a panel can show. */
    private fun hidePanel() {
        if (panel == null) return
        panel = null
        bubble?.render(BubbleUi.Idle)
    }

    /**
     * A panel on screen follows the download: drawn again when the reason changes, or when the download passes the next
     * 10% and a second has gone by since the last change, and gone once the model is usable. So TalkBack, which reads
     * it as it comes, never counts every percent, and the words never flicker.
     */
    private fun followDownload() {
        val shown = panel ?: return
        val now = notReady()
        when {
            now == null -> hidePanel()
            now.wait != shown.wait -> showPanel(now)
            now.percent / 10 != shown.percent / 10 && SystemClock.uptimeMillis() - panelAt >= 1_000 -> showPanel(now)
        }
    }

    // The bubble window's buttons. The not-ready panel is no take's: its Open opens the speech models, and its timer's
    // DISMISS puts it away. Every other action is the take machine's.
    private fun onChipAction(action: ChipAction) {
        if (panel == null) return controller.onChip(action)
        hidePanel()
        if (action == ChipAction.OPEN_SPEECH) openSpeechModels()
    }

    /** The panel's Open: the app, on its speech models, which name the chosen model and what its download needs. */
    private fun openSpeechModels() {
        val service = service ?: return
        val intent = service.packageManager.getLaunchIntentForPackage(service.packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_OPEN_SPEECH_MODELS, true)
        try {
            service.startActivity(intent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "open_models_failed ${e.javaClass.name}")
        }
    }

    /**
     * The owner turned the service on within 10 minutes of Agree and open settings on the bubble step
     * (Settings.accessibilityWait, set then): the app comes back to the front by itself, once per wait, on the step
     * after the bubble's, instead of leaving the owner in Android's settings. A service the system binds may start an
     * activity from the background, but Android can still refuse the start without a word, so the wait stays for
     * MainActivity to end on its next resume, and the owner's own return then counts as it always did.
     */
    private fun returnToApp(service: DictationAccessibilityService) {
        val since = AppGraph.settings.accessibilityWait ?: return
        if (since == answeredWait || !Settings.recentWait(since, System.currentTimeMillis())) return
        answeredWait = since // the switch turned off and on again before the owner is back brings nothing more
        val intent = service.packageManager.getLaunchIntentForPackage(service.packageName) ?: return
        // Into the app's own task: CLEAR_TOP closes Android's settings if they opened on top of the app in that task, and
        // SINGLE_TOP hands the intent to the activity already there, which keeps the step it shows.
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_BACK_FROM_ACCESSIBILITY, true)
        try {
            service.startActivity(intent)
            Log.i(TAG, "return_started")
        } catch (e: RuntimeException) {
            Log.w(TAG, "return_failed ${e.javaClass.name}")
        }
    }

    override fun onServiceGone() {
        // The system removed the window with the service: nothing may lay it out again, and a finger on it never sends
        // its UP, so the touch is cancelled once the bubble is gone. Nothing keeps the dead service either.
        closeTouchpad()
        bubble?.dispose() // its chip's dismissal timer would otherwise dismiss the next window's chip
        bubble = null
        service = null
        windowManager = null
        notice = null
        shownAt = null
        touching = false
        downloadsJob?.cancel()
        downloadsJob = null
        panel = null
        held = false
        relay?.hide()
        post { controller.onServiceGone() }
    }

    override fun onFieldChanged(field: FocusTracker.Field?, key: DictationAccessibilityService.FocusKey?) {
        val now = SystemClock.uptimeMillis()
        if (field != null) {
            focus.focused(field, now)
        } else {
            focus.lost(now)
            main.removeCallbacks(recheck)
            main.postDelayed(recheck, focus.hideDelayMs) // when the grace period is over
        }
        if (key != geometryFocus) { // the live preview's geometry was the last focus's
            geometryFocus = key
            geometry = null
            geometryAskedAt = -GEOMETRY_MS
            if (previewUi != PreviewUi.Hidden) showPreview() // hidden until the new focus's answer
        }
        refreshGeometry()
        place()
    }

    /**
     * The owner changed the bubble in Settings (its size, transparency, snap, or Reset position): a bubble on screen
     * takes it at once, placed again for its size and spot. Main thread.
     */
    fun bubbleSettingsChanged() {
        val bubble = bubble ?: return
        bubble.restyle(AppGraph.settings.bubbleStyle, AppGraph.settings.voiceLook, AppGraph.settings.palette, AppGraph.settings.bubbleOutline)
        shownAt = null // the spot depends on the size
        place()
        showPreview()
        updateButtons() // buttons on screen take a new theme at once
    }

    /** Live preview: runs the preview's reducer and its effects. Main thread; never calls the controller. */
    private fun onPreview(event: Preview.Event) {
        val (next, effects) = Preview.reduce(preview, event)
        preview = next
        refreshGeometry() // at a take's start, and then at most every GEOMETRY_MS
        for (effect in effects) when (effect) {
            is Preview.Effect.EndStream -> {
                feed?.stop()
                serverFeed?.stop()
            }
            is Preview.Effect.Show -> {
                previewUi = effect.ui
                updateButtons()
                showPreview()
            }
        }
    }

    /**
     * Live preview: the panel where the owner chose, from the cached geometry only; hidden until the worker has read it
     * for this field.
     */
    private fun showPreview() {
        val bubble = bubble ?: return
        val metrics = windowManager?.currentWindowMetrics
        val geometry = geometry
        if (previewUi == PreviewUi.Hidden || metrics == null || geometry == null || touchpad != null) return bubble.hidePreview()
        // Through a Lipi server the bubble has buttons above and below it: the words go across the top of the screen.
        val where = if (ServerMode.isSet()) pe.boniface.lipi.core.session.PreviewPlace.SIDE
        else AppGraph.settings.livePreviewPlace
        bubble.showPreview(previewUi, area(metrics), geometry.imeTop.takeUnless { overKeyboard }, geometry.line, where, controls?.lower)
    }

    /** The circle's side in pixels: its touch target, at the size the owner picked (48 dp before the service connects). */
    private val bubblePx get() = bubble?.sizePx ?: px(48)

    /**
     * Shows the bubble at its spot for the focused field, or hides it. Every window event reports focus again, our own
     * moves and a keyboard coming or going included, with no new field: so the spot is computed on every report, and
     * only an unchanged spot is a no-op.
     */
    /** The screen went off and the phone has not been unlocked since: the bubble stays hidden. */
    /** The screen is off now, asked of the system each time. */
    private val screenOff: Boolean
        get() = service?.getSystemService(android.os.PowerManager::class.java)?.isInteractive == false

    private var lastHideWhy: String? = null

    private fun place() {
        placeNow()
        followLink()
    }

    @Volatile private var megaShown = false

    /** The server's connection is open while the bubble's buttons show, ready for the next take, and closed otherwise. */
    private fun followLink() {
        val mega = active && bubble?.shown == true
        if (mega == megaShown) return
        megaShown = mega
        ServerLink.keep = { megaShown || controller.busy }
        val server = ServerConfig(AppGraph.settings.serverUrl.trim(), AppGraph.settings.serverKey)
        if (server.usable) scope.launch(Dispatchers.IO) { ServerLink.touch(server) }
    }

    private fun placeNow() {
        val bubble = bubble ?: return
        // With a computer chosen the bubble shows everywhere: no text box means the take is typed on the computer.
        val always = AppGraph.settings.bubbleAlways || stickyComputer != null
        // Never on the lock screen, unless a take is running.
        val locked = (screenOff || service?.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) &&
            !controller.busy
        // Put away (dropped on the x, Hide bubble, or the tile): gone until the next text box or keyboard, or until
        // shown again; a running take keeps it. The box it was put away in doesn't bring it back.
        val ime = service?.imeBounds() != null
        val field = editorPort.cachedPin()?.generation
        if (AppGraph.settings.bubbleHidden && ((ime && !imeWasUp) || (field != null && field != hiddenIn))) {
            AppGraph.settings.bubbleHidden = false
            pe.boniface.lipi.ui.BubbleTile.refresh(app)
        }
        imeWasUp = ime
        val putAway = AppGraph.settings.bubbleHidden && !controller.busy
        val noField = !always && !focus.visible(SystemClock.uptimeMillis(), controller.busy)
        if (locked || putAway || noField) {
            // Why it hides, once per change: a bubble that never comes back must be explainable from the log.
            val why = when {
                screenOff -> "screen_off"
                locked -> "keyguard"
                putAway -> "put_away"
                else -> "no_field"
            }
            if (why != lastHideWhy) Log.i(TAG, "bubble_hidden why=$why ime=$ime")
            lastHideWhy = why
            controls?.hide()
            closeTouchpad()
            touching = false
            relay?.hide() // the classifier will never see the UP of a finger on a removed window
            hidePanel() // so the next field's bubble doesn't come back with it
            bubble.hide()
            shownAt = null
            return
        }
        // A relayout found the window gone under the finger: that UP never comes, so the touch ends as a hide ends it.
        if (touching && !bubble.shown) {
            touching = false
            relay?.hide()
        }
        bubble.grey = greyNow() // the microphone may have been allowed or taken away since it last showed
        if (touching) return // the window stays under the finger; the UP places it again
        // Which computers are online, for the switch: at most every 10 s, and the controls redrawn after.
        if (ServerMode.isSet()) scope.launch { Hub.refresh(); updateButtons() }
        lastHideWhy = null
        bubble.faint = !active
        bubble.tucked = tuckedNow
        val spot = spot() ?: run { Log.i(TAG, "bubble_hidden why=no_spot"); return }
        if (spot == shownAt && bubble.shown && bubble.attached) return // a window the system dropped is added again
        if (!bubble.show(spot.first, spot.second)) return // tried again at the next focus report
        shownAt = spot
        logShown(spot)
        updateButtons()
        if (previewUi != PreviewUi.Hidden) showPreview() // the panel follows the bubble
    }

    // ponytail: one fixed gap above the keyboard for every app. 72 dp clears a chat app's input bar (up to 64 dp, with
    // Send at its right end) on the keyboard; remembering the height the user drags the bubble to would lift the limit.
    private val imeGapDp = 72

    /**
     * The circle's top-left in screen pixels. Until the owner drags it: at the right edge, above the keyboard or clear of
     * the bottom inset. After a drag: where it was dropped (Settings.bubbleSpot), above the keyboard unless it was
     * dropped with the keyboard open (Settings.bubbleOverKeyboard), and moved up or down
     * just enough to keep off the line the text cursor is on.
     */
    private fun spot(): Pair<Int, Int>? {
        val (out, y) = baseSpot() ?: return null
        val pinned = AppGraph.settings.bubbleSpot
        val x = windowManager?.currentWindowMetrics?.takeIf { pinned != null && tuckedNow }
            ?.let { BubblePlacement.tuckedX(pinned!!, area(it), bubblePx) } ?: out
        // Active, Write and Enter sit under the bubble: it rises only as far as it must to keep them above the keyboard
        // and the screen's bottom. The saved spot stays as it is.
        val reserve = if (active) controls?.belowPx ?: 0 else 0
        if (reserve == 0) return x to y
        val metrics = windowManager?.currentWindowMetrics ?: return x to y
        val area = area(metrics)
        val floor = minOf(area.bottom, service?.imeBounds()?.top.takeUnless { overKeyboard } ?: area.bottom)
        val over = if (stickyComputer in Hub.points) controls?.abovePx ?: 0 else 0 // the touchpad's button is the topmost
        return x to minOf(y, floor - reserve - bubblePx).coerceAtLeast(area.top + over)
    }

    /** The bubble can hide behind the edge: the mega one always, the mini one not while a take needs it. */
    private val canTuck get() = AppGraph.settings.bubbleTuck && (active || !controller.busy)

    /**
     * It hides there now, half off the screen. The mini bubble is faint, and a tap, a hold, a drag or a take brings it
     * out. The mega bubble looks and works as ever, its buttons half off with it, and only a drag brings it out.
     */
    private val tuckedNow get() = AppGraph.settings.bubbleTucked && canTuck && AppGraph.settings.bubbleSpot != null

    /** The mini bubble slides out from behind the edge. */
    private fun comeOut() {
        if (!AppGraph.settings.bubbleTucked || active) return
        AppGraph.settings.bubbleTucked = false
        glideToSpot()
    }

    /** The owner dropped the bubble with the keyboard open: the keyboard doesn't move it. */
    private val overKeyboard get() = AppGraph.settings.bubbleOverKeyboard && AppGraph.settings.bubbleSpot != null

    private fun baseSpot(): Pair<Int, Int>? {
        val metrics = windowManager?.currentWindowMetrics ?: return null
        val area = area(metrics)
        val ime = service?.imeBounds()
        val pinned = AppGraph.settings.bubbleSpot ?: return BubblePlacement.place(
            area.copy(bottom = metrics.bounds.bottom), ime?.let { BubblePlacement.Box(it.left, it.top, it.right, it.bottom) },
            metrics.bounds.bottom - area.bottom, bubblePx, px(imeGapDp), px(96), BubblePlacement.Side.RIGHT,
        )
        val (x, y) = BubblePlacement.at(pinned, area, bubblePx, ime?.top.takeUnless { overKeyboard })
        val line = service?.cursorLine() ?: return x to y
        val bottom = minOf(area.bottom, ime?.top ?: area.bottom)
        return x to BubblePlacement.clear(x, y, bubblePx, BubblePlacement.Box(line.left, line.top, line.right, line.bottom), area.top, bottom, px(8))
    }

    /**
     * Where the bubble can go, in screen pixels: the window metrics' bounds (the width BubbleWindow picks a side from)
     * less the system bars and the cutout, so it never sits on a navigation bar, the status bar or a cutout.
     */
    private fun area(metrics: WindowMetrics): BubblePlacement.Box {
        val b = metrics.bounds
        val inset = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return BubblePlacement.Box(b.left + inset.left, b.top + inset.top, b.right - inset.right, b.bottom - inset.bottom)
    }

    /**
     * android/tools/fgs-gate.sh taps the middle of the last such line, so it is written once the window has laid out at
     * [spot], after the next frame's traversal. The numbers are the spot this class passed, never params.x, which
     * counts from the right edge under END gravity.
     */
    private fun logShown(spot: Pair<Int, Int>) {
        Choreographer.getInstance().postFrameCallback {
            main.post {
                when {
                    shownAt != spot -> Unit // hidden or placed again since
                    bubble?.shown != true -> Unit // found gone: the placement that adds it back logs again
                    bubble?.boundsOnScreen() == null -> logShown(spot) // not laid out yet
                    else -> Log.i(TAG, "bubble_shown x=${spot.first} y=${spot.second} w=$bubblePx h=$bubblePx")
                }
            }
        }
    }

    private fun onBubbleTouch(event: MotionEvent): Boolean {
        val relay = relay ?: return true
        if (swallowing) { // the rest of a double tap's second touch
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                swallowing = false
                touching = false
                place()
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                if (pendingTap != null) { // a second tap soon after the first: a double tap
                    main.removeCallbacks(replayTap)
                    pendingTap = null
                    swallowing = true
                    woke = false
                    toggleActive()
                    return true
                }
                // cachedPin() makes no IPC, and a focus change right after touch-down cannot move the target.
                downPin = editorPort.cachedPin()
                downAtMs = event.eventTime
                dragOrigin = bubble?.boundsOnScreen()
                dragX = dragOrigin?.left ?: 0
                dragY = dragOrigin?.top ?: 0
                picking = false
                if (controller.canStart) {
                    // Kept back: a tap, a double tap, a drag or a hold (the computers) is known only later.
                    heldDown = Triple(event.rawX, event.rawY, event.eventTime)
                    if (ServerMode.isSet()) {
                        scope.launch { Hub.refresh(everyMs = 2_000) } // fresh by the time the hold opens the list
                        main.postDelayed(openPicker, HOLD_TO_PICK_MS)
                    } else {
                        main.postDelayed(openPicker, HOLD_TO_PICK_MS) // no computers: hands the hold to the bubble
                    }
                } else {
                    relay.down(event.rawX, event.rawY, event.eventTime)
                }
            }
            MotionEvent.ACTION_MOVE -> when {
                picking -> picked = picks?.pick(event.rawX, event.rawY) ?: -1
                heldDown != null -> heldDown?.let { (x, y) ->
                    if (kotlin.math.hypot(event.rawX - x, event.rawY - y) >= touchSlop) {
                        main.removeCallbacks(openPicker)
                        flushDown()
                        relay.move(event.rawX, event.rawY, event.eventTime)
                    }
                }
                else -> {
                    // Instant mode (a hold that records): the finger slid off the bubble, any way, cancels the take there
                    // and then. Off means past the disc's edge and 12 dp more, so a thumb that rolls a little keeps it.
                    val held = (controller.state as? State.Recording)?.mode == Mode.HOLD
                    val origin = dragOrigin
                    val off = origin != null && kotlin.math.hypot(event.rawX - origin.centerX(), event.rawY - origin.centerY()) >
                        (bubble?.discPx ?: px(56).toInt()) / 2f + px(12)
                    if (held && off) {
                        relay.hide() // the rest of this touch is no tap, hold or drag
                        swallowing = true
                        bubble?.haptic(android.view.HapticFeedbackConstants.CONFIRM)
                        controller.onChip(pe.boniface.lipi.core.session.ChipAction.CANCEL)
                    } else relay.move(event.rawX, event.rawY, event.eventTime)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                main.removeCallbacks(openPicker)
                if (picking) {
                    picking = false
                    picks?.hideChoices()
                    val names = choices()
                    if (event.actionMasked == MotionEvent.ACTION_UP && picked in names.indices) {
                        // The last choice is the phone; any other a computer. It stays the target until another pick,
                        // and the take this hold recorded goes there too.
                        stickyComputer = if (picked == names.lastIndex) null else names[picked]
                        takeId()?.let { id ->
                            stickyComputer?.let { toComputer[id] = it } ?: toComputer.remove(id)
                        }
                        relay.up(event.eventTime) // the finger lifts where it picked, not on the bubble: no move first
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        relay.up(event.eventTime) // the moves went to the choices, so the bubble never saw a drag
                    } else {
                        relay.hide()
                    }
                    place()
                    updateButtons()
                    return true
                }
                val down = heldDown
                if (down != null && event.actionMasked == MotionEvent.ACTION_UP) {
                    // A quick tap: held back a moment, so a second tap can make it a double tap.
                    heldDown = null
                    pendingTap = down to event.eventTime
                    woke = tuckedNow && !active
                    if (woke) comeOut()
                    main.postDelayed(replayTap, DOUBLE_TAP_MS)
                    place()
                    return true
                }
                if (down != null) flushDown()
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    // A drag ends where the finger lifts: the input system can resample the last MOVE tens of pixels off.
                    relay.move(event.rawX, event.rawY, event.eventTime)
                    relay.up(event.eventTime)
                } else {
                    relay.hide()
                }
                place() // placements were dropped while the finger was down
            }
        }
        return true
    }

    /** The take in progress, arming or recording; null when idle. */
    private fun takeId(): String? = when (val state = controller.state) {
        is State.Arming -> state.id
        is State.Recording -> state.id
        else -> null
    }

    /** No second tap came: the held-back tap reaches the bubble, which starts or stops a take as a tap does. */
    private fun replayTap() {
        val (down, upAt) = pendingTap ?: return
        pendingTap = null
        if (woke) { // that tap only brought the bubble out from behind the edge
            woke = false
            return
        }
        if (screenOff) return // the screen went off between the taps: no take starts in the dark
        relay?.down(down.first, down.second, down.third)
        relay?.up(upAt)
        place()
    }

    /** A double tap: shows or hides the buttons around the bubble. */
    private fun toggleActive() {
        active = !active
        if (active) AppGraph.settings.bubbleTucked = false // back to mini, a tucked one stays where it is
        bubble?.haptic(android.view.HapticFeedbackConstants.CONFIRM)
        if (!active) {
            // The buttons go into the bubble where they are first; only then does it settle into its spot, so the two
            // never move at once.
            updateButtons()
            main.postDelayed({ if (!active) glideToSpot() }, BubbleControls.CLOSE_MS)
            return
        }
        glideToSpot() // active, it keeps room under it for the buttons, which come out as it goes
        updateButtons()
    }

    /** The bubble glides to where it belongs now, its buttons with it. */
    private fun glideToSpot() {
        bubble?.faint = !active
        bubble?.tucked = tuckedNow
        val to = if (bubble?.shown == true) spot() else null
        if (to != null) {
            shownAt = to // where it is headed: a focus report meanwhile doesn't jump it there
            bubble?.glide(to.first, to.second) {
                updateButtons()
                if (previewUi != PreviewUi.Hidden) showPreview()
            }
            updateButtons() // also with no way to go, or animations off: then it takes no step
        }
        place()
    }

    private val looks by lazy { pe.boniface.lipi.data.DeviceLooks(AppGraph.settings) }

    /** What a hold can slide to: the computers online, then the phone. */
    private fun choices(): List<String> = Hub.devices + pe.boniface.lipi.data.DeviceLooks.PHONE

    /** How a choice reads in the list: its icon and label. */
    private fun choiceText(name: String) = looks.of(name).label

    /** Backspace and Enter while active, and the tag that says where takes go, placed on the bubble as it is now. */
    private fun updateButtons() {
        val bubble = bubble
        val circle = bubble?.circle()?.takeIf { bubble.shown }
        val bounds = circle?.let { android.graphics.Rect(it[0], it[1], it[2], it[3]) }
        val takeComputer = (controller.state as? State.Recording)?.id?.let { toComputer[it] }
        val computer = takeComputer ?: stickyComputer
        if (active && bounds != null) {
            val infinite = goingOn || (controller.state as? State.Recording)?.mode == Mode.LOCKED
            // With a Lipi server, the switch: the phone and each computer online (and the target, if it went offline).
            val phone = pe.boniface.lipi.data.DeviceLooks.PHONE
            // Only once a computer was added: the phone, then every computer known, online or not (greyed).
            val computers = (AppGraph.settings.knownComputers + Hub.devices + listOfNotNull(stickyComputer)).sorted()
            val keys = if (ServerMode.isSet() && computers.isNotEmpty()) listOf(phone) + computers else emptyList()
            val targets = keys.map {
                val look = looks.of(it)
                BubbleControls.Target(it, look.label, pe.boniface.lipi.data.DeviceLooks.drawable(look.icon), it == phone || it in Hub.devices)
            }
            // The touchpad goes with the computer the words go to; switched to one without, it closes.
            val points = computer?.takeIf { it in Hub.points || it == pointsAt }
            if (touchpad != null && points != pointsAt) {
                closeTouchpad()
                if (points != null) openTouchpad(points)
            }
            controls?.show(
                // As see-through as the bubble: its idle opacity, solid while it listens.
                bounds, bubble.discPx, if (controller.busy) 1f else AppGraph.settings.bubbleStyle.opacity / 100f, targets, computer ?: phone, infinite,
                onTarget = ::chooseTarget, onBackspace = ::onBackspaceTap, onWrite = ::onWriteTap, onEnter = ::onEnterTap,
                touchpad = points?.let { touchpad != null }, onTouchpad = { toggleTouchpad(stickyComputer) },
            )
            val metrics = windowManager?.currentWindowMetrics
            if (touchpad != null && metrics != null) {
                val area = area(metrics)
                val floor = minOf(area.bottom, service?.imeBounds()?.top.takeUnless { overKeyboard } ?: area.bottom)
                val at = pe.boniface.lipi.a11y.Touchpad.spot(bounds, area, floor, app.resources.displayMetrics.density)
                touchpad?.show(at, bounds)
                bubble.pad = at
            }
        } else {
            controls?.hide()
            closeTouchpad()
        }
        // The bubble's icon says where takes go: the computer's icon, or the usual art for the phone.
        // The phone's takes show the pen.
        // The bubble keeps the pen whatever the target: the device control above Backspace says where words go.
        bubble?.targetIcon(pe.boniface.lipi.R.drawable.ic_bubble_pen)
    }

    private fun moveDragged(dx: Float, dy: Float) {
        val origin = dragOrigin ?: return
        dragX = origin.left + dx.roundToInt()
        dragY = origin.top + dy.roundToInt()
        bubble?.move(dragX, dragY)
        // Past the edge it goes faint already: let go there, it hides.
        windowManager?.let { bubble?.tucked = canTuck && BubblePlacement.pushedOff(dragX, area(it.currentWindowMetrics), bubblePx) }
        // While idle, a drag shows the x at the bottom that puts the bubble away.
        if (controller.state == State.Idle) {
            val target = dismiss ?: windowManager?.let { wm -> service?.let { DismissTarget(it, wm) } }?.also { dismiss = it }
            target?.show()
            target?.track(dragX + origin.width() / 2f, dragY + origin.height() / 2f)
        }
        shownAt = null
        updateButtons() // the controls ride along with the circle
    }

    private fun saveDrop() {
        val dropped = dismiss?.over == true
        dismiss?.hide()
        if (dropped) {
            // Let go on the x: the bubble goes away until Show bubble or the tile brings it back. Its spot is kept.
            AppGraph.settings.bubbleHidden = true
            AppGraph.settings.bubbleTucked = false
            markHidden()
            AppGraph.bubbleMoved()
            pe.boniface.lipi.ui.BubbleTile.refresh(app)
            post {
                place()
                notify(app.getString(pe.boniface.lipi.R.string.bubble_put_away), 3_000)
            }
            return
        }
        val it = windowManager ?: return
        AppGraph.settings.bubbleSpot = BubblePlacement.spotOf(
            dragX, dragY, area(it.currentWindowMetrics), bubblePx, imeTop = null, AppGraph.settings.bubbleSnap,
        )
        AppGraph.settings.bubbleTucked = canTuck && BubblePlacement.pushedOff(dragX, area(it.currentWindowMetrics), bubblePx)
        AppGraph.settings.bubbleOverKeyboard = service?.imeBounds() != null
        glideToSpot() // to the edge, behind it, or back inside the screen: never a jump
        AppGraph.bubbleMoved()
    }

    private fun onTouchOutput(output: TouchOutput) {
        when (output) {
            // From where the circle was at ACTION_DOWN: show() ignores a spot while a finger is down, and params.x
            // counts from the right edge under END gravity.
            is TouchOutput.DragBy -> moveDragged(output.dx, output.dy)
            // It stays where it is let go, kept on screen, on the keyboard too, and at the nearer edge with Snap to
            // screen edge; the UP's placement puts it there. Settings > Bubble hears of it for its Reset position.
            is TouchOutput.DragEnd -> saveDrop()
            else -> Unit
        }
        // Before the chosen model is usable a tap never listens: the panel says why. A drag still moves the bubble.
        if (output == TouchOutput.Press && controller.state == State.Idle && notReady() != null) held = true
        if (held) {
            // A second tap puts the panel away again.
            if (output is TouchOutput.Release) if (panel != null) hidePanel() else notReady()?.let(::showPanel)
            if (output is TouchOutput.Release || output is TouchOutput.DragEnd || output == TouchOutput.Cancelled) held = false
            return
        }
        controller.onTouch(output)
    }
}

/**
 * The welcome's try (ui.TryOnce): the bubble it draws in the welcome screen, and where its take's words go. Its takes run
 * through the same take machine, microphone and model as the floating bubble's (AndroidPorts.trialTouch).
 */
interface TrialHost {
    fun render(ui: BubbleUi)
    fun haptic(kind: HapticKind)
    fun words(text: String)
}

/** How long a finger rests on the bubble before it counts as a hold (shorter is a tap). */
private const val HOLD_TO_PICK_MS = 200L

/** How long after a tap a second one makes a double tap; a single tap waits this long before it acts. */
private const val DOUBLE_TAP_MS = 250L

/** Enter held for less than this is a tap, not words. */
private const val ENTER_TAP_MS = 300L

/** Volume up held this long while a take listens closes it; shorter ends it and types the words. */
private const val CLOSE_HOLD_MS = 500L

/** Between a take's text and its Enter: a web terminal (xterm.js) takes the text up a moment late, and an Enter right behind it empties the field first. */
private const val ENTER_GAP_MS = 80L

/** The same with the sounds on: a new sound stops the last one, so the paste's gets time to be heard before the Enter's. */
private const val ENTER_SOUND_GAP_MS = 300L

/** After a take's Enter, before the next take's text: a chat app empties its box, or builds it again, once a message is sent. */
private const val SENT_GAP_MS = 300L
