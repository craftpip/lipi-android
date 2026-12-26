package pe.boniface.lipi.engine

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import pe.boniface.lipi.engine.ServerModelInfo.Place
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerModelsTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val seen = CopyOnWriteArrayList<String>()
    private val config get() = ServerConfig("http://127.0.0.1:${server.address.port}/", "key")
    private var answers: Map<String, Pair<Int, String>> = emptyMap()

    @Before
    fun serve() {
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            seen += "${exchange.requestMethod} ${exchange.requestURI.path} ${exchange.requestHeaders.getFirst("Authorization")} $body".trim()
            val (status, answer) = answers[exchange.requestURI.path] ?: (404 to "")
            exchange.sendResponseHeaders(status, if (answer.isEmpty()) -1 else answer.length.toLong())
            if (answer.isNotEmpty()) exchange.responseBody.use { it.write(answer.toByteArray()) }
            exchange.close()
        }
        server.start()
    }

    @After fun close() = server.stop(0)

    @Test
    fun listsEveryModelWithItsDownloadAndMeasurements() = runBlocking {
        answers = mapOf(
            "/v1/models/all" to (200 to """{"data":[
                {"id":"a","name":"A","size_mb":697,"state":"active","error":3.99,"wait":1.2,"streaming":true,"percent":null,"failed":null,"missing":[]},
                {"id":"b","name":"B","state":"downloading","percent":42.7,"then_use":true,"error":null,"wait":null,"missing":["hi"]},
                {"id":"c","name":"C","state":"remote","curated":false,"failed":"No space"}]}"""),
        )
        val list = ServerModels.list(config)!!

        assertThat(list.manageable).isTrue()
        val (a, b, c) = list.models
        assertThat(a).isEqualTo(ServerModelInfo("a", "A", 697, Place.ACTIVE, streaming = true, error = 3.99, wait = 1.2))
        assertThat(b).isEqualTo(ServerModelInfo("b", "B", place = Place.DOWNLOADING, percent = 42, thenUse = true, missing = listOf("hi")))
        assertThat(c).isEqualTo(ServerModelInfo("c", "C", place = Place.REMOTE, curated = false, failed = "No space"))
    }

    @Test
    fun anOlderServerStillListsAndSwitches() = runBlocking {
        answers = mapOf("/v1/models" to (200 to """{"data":[{"id":"a","name":"A","selected":true},{"id":"b","name":"B","selected":false}]}"""))
        val list = ServerModels.list(config)!!

        assertThat(list.manageable).isFalse()
        assertThat(list.models.map { it.id to it.place }).containsExactly("a" to Place.ACTIVE, "b" to Place.READY).inOrder()
    }

    @Test
    fun actionsNameTheModelAndPassOnTheServersReason() = runBlocking {
        answers = mapOf(
            "/v1/models/download" to (200 to "{}"), "/v1/models/cancel" to (200 to "{}"),
            "/v1/models/delete" to (409 to """{"error":{"message":"In use"}}"""),
        )

        assertThat(ServerModels.downloadAndUse(config, "a")).isNull()
        assertThat(ServerModels.cancel(config, "a")).isNull()
        assertThat(ServerModels.delete(config, "a")).isEqualTo("In use")
        assertThat(seen).containsExactly(
            """POST /v1/models/download Bearer key {"id":"a","use":true}""", """POST /v1/models/cancel Bearer key {"id":"a"}""",
            """POST /v1/models/delete Bearer key {"id":"a"}""",
        ).inOrder()
    }

    @Test
    fun aRefusalOrAnAwayServerGivesNoList() = runBlocking {
        answers = mapOf("/v1/models/all" to (401 to "{}"))
        assertThat(ServerModels.list(config)).isNull()
        server.stop(0)
        assertThat(ServerModels.list(config)).isNull()
        assertThat(ServerModels.delete(config, "a")).isEqualTo("")
    }
}
