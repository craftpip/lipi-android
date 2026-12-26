package pe.boniface.lipi.engine

import android.util.Log
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/**
 * An open touchpad's line to a computer, through the server: one request whose body goes on until [close], a line for
 * each move, scroll and button (the desktop app's pointer.rs). Over a socket of its own: a request for each move would
 * stutter, and Android's HTTP client can't be told to send small pieces at once. While the network is slow, moves add
 * up to one instead of queueing, so the pointer never trails behind the finger. [onLost] is called once, on the link's
 * own thread, when the computer can't be reached any more.
 */
class PointerLink(private val server: ServerConfig, private val computer: String, private val onLost: () -> Unit) {
    private class Step(val kind: Char, var x: Int, var y: Int, val button: Char = ' ')

    private val lock = Object()
    private val steps = ArrayList<Step>()
    private var closed = false

    init {
        thread(name = "touchpad", isDaemon = true) { run() }
    }

    fun move(x: Int, y: Int) = add(Step('m', x, y))

    /** The page follows the fingers; 120 is one notch of a wheel. */
    fun scroll(x: Int, y: Int) = add(Step('s', x, y))

    fun press(right: Boolean, down: Boolean) = add(Step(if (down) 'd' else 'u', 0, 0, if (right) 'r' else 'l'))

    /** Sends what is left and ends the request; the computer lets go of any button. */
    fun close() = synchronized(lock) {
        closed = true
        lock.notifyAll()
    }

    private fun add(step: Step) = synchronized(lock) {
        val last = steps.lastOrNull()
        if (last != null && last.kind == step.kind && (step.kind == 'm' || step.kind == 's')) {
            last.x += step.x
            last.y += step.y
        } else steps += step
        lock.notifyAll()
    }

    /** The lines to send next, a sign of life when nothing happened for a while; null once closed and all sent. */
    private fun next(): String? = synchronized(lock) {
        if (steps.isEmpty() && !closed) lock.wait(ALIVE_MS)
        if (steps.isEmpty()) return if (closed) null else "p\n"
        val lines = steps.joinToString("") {
            when (it.kind) {
                'm', 's' -> "${it.kind} ${it.x} ${it.y}\n"
                else -> "${it.kind} ${it.button}\n"
            }
        }
        steps.clear()
        lines
    }

    private fun run() {
        var tries = 0
        while (true) {
            val began = System.nanoTime()
            try {
                open().use { socket -> talk(socket) }
                return
            } catch (e: IOException) {
                Log.w("Lipi", "touchpad link: ${e.javaClass.simpleName} ${e.message?.take(40)}")
            }
            if (synchronized(lock) { closed }) return
            // A line that worked for a while broke with the network: once more. One that never did: no use.
            if ((System.nanoTime() - began) / 1_000_000 > WORKED_MS) tries = 0
            if (++tries > 1) return onLost()
        }
    }

    private fun open(): Socket {
        val url = URI(server.url.trim().trimEnd('/'))
        val secure = url.scheme.equals("https", ignoreCase = true)
        val port = if (url.port > 0) url.port else if (secure) 443 else 80
        val plain = Socket()
        try {
            plain.tcpNoDelay = true
            plain.soTimeout = 5_000
            plain.connect(InetSocketAddress(url.host ?: throw IOException("no host"), port), 3_000)
            val socket = if (!secure) plain else (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, url.host, port, true).also {
                    (it as SSLSocket).sslParameters = SSLParameters().apply { endpointIdentificationAlgorithm = "HTTPS" }
                    it.startHandshake()
                }
            val name = URLEncoder.encode(computer, "UTF-8").replace("+", "%20")
            socket.getOutputStream().write(
                ("POST ${url.rawPath.orEmpty()}/v1/devices/$name/pointer HTTP/1.1\r\nHost: ${url.host}:$port\r\n" +
                    "Authorization: Bearer ${server.key.trim()}\r\nContent-Type: text/plain\r\n" +
                    "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            return socket
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e as? IOException ?: IOException(e)
        }
    }

    private fun talk(socket: Socket) {
        val out = socket.getOutputStream()
        val answers = socket.getInputStream()
        chunk(out, "p\n") // at once, so the server passes the request on
        while (true) {
            val lines = next() ?: break
            // It answers only when it is over: the computer is away, or takes no touchpad.
            if (answers.available() > 0) throw IOException("ended by the server")
            chunk(out, lines)
        }
        out.write("0\r\n\r\n".toByteArray())
        out.flush()
        runCatching { answers.read() } // the server's word that it has it all, before the socket closes
    }

    /** One piece of the body, in a single packet. */
    private fun chunk(out: OutputStream, text: String) {
        out.write("${Integer.toHexString(text.length)}\r\n$text\r\n".toByteArray())
        out.flush()
    }

    private companion object {
        const val ALIVE_MS = 2_000L
        const val WORKED_MS = 6_000L
    }
}
