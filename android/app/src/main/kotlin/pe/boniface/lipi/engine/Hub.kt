package pe.boniface.lipi.engine

import pe.boniface.lipi.app.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The owner's computers, through their Lipi server (the hub): each computer's Lipi connects to it, so the phone only
 * talks to the hub. Typing sends only the finished text, never audio: the phone already has the words.
 */
object Hub {
    /** The computers online at the last [refresh], by name. */
    @Volatile var devices: List<String> = emptyList()
        private set
    /** Those of [devices] that transcribe for others. */
    @Volatile var runners: List<String> = emptyList()
        private set
    /** Those of [devices] whose mouse the touchpad can move. */
    @Volatile var points: List<String> = emptyList()
        private set
    @Volatile private var refreshedAt = 0L

    fun server(): ServerConfig? =
        if (!AppGraph.initialized) null
        else ServerConfig(AppGraph.settings.serverUrl.trim(), AppGraph.settings.serverKey).takeIf { it.usable }

    /** Asks the hub which computers are online, at most every [everyMs]. */
    suspend fun refresh(everyMs: Long = 10_000) {
        val now = System.currentTimeMillis()
        if (now - refreshedAt < everyMs) return
        refreshedAt = now
        val server = server() ?: run { devices = emptyList(); runners = emptyList(); points = emptyList(); return }
        val none = Triple(emptyList<String>(), emptyList<String>(), emptyList<String>())
        val (online, runs, pads) = withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL(server.url.trimEnd('/') + "/v1/devices").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 3_000
                    connection.readTimeout = 5_000
                    ServerLink.prepare(connection)
                    connection.setRequestProperty("Authorization", "Bearer ${server.key.trim()}")
                    if (connection.responseCode != 200) return@runCatching none
                    val reply = JSONObject(connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
                    fun names(key: String) = reply.optJSONArray(key)?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
                    Triple(names("devices"), names("runs"), names("points"))
                } finally {
                    connection.disconnect()
                }
            }.onFailure { android.util.Log.w("Lipi", "hub devices failed: ${it.javaClass.simpleName}") }
                .getOrDefault(none)
        }
        devices = online
        runners = runs
        points = pads
        // Remembered, so a computer that is switched off still shows (greyed) among the targets.
        val known = AppGraph.settings.knownComputers
        if (!known.containsAll(online)) AppGraph.settings.knownComputers = known + online
    }

    /** Asks the hub to have [name] delete the word before its cursor. False when it couldn't. */
    suspend fun deleteWord(name: String): Boolean = key(name, "delete_word")

    private suspend fun key(name: String, key: String): Boolean = withContext(Dispatchers.IO) {
        val server = server() ?: return@withContext false
        runCatching {
            val path = "/v1/devices/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20") + "/key"
            val connection = URL(server.url.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 3_000
                connection.readTimeout = 10_000
                connection.requestMethod = "POST"
                connection.doOutput = true
                ServerLink.prepare(connection)
                connection.setRequestProperty("Authorization", "Bearer ${server.key.trim()}")
                connection.setRequestProperty("Content-Type", "application/json")
                val body = JSONObject().put("key", key).toString().toByteArray()
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                connection.responseCode == 200
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }

    /** Why typing on a computer failed, for the toast. */
    enum class Failure { UNREACHABLE, OFFLINE, TYPING_OFF, REFUSED }

    /** Asks the hub to have [name] type [text], then press Enter when [enter]. Null when it typed, else why not. */
    suspend fun type(name: String, text: String, enter: Boolean): Failure? = withContext(Dispatchers.IO) {
        val server = server() ?: return@withContext Failure.UNREACHABLE
        runCatching {
            val path = "/v1/devices/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20") + "/type"
            val connection = URL(server.url.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 3_000
                connection.readTimeout = 20_000
                connection.requestMethod = "POST"
                connection.doOutput = true
                ServerLink.prepare(connection)
                connection.setRequestProperty("Authorization", "Bearer ${server.key.trim()}")
                connection.setRequestProperty("Content-Type", "application/json")
                val body = JSONObject().put("text", text).put("enter", enter).toString().toByteArray()
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                when (connection.responseCode) {
                    200 -> null
                    404 -> Failure.OFFLINE
                    409 -> {
                        val reply = connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                        if ("off on this computer" in reply) Failure.TYPING_OFF else Failure.REFUSED
                    }
                    else -> Failure.REFUSED
                }
            } finally {
                connection.disconnect()
            }
        }.getOrElse { Failure.UNREACHABLE }
    }
}
