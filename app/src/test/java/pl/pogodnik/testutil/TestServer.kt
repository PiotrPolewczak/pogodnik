package pl.pogodnik.testutil

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.createHttpClient

object Fixtures {
    fun read(name: String): String =
        requireNotNull(Fixtures::class.java.classLoader?.getResource("fixtures/$name")) { "Brak fixture $name" }
            .readText(Charsets.UTF_8)
}

/**
 * MockWebServer z routingiem po ścieżce: `routes["/v1/forecast"] = 200 to "plik.json"`.
 * Nieznane ścieżki zwracają 404; każde żądanie jest zapisywane w [requests].
 */
class TestServer : AutoCloseable {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    val routes = mutableMapOf<String, () -> MockResponse>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.requestUrl?.encodedPath ?: return MockResponse().setResponseCode(400)
                return routes[path]?.invoke() ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    val baseUrl: HttpUrl get() = server.url("/")

    fun fixture(path: String, fixtureName: String) {
        routes[path] = { MockResponse().setResponseCode(200).setBody(Fixtures.read(fixtureName)) }
    }

    fun body(path: String, body: String, code: Int = 200) {
        routes[path] = { MockResponse().setResponseCode(code).setBody(body) }
    }

    fun requestsTo(path: String): List<RecordedRequest> = requests.filter { it.requestUrl?.encodedPath == path }

    fun httpClient(): HttpJsonClient = HttpJsonClient(
        createHttpClient("Pogodnik-test/1.0").newBuilder().callTimeout(5, TimeUnit.SECONDS).build(),
    )

    override fun close() = server.shutdown()
}
