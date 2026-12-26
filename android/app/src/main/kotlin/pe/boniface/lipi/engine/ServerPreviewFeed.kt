package pe.boniface.lipi.engine

import pe.boniface.lipi.app.AppGraph
import pe.boniface.lipi.audio.PcmRing
import pe.boniface.lipi.core.session.Preview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Live preview through the owner's Lipi server: sends the take's audio to its live decode as the owner talks, and
 * reports the words it hears so far. The preview only shows words: the take's text still comes from the usual
 * transcription when it stops. Same calls as [PreviewFeed]; [events] runs on the worker: post from it.
 */
class ServerPreviewFeed(
    private val scope: CoroutineScope, // one worker
    private val events: (Preview.Event) -> Unit,
) {
    private var job: Job? = null
    @Volatile private var ending: Job? = null

    /** Starts feeding [take] from [ring], ending any take still fed. Main thread. */
    fun start(take: String, ring: PcmRing) {
        stop()
        val before = ending
        val opened = Opened()
        this.opened = opened
        job = scope.launch {
            var id: String? = null
            try {
                before?.join() // the server hears one live take at a time
                if (ServerLink.slow) return@launch events(Preview.Event.Behind(take)) // the take's text needs it all
                id = begin(opened) ?: return@launch events(Preview.Event.Failed(take))
                feed(take, id, ring)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                // Before the start is answered it is a server that is away, or still loading its model.
                if (isActive && id != null) ServerLink.wasSlow()
                events(Preview.Event.Behind(take))
            } catch (e: Exception) { // anything unexpected ends the preview, never the take
                events(Preview.Event.Failed(take))
            }
        }
    }

    /** The server's id of a take, once it has one: each take closes its own, never the next one's. */
    private class Opened { @Volatile var id: String? = null }
    private var opened = Opened()
    @Volatile private var current: HttpURLConnection? = null

    /** Stops feeding and drops the server's live take. Main thread; again is a no-op. */
    fun stop() {
        val job = job ?: return
        this.job = null
        val opened = opened
        job.cancel()
        // The worker is blocked in a request: one a slow connection still carries is dropped, for the take's own audio.
        CoroutineScope(Dispatchers.IO).launch {
            delay(DROP_AFTER_MS)
            if (!job.isCompleted) current?.disconnect()
        }
        ending = scope.launch {
            job.join()
            opened.id?.let { id -> runCatching { post("/v1/live/$id/cancel", ByteArray(0), "application/json") } }
        }
    }

    /** Returns once the last take [stop] ended is dropped on the server. */
    suspend fun awaitEnded() {
        ending?.join()
    }

    private fun begin(opened: Opened): String? {
        fun ask() = post("/v1/live/start", ByteArray(0), "application/json")
        val (code, body) = try {
            ask()
        } catch (e: IOException) { // a connection left open can turn out dead
            if (e is SocketTimeoutException || e is ConnectException) throw e
            ask()
        }
        if (code != 200) return null
        return JSONObject(body).getString("id").also { opened.id = it }
    }

    private suspend fun CoroutineScope.feed(take: String, id: String, ring: PcmRing) {
        val batch = ShortArray(MAX_BATCH)
        var committed = ""
        var tentative = ""
        while (isActive) {
            if (ring.overflowed) return events(Preview.Event.Behind(take))
            val n = minOf(ring.available, MAX_BATCH.toLong()).toInt()
            if (n < MIN_BATCH) {
                delay(POLL_MS)
                continue
            }
            val waiting = ring.available
            ring.read(batch, 0, n)
            val bytes = ByteArray(n * 2)
            for (i in 0 until n) {
                val s = batch[i].toInt()
                bytes[2 * i] = (s and 0xff).toByte()
                bytes[2 * i + 1] = ((s shr 8) and 0xff).toByte()
            }
            val (code, body) = post("/v1/live/$id/audio", bytes, "application/octet-stream")
            if (code != 200) return events(Preview.Event.Failed(take))
            // Audio piles up faster than it goes out (a full batch took longer than it lasts): the words would only
            // come later and later, and hold up the take's text at the stop.
            if (ring.available > BEHIND && ring.available >= waiting) {
                ServerLink.wasSlow()
                return events(Preview.Event.Behind(take))
            }
            val reply = JSONObject(body)
            val c = reply.optString("committed")
            val t = reply.optString("tentative")
            if (c != committed || t != tentative) {
                committed = c
                tentative = t
                events(Preview.Event.Text(take, committed, tentative))
            }
        }
    }

    /** One POST to the server; the status and the body. Blocking: the worker runs on the IO pool. */
    private fun post(path: String, body: ByteArray, type: String): Pair<Int, String> {
        val server = AppGraph.speechServer
        val connection = URL(server.url.trimEnd('/') + path).openConnection() as HttpURLConnection
        current = connection
        try {
            ServerLink.prepare(connection)
            connection.connectTimeout = 3_000
            connection.readTimeout = 10_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer ${server.key.trim()}")
            connection.setRequestProperty("Content-Type", type)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val text = (if (code < 400) connection.inputStream else connection.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            return code to text
        } finally {
            current = null
            connection.disconnect()
        }
    }

    private companion object {
        const val POLL_MS = 100L
        const val DROP_AFTER_MS = 500L
        const val BEHIND = 16_000 * Preview.BEHIND_MS / 1_000
        const val MIN_BATCH = 16_000 * 3 / 10 // 300 ms: a call at most about 3 times a second while audio flows
        const val MAX_BATCH = 16_000 * 2 // 2 s, to catch up after a slow call
    }
}
