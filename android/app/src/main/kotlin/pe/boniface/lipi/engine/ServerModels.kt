package pe.boniface.lipi.engine

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One of the server's models, as its own Models page shows it. */
data class ServerModelInfo(
    val id: String,
    val name: String,
    val sizeMb: Long = 0,
    val place: Place = Place.READY,
    /** How far a download is, 0 to 100. */
    val percent: Int = 0,
    /** Why its last download failed. */
    val failed: String? = null,
    /** The server switches to it when its download is done. */
    val thenUse: Boolean = false,
    /** Tuned for dictation: listed without a search. */
    val curated: Boolean = true,
    val recommended: Boolean = false,
    val streaming: Boolean = false,
    val translates: Boolean = false,
    /** The server's languages it doesn't hear. */
    val missing: List<String> = emptyList(),
    /** Words it gets wrong, in percent, over the server's languages; null when not measured. */
    val error: Double? = null,
    /** Seconds after 30 seconds of speech; null when not measured. */
    val wait: Double? = null,
) {
    enum class Place { ACTIVE, READY, DOWNLOADING, REMOTE }
}

/** The server's models; [manageable] when it can also download and delete them (an older server only switches). */
data class ServerModelList(val models: List<ServerModelInfo>, val manageable: Boolean)

/**
 * The server's models from the phone: the list, and download, stop, delete and use, each for every device that uses the
 * server. The server's side is `src-tauri/src/server_models.rs` in the desktop app.
 */
object ServerModels {
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 15_000

    /** Every model, or only the downloaded ones from an older server; null when it can't be reached or refuses. */
    suspend fun list(config: ServerConfig): ServerModelList? {
        if (!config.usable) return null
        val (status, body) = withContext(Dispatchers.IO) { call(config, "/v1/models/all", null) } ?: return null
        if (status == 200) return runCatching { ServerModelList(parse(body), manageable = true) }.getOrNull()
        if (status != 404) return null
        val older = ServerEngine.models(config) ?: return null
        return ServerModelList(
            older.map {
                val place = if (it.selected) ServerModelInfo.Place.ACTIVE else ServerModelInfo.Place.READY
                ServerModelInfo(it.id, it.name, place = place, streaming = it.streaming)
            },
            manageable = false,
        )
    }

    /** Downloads [id] on the server, which then uses it. Null when it started, else what went wrong. */
    suspend fun downloadAndUse(config: ServerConfig, id: String): String? =
        act(config, "download", JSONObject().put("id", id).put("use", true))

    suspend fun cancel(config: ServerConfig, id: String): String? = act(config, "cancel", JSONObject().put("id", id))

    suspend fun delete(config: ServerConfig, id: String): String? = act(config, "delete", JSONObject().put("id", id))

    private suspend fun act(config: ServerConfig, what: String, body: JSONObject): String? = withContext(Dispatchers.IO) {
        val (status, answer) = call(config, "/v1/models/$what", body) ?: return@withContext ""
        if (status == 200) null
        else runCatching { JSONObject(answer).getJSONObject("error").getString("message") }.getOrDefault("")
    }

    /** The status and body of one request; null when the server can't be reached. */
    private fun call(config: ServerConfig, path: String, body: JSONObject?): Pair<Int, String>? = try {
        val connection = URL(config.url.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Authorization", "Bearer ${config.key.trim()}")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            status to (stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        null
    }

    internal fun parse(body: String): List<ServerModelInfo> {
        val data = JSONObject(body).getJSONArray("data")
        return (0 until data.length()).map { i ->
            val m = data.getJSONObject(i)
            fun number(name: String) = if (m.isNull(name)) null else m.optDouble(name).takeUnless { it.isNaN() }
            val missing = m.optJSONArray("missing")
            ServerModelInfo(
                id = m.getString("id"),
                name = m.optString("name", m.getString("id")),
                sizeMb = m.optLong("size_mb"),
                place = when (m.optString("state")) {
                    "active" -> ServerModelInfo.Place.ACTIVE
                    "ready" -> ServerModelInfo.Place.READY
                    "downloading" -> ServerModelInfo.Place.DOWNLOADING
                    else -> ServerModelInfo.Place.REMOTE
                },
                percent = (number("percent") ?: 0.0).toInt().coerceIn(0, 100),
                failed = if (m.isNull("failed")) null else m.optString("failed"),
                thenUse = m.optBoolean("then_use"),
                curated = m.optBoolean("curated", true),
                recommended = m.optBoolean("recommended"),
                streaming = m.optBoolean("streaming"),
                translates = m.optBoolean("translate"),
                missing = missing?.let { list -> (0 until list.length()).map(list::getString) } ?: emptyList(),
                error = number("error"),
                wait = number("wait"),
            )
        }
    }
}
