package pl.pogodnik.data

import java.time.Instant
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.location.ReverseGeocoder
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.data.route.GoogleMapsLinkParser
import pl.pogodnik.data.route.OsrmClient
import pl.pogodnik.data.route.OsrmParser
import pl.pogodnik.data.route.Polyline
import pl.pogodnik.data.route.RouteBreak
import pl.pogodnik.data.route.RouteGeometry
import pl.pogodnik.data.route.RoutePlanResult
import pl.pogodnik.data.route.RoutePlanner
import pl.pogodnik.data.route.RouteService
import pl.pogodnik.data.route.RouteStopInput
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

class RouteTest {

    @Test
    fun `directions link with data= uses coordinates paired with names`() {
        val url = ("https://www.google.com/maps/dir/Krak%C3%B3w/Warszawa/@51.1,20.4,8z/data=!3m1!4b1!4m14!4m13" +
            "!1m5!1m1!1s0x471644c0354e18d1:0xb46bb6b576478abf!2m2!1d19.9449799!2d50.0646501" +
            "!1m5!1m1!1s0x471ecc669a869f01:0x72f0be2a88ead3fc!2m2!1d21.0122287!2d52.2296756!3e0").toHttpUrl()
        val stops = GoogleMapsLinkParser.parse(url)!!
        assertEquals(2, stops.size)
        val first = stops[0] as RouteStopInput.Coordinates
        assertEquals("Kraków", first.name)
        assertEquals(50.0646501, first.point.latitude, 1e-9)
        assertEquals(19.9449799, first.point.longitude, 1e-9)
        assertEquals("Warszawa", (stops[1] as RouteStopInput.Coordinates).name)
    }

    @Test
    fun `names only, coordinates in segments, my location and api=1 links`() {
        val names = GoogleMapsLinkParser.parse("https://www.google.com/maps/dir/Nowy+S%C4%85cz/Zakopane/".toHttpUrl())!!
        assertEquals(listOf(RouteStopInput.Name("Nowy Sącz"), RouteStopInput.Name("Zakopane")), names)

        val my = GoogleMapsLinkParser.parse("https://www.google.com/maps/dir//Gda%C5%84sk".toHttpUrl())!!
        assertEquals(RouteStopInput.CurrentLocation, my.first())
        assertEquals(RouteStopInput.Name("Gdańsk"), my[1])

        val coords = GoogleMapsLinkParser.parse("https://www.google.com/maps/dir/50.06,19.94/52.23,21.01".toHttpUrl())!!
        assertEquals(GeoPoint(52.23, 21.01), (coords[1] as RouteStopInput.Coordinates).point)

        val api = GoogleMapsLinkParser.parse(
            "https://www.google.com/maps/dir/?api=1&origin=Krak%C3%B3w&destination=Warszawa&waypoints=Kielce%7CRadom".toHttpUrl(),
        )!!
        assertEquals(listOf("Kraków", "Kielce", "Radom", "Warszawa"), api.map { (it as RouteStopInput.Name).query })

        assertNull(GoogleMapsLinkParser.parse("https://www.google.com/maps/place/Krak%C3%B3w/@50.06,19.94,12z".toHttpUrl()))
    }

    @Test
    fun `shared text, short links and the EU consent page`() {
        val shared = "Trasa do Warszawy https://maps.app.goo.gl/AbCdEf123 (Google Maps)"
        val url = GoogleMapsLinkParser.extractUrl(shared)!!
        assertTrue(GoogleMapsLinkParser.isShortLink(url))
        assertNull(GoogleMapsLinkParser.extractUrl("zwykły tekst https://example.com/abc"))
        val consent = "https://consent.google.com/m?continue=https://www.google.com/maps/dir/A/B&gl=PL".toHttpUrl()
        assertEquals("/maps/dir/A/B", GoogleMapsLinkParser.unwrapConsent(consent).encodedPath)
    }

