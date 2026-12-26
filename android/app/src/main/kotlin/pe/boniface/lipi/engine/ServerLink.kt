package pe.boniface.lipi.engine

import android.os.SystemClock
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * The phone's connection to the Lipi server. Android keeps a finished request's connection for the next one; here that
 * happens only while the bubble's buttons show or a take runs ([keep]), and every other request closes its own.
 */
object ServerLink {
    /** A connection may stay open between requests. */
    @Volatile var keep: () -> Boolean = { false }

    /** The phone is on mobile data. Set by AppGraph. */
    @Volatile var onMobile: () -> Boolean = { false }

    private const val SLOW_FOR_MS = 3 * 60_000L
    @Volatile private var slowUntil = 0L

    /** Audio went out slower than it was spoken: for some minutes no live words, so that a take's text comes sooner. */
    fun wasSlow() {
        Log.i("Lipi", "server_link slow")
        slowUntil = SystemClock.elapsedRealtime() + SLOW_FOR_MS
    }

    val slow: Boolean get() = SystemClock.elapsedRealtime() < slowUntil

    /** Audio is worth the time it takes to pack. */
    val packs: Boolean get() = slow || onMobile()

    internal fun reset() { slowUntil = 0L }

    /** To be called on each request before it is sent. */
    fun prepare(connection: HttpURLConnection) {
        if (!keep()) connection.setRequestProperty("Connection", "close")
    }

    /** One small request: opens the connection ahead of the first take, or closes the one left open. Blocking. */
    fun touch(server: ServerConfig) {
        runCatching {
            val connection = URL(server.url.trimEnd('/') + "/health").openConnection() as HttpURLConnection
            connection.connectTimeout = 3_000
            connection.readTimeout = 5_000
            prepare(connection)
            connection.inputStream.use { it.readBytes() }
        }
    }
}
