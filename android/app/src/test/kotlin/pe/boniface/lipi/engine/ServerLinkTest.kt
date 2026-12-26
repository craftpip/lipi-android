package pe.boniface.lipi.engine

import android.content.Context
import com.google.common.truth.Truth.assertThat
import pe.boniface.lipi.app.AppGraph
import pe.boniface.lipi.audio.PcmRing
import pe.boniface.lipi.core.audio.WavWriter
import pe.boniface.lipi.core.session.Preview
import pe.boniface.lipi.data.Settings
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ServerLinkTest {
    private class Request(val path: String, val headers: Map<String, String>, val body: ByteArray)

    /** Reads each request whole and answers it by [answer]: a status and a body, or null to hang up without a word. */
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val requests = CopyOnWriteArrayList<Request>()
    @Volatile private var answer: (Request) -> Pair<Int, String>? = { 200 to """{"text":"hello"}""" }

    private val wav = File.createTempFile("take", ".wav").apply { writeBytes(ByteArray(WavWriter.HEADER_BYTES + 32_000) { 1 }) }
    private val config get() = ServerConfig("http://127.0.0.1:${socket.localPort}", "key")

    @Before
    fun serve() {
        ServerLink.reset()
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    client.use {
                        val input = it.getInputStream().buffered()
                        val path = line(input).split(' ').getOrNull(1) ?: return@use
                        val headers = generateSequence { line(input).ifEmpty { null } }
                            .associate { h -> h.substringBefore(':').lowercase() to h.substringAfter(':').trim() }
                        val request = Request(path, headers, input.readNBytes(headers["content-length"]?.toInt() ?: 0))
                        requests += request
                        val (status, body) = answer(request) ?: return@use
                        it.getOutputStream().write(
                            "HTTP/1.1 $status X\r\nConnection: close\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray(),
                        )
                    }
                }
            }
        }
    }

    @After
    fun close() {
        socket.close()
        wav.delete()
        ServerLink.reset()
        ServerLink.onMobile = { false }
        ServerLink.keep = { false }
    }

    private fun line(input: InputStream) = buildString {
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) append(c.toChar())
        }
    }

    private object NoPhone : Engine {
        override val isAlive = true
        override suspend fun load(modelPath: String, threads: Int) = 0
        override suspend fun transcribe(
            wavPath: String, fromSample: Long, toSample: Long, language: String?, allowRetry: Boolean,
            speechCheck: Boolean, token: Long,
        ) = EngineResult(9, "", "", false, false, false, 0f, 0L)
        override fun abort(token: Long) = Unit
        override suspend fun unload() = Unit
    }

    private fun take(pack: (ByteArray) -> ByteArray): EngineResult = runBlocking {
        ServerEngine(NoPhone, { false }, pack) { config }.transcribe(wav.path, 0, 16_000, null, false, false, 1)
    }

    private fun sent(request: Request) = String(request.body, Charsets.ISO_8859_1)

    @Test
    fun audioIsPackedOnMobileDataAloneAndStaysAsItIsOnWifi() {
        var packedFrom = 0
        val pack = { pcm: ByteArray -> packedFrom = pcm.size; "OPUS".toByteArray() }

        assertThat(take(pack).text).isEqualTo("hello")
        assertThat(packedFrom).isEqualTo(0)
        assertThat(sent(requests[0])).contains("take.wav")
        assertThat(requests[0].body.size).isGreaterThan(32_000)

        ServerLink.onMobile = { true }
        assertThat(take(pack).text).isEqualTo("hello")
        assertThat(packedFrom).isEqualTo(32_000) // the samples, without the WAV's header
        assertThat(sent(requests[1])).contains("take.ogg")
        assertThat(requests[1].body.size).isLessThan(400)
    }

    // A phone that can't pack, or a server that can't read it, costs nothing but the size.
    @Test
    fun audioGoesAsItIsWhenPackingFails() {
        ServerLink.onMobile = { true }
        assertThat(take { error("no encoder") }.text).isEqualTo("hello")
        assertThat(requests.map { "take.wav" in sent(it) }).containsExactly(true)

        requests.clear()
        answer = { if ("take.ogg" in sent(it)) 500 to "{}" else 200 to """{"text":"plain"}""" }
        assertThat(take { "OPUS".toByteArray() }.text).isEqualTo("plain")
        assertThat(requests).hasSize(2)
    }

    // A connection left open can die unseen, when the phone changes network: the take is sent again, not failed.
    @Test
    fun aDeadConnectionIsTriedOnceMore() {
        answer = { if (requests.size == 1) null else 200 to """{"text":"again"}""" }
        assertThat(take { it }.text).isEqualTo("again")
    }

    @Test
    fun theConnectionIsKeptOnlyWhenAskedFor() {
        ServerLink.touch(config)
        ServerLink.keep = { true }
        ServerLink.touch(config)
        assertThat(requests.map { it.headers["connection"]?.lowercase() == "close" }).containsExactly(true, false).inOrder()
    }

    // On a slow connection the live words stop for the take, and the next takes leave them out for some minutes.
    @Test
    fun aSlowConnectionPausesTheLiveWords() {
        val app = RuntimeEnvironment.getApplication()
        AppGraph.settings = Settings(app.getSharedPreferences("settings", Context.MODE_PRIVATE))
        AppGraph.settings.serverUrl = config.url
        val ring = PcmRing(16_000 * 60)
        val second = ShortArray(16_000)
        repeat(8) { ring.write(second, second.size) }
        answer = {
            if (it.path.endsWith("/audio")) repeat(3) { ring.write(second, second.size) } // 3 s are spoken as 2 s go out
            200 to """{"id":"a","committed":"","tentative":""}"""
        }
        val events = CopyOnWriteArrayList<Preview.Event>()
        val feed = ServerPreviewFeed(CoroutineScope(Dispatchers.IO.limitedParallelism(1))) { events += it }

        feed.start("s1", ring)
        waitUntil { events.isNotEmpty() }
        assertThat(events).containsExactly(Preview.Event.Behind("s1"))
        assertThat(ServerLink.slow).isTrue()
        assertThat(ServerLink.packs).isTrue()
        feed.stop()
        runBlocking { feed.awaitEnded() }

        val before = requests.size
        feed.start("s2", ring)
        waitUntil { events.size == 2 }
        assertThat(events[1]).isEqualTo(Preview.Event.Behind("s2"))
        assertThat(requests.size).isEqualTo(before) // nothing was sent
    }

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "timed out" }
            Thread.sleep(10)
        }
    }
}