    @Test
    fun `polyline decoding matches the reference example`() {
        val points = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453)), points)
    }

    @Test
    fun `OSRM route Krakow-Warszawa is parsed with cumulative durations`() {
        val route = OsrmParser.parse(AppJson.parseToJsonElement(Fixtures.read("osrm_route_krakow_warszawa.json")))
        assertEquals(route.points.size, route.cumulativeSeconds.size)
        assertEquals(11869.5, route.durationSeconds, 1.0)
        assertEquals(295.083, route.distanceMeters / 1000, 0.01)
        assertEquals(50.06, route.points.first().latitude, 0.02)
    }

    @Test
    fun `samples every hour of driving, a 30 min break after 2 h shifts later points`() {
        val route = RouteGeometry(
            points = (0..10).map { GeoPoint(50.0 + it * 0.1, 20.0) },
            cumulativeSeconds = (0..10).map { it * 1200.0 }, // 3 h 20 min
            distanceMeters = 300_000.0,
        )
        val departure = Instant.parse("2026-11-26T06:00:00Z").epochSecond
        val samples = RoutePlanner.sample(route, departure, listOf(RouteBreak(afterDrivingMinutes = 120, durationMinutes = 30)))
        assertEquals(listOf(0L, 3600L, 7200L, 10800L, 12000L), samples.map { it.drivingSeconds })
        assertEquals(departure + 7200, samples[2].etaEpochSeconds) // miejsce postoju — przed przerwą
        assertEquals(departure + 10800 + 1800, samples[3].etaEpochSeconds) // po przerwie +30 min
        assertEquals(GeoPoint(50.3, 20.0), samples[1].point)
        assertTrue(RoutePlanner.validateDeparture(departure, departure - 86_400))
        assertFalse(RoutePlanner.validateDeparture(departure + 8 * 86_400, departure))
    }

    @Test
    fun `route service plans the trip with one bulk weather request and names points`() = runTest {
        TestServer().use { server ->
            server.fixture("/route/v1/driving/19.94500,50.06470;21.01220,52.22970", "osrm_route_krakow_warszawa.json")
            server.fixture("/v1/forecast", "openmeteo_route_bulk.json")
            val http = server.httpClient()
            val om = OpenMeteoClient(http, server.baseUrl, server.baseUrl, server.baseUrl)
            val osrm = OsrmClient(http)
            val now = Instant.parse("2026-11-25T02:00:00Z")
            val service = RouteService(
                resolveRedirect = { it },
                search = { q -> listOf(PlaceSearchResult(q, location = if (q == "Kraków") GeoPoint(50.0647, 19.945) else GeoPoint(52.2297, 21.0122), source = "test")) },
                route = { osrm.route(server.baseUrl, it) },
                // Fixture ma 3 punkty — dla testu powielamy ostatni, żeby pokryć wszystkie próbki.
                forecastMany = { pts -> om.forecastMany(pts).let { r -> pts.indices.map { i -> r[minOf(i, r.lastIndex)] } } },
                reverse = ReverseGeocoder { PlaceSearchResult("Kielce", location = it, source = "test") },
                currentLocation = { null },
                now = { now.toEpochMilli() },
            )
            val stops = service.stopsFrom("https://www.google.com/maps/dir/Krak%C3%B3w/Warszawa/")!!
            val departure = now.epochSecond + 4 * 3600
            val result = service.plan(stops, departure, breaks = emptyList()) as RoutePlanResult.Success
            assertEquals(1, server.requestsTo("/v1/forecast").size) // jedno zbiorcze zapytanie
            assertEquals(5, result.samples.size) // start, +1 h, +2 h, +3 h, cel (3 h 18 min)
            assertEquals("Kraków", result.samples.first().placeName)
            assertEquals("Warszawa", result.samples.last().placeName)
            assertEquals("Kielce", result.samples[1].placeName)
            assertTrue(result.samples.all { it.weather != null })
            assertNotNull(result.samples.last().weather?.temperatureC)
        }
    }

    @Test
    fun `clear failures for broken routing, unknown places, ambiguity and my location`() = runTest {
        val base = RouteService(
            resolveRedirect = { it },
            search = { emptyList() },
            route = { error("503") },
            forecastMany = { emptyList() },
            reverse = ReverseGeocoder { null },
            currentLocation = { null },
            now = { 0L },
        )
        val two = listOf(RouteStopInput.Coordinates(GeoPoint(50.0, 20.0)), RouteStopInput.Coordinates(GeoPoint(51.0, 21.0)))
        assertEquals(RoutePlanResult.Reason.ROUTING_UNAVAILABLE, (base.plan(two, 3600, emptyList()) as RoutePlanResult.Failure).reason)
        assertEquals(
            RoutePlanResult.Reason.PLACE_NOT_FOUND,
            (base.plan(listOf(RouteStopInput.Name("Xyz"), two[1]), 3600, emptyList()) as RoutePlanResult.Failure).reason,
        )
        assertEquals(
            RoutePlanResult.Reason.NO_CURRENT_LOCATION,
            (base.plan(listOf(RouteStopInput.CurrentLocation, two[1]), 3600, emptyList()) as RoutePlanResult.Failure).reason,
        )
        assertEquals(RoutePlanResult.Reason.DEPARTURE_OUT_OF_RANGE, (base.plan(two, 9 * 86_400L, emptyList()) as RoutePlanResult.Failure).reason)
        assertNull(base.stopsFrom("to nie jest link"))

        val ambiguous = RouteService(
            resolveRedirect = { it },
            search = { listOf(PlaceSearchResult("Nowa Wieś", "małopolskie", location = GeoPoint(50.0, 20.0), source = "t"), PlaceSearchResult("Nowa Wieś", "mazowieckie", location = GeoPoint(52.5, 21.0), source = "t")) },
            route = { error("nie powinno dojść do trasowania") },
            forecastMany = { emptyList() },
            reverse = ReverseGeocoder { null },
            currentLocation = { null },
            now = { 0L },
        )
        val result = ambiguous.plan(listOf(RouteStopInput.Name("Nowa Wieś"), two[1]), 3600, emptyList()) as RoutePlanResult.Ambiguous
        assertEquals(0, result.stopIndex)
        assertEquals(2, result.candidates.size)
    }

    @Test
    fun `hourly point just before the destination is dropped, unnamed stops get a place name`() = runTest {
        val route = RouteGeometry((0..10).map { GeoPoint(50.0 + it * 0.1, 20.0) }, (0..10).map { it * 1812.0 }, 378_000.0) // 5 h 02 min
        val samples = RoutePlanner.sample(route, 0L)
        assertEquals(listOf(0L, 3600L, 7200L, 10800L, 14400L, 18120L), samples.map { it.drivingSeconds }) // bez 5:00 (2 min przed celem)

        val service = RouteService(
            resolveRedirect = { it },
            search = { emptyList() },
            route = { route },
            forecastMany = { pts -> pts.map { emptyList() } },
            reverse = ReverseGeocoder { PlaceSearchResult("Łódź", location = it, source = "t") },
            currentLocation = { null },
            now = { 0L },
        )
        val result = service.plan(
            listOf(RouteStopInput.Coordinates(GeoPoint(51.747, 19.395)), RouteStopInput.Coordinates(GeoPoint(53.7, 16.7), "Szczecinek")),
            departureEpochSeconds = 600, breaks = emptyList(),
        ) as RoutePlanResult.Success
        assertEquals(listOf("Łódź", "Szczecinek"), result.stopNames)
        assertEquals("Łódź", result.samples.first().placeName)
    }
}
