package pe.boniface.lipi.engine

import android.os.SystemClock
import android.util.Log
import pe.boniface.lipi.audio.OpusOgg
import pe.boniface.lipi.core.audio.WavWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The owner's own Lipi server: base URL (e.g. http://192.168.1.10:8350) and its device key. */
data class ServerConfig(val url: String, val key: String) {
    val usable: Boolean get() = url.startsWith("http://") || url.startsWith("https://")

    /** The same for [computer], through the server; the server itself when empty. */
    fun on(computer: String): ServerConfig =
        if (computer.isEmpty()) this
        else copy(url = url.trimEnd('/') + "/v1/on/" + java.net.URLEncoder.encode(computer, "UTF-8").replace("+", "%20"))
}

/**
 * Transcribes on the owner's Lipi server when one is set, and on the phone otherwise.
 *
 * Each chunk goes to the server first; when it can't be reached or fails, the chunk runs on [local], loading the
 * take's model then. [load] is deferred while a server is set, so a take that the server serves never loads a model
 * on the phone. After a failure the server is skipped for [RETRY_AFTER_MS], so a take away from home doesn't wait on
 * a connect timeout for every chunk.
 */
class ServerEngine(
    private val local: Engine,
    private val onlyServer: () -> Boolean = { false },
    private val pack: (ByteArray) -> ByteArray = OpusOgg::encode, // PCM16 to an Ogg Opus file
    private val config: () -> ServerConfig?,
) : Engine {
    private val lock = Any()
    private var wantedModel: String? = null // the model the queue asked for while a server was set
    private var wantedThreads = 0
    private var localModel: String? = null // the model loaded in :engine by us
    private var serverDownUntil = 0L

    private fun server(): ServerConfig? = config()?.takeIf { it.usable }

    override val isAlive: Boolean
        get() = if (server() != null) true else local.isAlive

    override suspend fun load(modelPath: String, threads: Int): Int {
        if (server() != null) {
            synchronized(lock) {
                wantedModel = modelPath
                wantedThreads = threads
            }
            return 0
        }
        val status = local.load(modelPath, threads)
        synchronized(lock) { localModel = if (status == 0) modelPath else null }
        return status
    }

    override suspend fun transcribe(
        wavPath: String,
        fromSample: Long,
        toSample: Long,
        language: String?,
        allowRetry: Boolean,
        speechCheck: Boolean,
        token: Long,
    ): EngineResult {
        val server = server()
        val only = server != null && onlyServer()
        if (server != null && (only || SystemClock.elapsedRealtime() >= synchronized(lock) { serverDownUntil })) {
            val text = runCatching { postChunk(server, File(wavPath), fromSample, toSample) }
                .onFailure { Log.w(TAG, "server_failed ${it.javaClass.simpleName}") }
                .getOrNull()
            if (text != null) {
                return EngineResult(0, text, text, false, false, false, 0f, 0L)
            }
            synchronized(lock) { serverDownUntil = SystemClock.elapsedRealtime() + RETRY_AFTER_MS }
            // Server only: no fallback to the phone. Status 3, as with no model, so the take keeps its audio to retry.
            if (only) return EngineResult(3, "", "", false, false, false, 0f, 0L)
        }
        // On the phone: load the take's model first if the server path deferred it.
        val (model, threads) = synchronized(lock) {
            if (!local.isAlive) localModel = null
            (wantedModel ?: localModel) to wantedThreads
        }
        if (model == ServerMode.NO_LOCAL_MODEL) {
            // The server failed and the phone has no model: status 3, a missing model file.
            return EngineResult(3, "", "", false, false, false, 0f, 0L)
        }
        if (model != null && model != synchronized(lock) { localModel }) {
            val status = local.load(model, threads.coerceAtLeast(1))
            if (status != 0) return EngineResult(status, "", "", false, false, false, 0f, 0L)
            synchronized(lock) { localModel = model }
        }
        return local.transcribe(wavPath, fromSample, toSample, language, allowRetry, speechCheck, token)
    }

    override fun abort(token: Long) = local.abort(token)

    override suspend fun unload() {
        synchronized(lock) {
            wantedModel = null
            localModel = null
        }
        local.unload()
    }

    override suspend fun streamBegin(token: Long, modelFile: String): Int = local.streamBegin(token, modelFile)

    override suspend fun streamFeed(token: Long, pcm: ShortArray, n: Int): StreamUpdate? = local.streamFeed(token, pcm, n)

    /**
     * Sends samples [from, to) of a 16 kHz mono PCM16 WAV and returns the server's text. Throws on any failure. On
     * mobile data or a slow connection the audio goes packed, or as it is when the phone can't pack it or the server
     * can't read it.
     */
    private suspend fun postChunk(server: ServerConfig, wav: File, from: Long, to: Long): String {
        val plain = withContext(Dispatchers.IO) { wavSlice(wav, from, to) }
        val start = SystemClock.elapsedRealtime()
        val packed = if (!ServerLink.packs) null else withContext(Dispatchers.IO) {
            runCatching { pack(plain.copyOfRange(WavWriter.HEADER_BYTES, plain.size)) }
                .onFailure { Log.w(TAG, "pack_failed ${it.javaClass.simpleName}") }.getOrNull()
        }
        val packMs = SystemClock.elapsedRealtime() - start
        val text = try {
            if (packed != null) postAgain(server, packed, "take.ogg", "audio/ogg") else postAgain(server, plain, "take.wav", "audio/wav")
        } catch (e: BadStatus) {
            if (packed == null || e.code == 401) throw e
            Log.w(TAG, "packed_refused status=${e.code}")
            postAgain(server, plain, "take.wav", "audio/wav")
        }
        Log.i("Lipi", "server_take bytes=${(packed ?: plain).size} of=${plain.size} pack_ms=$packMs " +
            "ms=${SystemClock.elapsedRealtime() - start}")
        return text
    }

    private class BadStatus(val code: Int) : IllegalStateException("status $code")

    /** [post], and once more when a connection left open turns out dead: the network changed, or the server restarted. */
    private suspend fun postAgain(server: ServerConfig, body: ByteArray, name: String, type: String): String = try {
        post(server, body, name, type)
    } catch (e: IOException) {
        if (e is SocketTimeoutException || e is ConnectException) throw e
        post(server, body, name, type)
    }

    private suspend fun post(server: ServerConfig, body: ByteArray, name: String, type: String): String =
        withContext(Dispatchers.IO) {
            val boundary = "lipi" + System.nanoTime()
            val connection = URL(server.url.trimEnd('/') + "/v1/audio/transcriptions").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.requestMethod = "POST"
                connection.doOutput = true
                ServerLink.prepare(connection)
                connection.setRequestProperty("Authorization", "Bearer ${server.key.trim()}")
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                val head = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\n" +
                    "Content-Type: $type\r\n\r\n"
                val tail = "\r\n--$boundary--\r\n"
                connection.setFixedLengthStreamingMode(head.length + body.size + tail.length)
                connection.outputStream.use { out ->
                    out.write(head.toByteArray())
                    out.write(body)
                    out.write(tail.toByteArray())
                }
                val code = connection.responseCode
                if (code != 200) throw BadStatus(code)
                val reply = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                JSONObject(reply).getString("text").trim()
            } finally {
                connection.disconnect()
            }
        }

    companion object {
        private const val TAG = "ServerEngine"
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val READ_TIMEOUT_MS = 120_000
        private const val RETRY_AFTER_MS = 60_000L
        private const val SAMPLE_RATE = 16_000

        /** Asks the server for its model with [config]'s key: the model's id, or null when it can't be reached or refuses. */
        suspend fun check(config: ServerConfig): String? = withContext(Dispatchers.IO) {
            if (!config.usable) return@withContext null
            runCatching {
                val connection = URL(config.url.trimEnd('/') + "/v1/models").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = CONNECT_TIMEOUT_MS
                    connection.readTimeout = CONNECT_TIMEOUT_MS
                    connection.setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
                    if (connection.responseCode != 200) return@runCatching null
                    val reply = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                    JSONObject(reply).getJSONArray("data").getJSONObject(0).getString("id").substringAfterLast('/')
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }

        /** One model the server has downloaded: [selected] is the one it runs now. */
        data class ServerModel(val id: String, val name: String, val selected: Boolean, val streaming: Boolean)

        /** The models the server has downloaded, the one in use first; null when it can't be reached or refuses. */
        suspend fun models(config: ServerConfig): List<ServerModel>? = withContext(Dispatchers.IO) {
            if (!config.usable) return@withContext null
            runCatching {
                val connection = URL(config.url.trimEnd('/') + "/v1/models").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = CONNECT_TIMEOUT_MS
                    connection.readTimeout = CONNECT_TIMEOUT_MS
                    connection.setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
                    if (connection.responseCode != 200) return@runCatching null
                    val data = JSONObject(connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }).getJSONArray("data")
                    (0 until data.length()).map { i ->
                        val m = data.getJSONObject(i)
                        val id = m.getString("id")
                        ServerModel(id, m.optString("name", id), m.optBoolean("selected", i == 0), m.optBoolean("streaming", false))
                    }
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
        }

        /** Asks the server to run model [id] from now on, for every device. True when it did; loading takes seconds. */
        suspend fun selectModel(config: ServerConfig, id: String): Boolean = withContext(Dispatchers.IO) {
            if (!config.usable) return@withContext false
            runCatching {
                val connection = URL(config.url.trimEnd('/') + "/v1/models/select").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = CONNECT_TIMEOUT_MS
                    connection.readTimeout = READ_TIMEOUT_MS
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(JSONObject().put("id", id).toString().toByteArray()) }
                    connection.responseCode == 200
                } finally {
                    connection.disconnect()
                }
            }.getOrDefault(false)
        }

        /** A standalone WAV of samples [from, to) of [wav], a 16 kHz mono PCM16 file with a 44-byte header. */
        fun wavSlice(wav: File, from: Long, to: Long): ByteArray {
            val total = (wav.length() - WavWriter.HEADER_BYTES) / 2
            val start = from.coerceIn(0, total)
            val end = to.coerceIn(start, total)
            val data = ByteArray(((end - start) * 2).toInt())
            RandomAccessFile(wav, "r").use { raf ->
                raf.seek(WavWriter.HEADER_BYTES + start * 2)
                raf.readFully(data)
            }
            val header = ByteBuffer.allocate(WavWriter.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + data.size); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1.toShort()); putShort(1.toShort())
                putInt(SAMPLE_RATE); putInt(SAMPLE_RATE * 2); putShort(2.toShort()); putShort(16.toShort())
                put("data".toByteArray()); putInt(data.size)
            }
            return ByteArrayOutputStream(header.capacity() + data.size).apply {
                write(header.array()); write(data)
            }.toByteArray()
        }
    }
}
