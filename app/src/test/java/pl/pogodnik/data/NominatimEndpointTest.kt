package pl.pogodnik.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import pl.pogodnik.data.location.NominatimClient
import pl.pogodnik.data.location.RateLimiter
import pl.pogodnik.data.net.HttpsEndpoint
import pl.pogodnik.testutil.TestServer

/** Zmienialny adres serwera Nominatim (change `public-release-and-city-backgrounds`, zad. 2.4). */
class NominatimEndpointTest {

    @Test
    fun `only https server addresses are accepted and normalised`() {
        val default = NominatimClient.DEFAULT_BASE
        assertNull(HttpsEndpoint.error(""))
        assertNull(HttpsEndpoint.error("https://nominatim.example.org"))
        assertNotNull(HttpsEndpoint.error("http://nominatim.example.org/"))
        assertNotNull(HttpsEndpoint.error("nie adres"))
        assertNotNull(HttpsEndpoint.error("https://x.example/?q=1"))
        assertEquals(default, HttpsEndpoint.parseOr("", default))
        assertEquals(default, HttpsEndpoint.parseOr("http://nominatim.example.org/", default))
        assertEquals("https://geo.example.org/nominatim/".toHttpUrl(), HttpsEndpoint.parseOr(" https://geo.example.org/nominatim ", default))
    }

    @Test
    fun `postal code fallback uses the address from settings at call time`() = runTest {
        TestServer().use { first ->
            TestServer().use { second ->
                first.fixture("/search", "nominatim_search_postal_30-001.json")
                second.fixture("/search", "nominatim_search_postal_30-001.json")
                val configured = MutableStateFlow(first.baseUrl)
                val client = NominatimClient(first.httpClient(), baseUrl = { configured.value }, limiter = RateLimiter(0))
                client.searchPostalCode("30-001")
                configured.value = second.baseUrl
                client.searchPostalCode("30-001")
                assertEquals(1, first.requestsTo("/search").size)
                assertEquals(1, second.requestsTo("/search").size)
            }
        }
    }

    @Test
    fun `reverse geocoding sends coordinates rounded to about 100 m`() = runTest {
        TestServer().use { server ->
            server.fixture("/reverse", "nominatim_reverse_krakow.json")
            val client = NominatimClient(server.httpClient(), baseUrl = { server.baseUrl }, limiter = RateLimiter(0))
            assertNotNull(client.reverse(pl.pogodnik.domain.model.GeoPoint(50.064712, 19.944987)))
            val url = server.requestsTo("/reverse").single().requestUrl!!
            assertEquals("50.065", url.queryParameter("lat"))
            assertEquals("19.945", url.queryParameter("lon"))
        }
    }
}
