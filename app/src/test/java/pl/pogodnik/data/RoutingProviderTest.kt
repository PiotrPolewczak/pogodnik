package pl.pogodnik.data

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.location.ReverseGeocoder
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.route.OpenRouteServiceClient
import pl.pogodnik.data.route.OpenRouteServiceParser
import pl.pogodnik.data.route.OsrmClient
import pl.pogodnik.data.route.RouteGeometry
import pl.pogodnik.data.route.RoutePlanResult
import pl.pogodnik.data.route.RouteService
import pl.pogodnik.data.route.RouteStopInput
import pl.pogodnik.data.route.RoutingProvider
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.RoutingProviderId
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

/** Dostawca tras: OpenRouteService (BYOK) / własny OSRM, bez serwera demo (change `public-release-and-city-backgrounds`, zad. 2.3). */
class RoutingProviderTest {

    private val krakow = GeoPoint(50.0614, 19.9366)
    private val tarnow = GeoPoint(50.0121, 20.9858)
    private val orsPath = "/v2/directions/driving-car/geojson"

    @Test
    fun `OpenRouteService GeoJSON is parsed into points and cumulative driving time`() {
        val route = OpenRouteServiceParser.parse(AppJson.parseToJsonElement(Fixtures.read("ors_directions_krakow_tarnow.geojson.json")))
        assertEquals(796, route.points.size)
        assertEquals(796, route.cumulativeSeconds.size)
        assertEquals(81_815.5, route.distanceMeters, 0.1)
        assertEquals(4066.2, route.durationSeconds, 1.0) // suma czasów kroków = czas całej trasy
        assertEquals(50.0614, route.points.first().latitude, 0.01) // [lon, lat] → GeoPoint(lat, lon)
        assertEquals(20.9858, route.points.last().longitude, 0.01)
        assertTrue(route.cumulativeSeconds.zipWithNext().all { (a, b) -> b >= a })
        val half = route.cumulativeSeconds.indexOfFirst { it >= 2033.0 }
        assertTrue("połowa czasu gdzieś w środku trasy: $half", half in 200..600)
    }

    @Test
    fun `client posts lon-lat coordinates with the key in the Authorization header`() = runTest {
        TestServer().use { server ->
            server.fixture(orsPath, "ors_directions_krakow_tarnow.geojson.json")
            val route = OpenRouteServiceClient(server.httpClient(), server.baseUrl).route("klucz-testowy", listOf(krakow, tarnow))
            assertEquals(796, route.points.size)
            val request = server.requestsTo(orsPath).single()
            assertEquals("POST", request.method)
            assertEquals("klucz-testowy", request.getHeader("Authorization"))
            val body = request.body.readUtf8()
            assertTrue(body, body.contains("[[19.9366,50.0614],[20.9858,50.0121]]"))
            assertFalse("klucz nie trafia do treści ani adresu", body.contains("klucz-testowy") || request.path!!.contains("klucz"))
        }
    }

    private fun service(provider: RoutingProvider, searches: MutableList<String> = mutableListOf()) = RouteService(
        resolveRedirect = { it },
        search = { q -> searches += q; listOf(pl.pogodnik.domain.model.PlaceSearchResult(q, location = krakow, source = "test")) },
        route = provider::route,
        routingConfigured = provider::isConfigured,
        forecastMany = { pts -> pts.map { emptyList<HourlyForecast>() } },
        reverse = ReverseGeocoder { null },
        currentLocation = { null },
    )

    private val stops = listOf(RouteStopInput.Coordinates(krakow, "Kraków"), RouteStopInput.Coordinates(tarnow, "Tarnów"))
    private val departure = System.currentTimeMillis() / 1000 + 3600

    @Test
    fun `without a configured provider nothing is sent and the user is sent to configuration`() = runTest {
        var routed = 0
        val searches = mutableListOf<String>()
        listOf(
            AppSettings(routingProvider = RoutingProviderId.NONE),
            AppSettings(routingProvider = RoutingProviderId.OPENROUTESERVICE), // brak klucza
            AppSettings(routingProvider = RoutingProviderId.OSRM, osrmBaseUrl = "http://osrm.example.org/"), // nie-HTTPS
        ).forEach { s ->
            val provider = RoutingProvider({ s }, { null }, { _, _ -> routed++; error("x") }, { _, _ -> routed++; error("x") })
            assertFalse(provider.isConfigured())
            val result = service(provider, searches).plan(listOf(RouteStopInput.Name("Kraków"), RouteStopInput.Name("Tarnów")), departure, emptyList())
            assertEquals(RoutePlanResult.Failure(RoutePlanResult.Reason.ROUTING_NOT_CONFIGURED), result)
        }
        assertEquals(0, routed)
        assertTrue("bez geokodowania przed konfiguracją", searches.isEmpty())
    }

    @Test
    fun `rejected OpenRouteService key is reported as such, not as an outage`() = runTest {
        TestServer().use { server ->
            server.routes[orsPath] = { MockResponse().setResponseCode(403).setBody(Fixtures.read("ors_error_invalid_key.json")) }
            val client = OpenRouteServiceClient(server.httpClient(), server.baseUrl)
            val provider = RoutingProvider(
                { AppSettings(routingProvider = RoutingProviderId.OPENROUTESERVICE) },
                { "zly-klucz" },
                client::route,
                { _, _ -> error("nie OSRM") },
            )
            val result = service(provider).plan(stops, departure, emptyList()) as RoutePlanResult.Failure
            assertEquals(RoutePlanResult.Reason.ROUTING_KEY_REJECTED, result.reason)
        }
    }

    @Test
    fun `own OSRM server is used only via https address from settings`() = runTest {
        TestServer().use { server ->
            server.fixture("/route/v1/driving/19.93660,50.06140;20.98580,50.01210", "osrm_route_krakow_warszawa.json")
            var usedBase: String? = null
            val osrm = OsrmClient(server.httpClient())
            val provider = RoutingProvider(
                { AppSettings(routingProvider = RoutingProviderId.OSRM, osrmBaseUrl = "https://osrm.example.org/sub") },
                { null },
                { _, _ -> error("nie ORS") },
                { base, pts -> usedBase = base.toString(); osrm.route(server.baseUrl, pts) },
            )
            assertTrue(provider.isConfigured())
            val geometry: RouteGeometry = provider.route(listOf(krakow, tarnow))
            assertEquals("https://osrm.example.org/sub/", usedBase)
            assertTrue(geometry.points.isNotEmpty())
        }
    }
}
