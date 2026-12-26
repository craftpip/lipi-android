package pe.boniface.lipi.engine

import com.google.common.truth.Truth.assertThat
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PointerLinkTest {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val config get() = ServerConfig("http://127.0.0.1:${socket.localPort}", "key")

    @Test
    fun oneRequestCarriesEveryStepInOrder() {
        var head = ""
        val lines = StringBuilder()
        val done = CountDownLatch(1)
        thread(isDaemon = true) {
            socket.accept().use { client ->
                val input = client.getInputStream().bufferedReader()
                head = generateSequence { input.readLine().ifEmpty { null } }.joinToString("\n")
                while (true) {
                    val size = input.readLine().toInt(16)
                    repeat(size) { lines.append(input.read().toChar()) }
                    input.readLine()
                    if (size == 0) break
                }
                client.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray())
                done.countDown()
            }
        }
        var lost = false
        val link = PointerLink(config, "My PC") { lost = true }
        link.move(1, 2)
        link.press(right = false, down = true)
        link.move(3, 0)
        link.press(right = false, down = false)
        link.scroll(0, -40)
        link.close()
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(head).startsWith("POST /v1/devices/My%20PC/pointer HTTP/1.1")
        assertThat(head).contains("Authorization: Bearer key")
        assertThat(lines.toString()).isEqualTo("p\nm 1 2\nd l\nm 3 0\nu l\ns 0 -40\n")
        assertThat(lost).isFalse()
    }

    @Test
    fun aComputerThatIsAwayEndsIt() {
        thread(isDaemon = true) {
            while (!socket.isClosed) runCatching {
                socket.accept().use { it.getOutputStream().write("HTTP/1.1 404 Not Found\r\n\r\n".toByteArray()) }
            }
        }
        val lost = CountDownLatch(1)
        PointerLink(config, "PC") { lost.countDown() }
        assertThat(lost.await(10, TimeUnit.SECONDS)).isTrue()
    }
}
