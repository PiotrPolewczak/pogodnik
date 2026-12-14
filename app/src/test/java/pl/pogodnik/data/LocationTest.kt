package pl.pogodnik.data

import kotlinx.coroutines.async
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.location.CityResolver
import pl.pogodnik.data.location.CitySearchService
import pl.pogodnik.data.location.FallbackReverseGeocoder
import pl.pogodnik.data.location.NominatimClient
import pl.pogodnik.data.location.NominatimParser
import pl.pogodnik.data.location.RateLimiter
import pl.pogodnik.data.location.ReverseGeocoder
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.data.settings.DataStoreCityRepository
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

class LocationTest {

    @Test
    fun `polish postal code format is recognised`() {
        assertTrue(CitySearchService.isPolishPostalCode("30-001"))
        assertTrue(CitySearchService.isPolishPostalCode(" 00-950 "))
        assertFalse(CitySearchService.isPolishPostalCode("30001"))
        assertFalse(CitySearchService.isPolishPostalCode("30-0011"))
        assertFalse(CitySearchService.isPolishPostalCode("Kraków"))
    }

    @Test
    fun `nominatim reverse keeps user coordinates and postal search reads city`() {
        val point = GeoPoint(50.0647, 19.945)
        val reverse = NominatimParser.parsePlace(AppJson.parseToJsonElement(Fixtures.read("nominatim_reverse_krakow.json")).jsonObject, point)!!
        assertEquals("Kraków", reverse.name)
        assertEquals("województwo małopolskie", reverse.region)
        assertEquals("PL", reverse.countryCode)
        assertEquals(point, reverse.location)

        val postal = AppJson.parseToJsonElement(Fixtures.read("nominatim_search_postal_30-001.json")).jsonArray
        val place = NominatimParser.parsePlace(postal.first().jsonObject, null)!!
        assertEquals("Kraków", place.name)
        assertEquals(50.0637899, place.location.latitude, 1e-7)
    }

    @Test
    fun `typing never calls nominatim and submitted postal code falls back to nominatim once`() = runTest {
        TestServer().use { server ->
            server.fixture("/v1/search", "openmeteo_geocoding_postal_30-001.json") // pusta lista
            server.fixture("/search", "nominatim_search_postal_30-001.json")
            val http = server.httpClient()
            val service = CitySearchService(
                OpenMeteoClient(http, server.baseUrl, server.baseUrl, server.baseUrl),
                NominatimClient(http, server.baseUrl),
            )

            assertTrue(service.searchAsYouType("30-001").isEmpty())
            assertTrue(server.requests.isEmpty())

            val results = service.searchSubmitted("30-001")
            assertEquals("Kraków", results.single().name)
            assertEquals(1, server.requestsTo("/search").size)
            assertEquals("30-001", server.requestsTo("/search").single().requestUrl!!.queryParameter("postalcode"))
        }
    }

    @Test
    fun `reverse geocoding is cached per ~100 m`() = runTest {
        TestServer().use { server ->
            server.fixture("/reverse", "nominatim_reverse_krakow.json")
            val nominatim = NominatimClient(server.httpClient(), server.baseUrl, RateLimiter(0))

            nominatim.reverse(GeoPoint(50.06471, 19.94501))
            nominatim.reverse(GeoPoint(50.06474, 19.94498))

            assertEquals(1, server.requestsTo("/reverse").size)
        }
    }

    @Test
    fun `rate limiter spaces calls at least one second apart`() = runTest {
        val limiter = RateLimiter(1_000) { currentTime }
        val starts = mutableListOf<Long>()
        val jobs = List(3) { async { limiter.run { starts += currentTime } } }
        jobs.forEach { it.await() }
        assertEquals(listOf(0L, 1_000L, 2_000L), starts)
    }

    @Test
    fun `reverse geocoder falls back to next source and resolver adds teryt`() = runTest {
        val failing = ReverseGeocoder { error("Geocoder niedostępny") }
        val nominatimLike = ReverseGeocoder {
            PlaceSearchResult(name = "Skawina", region = "małopolskie", countryCode = "PL", location = it, source = "test")
        }
        val resolver = CityResolver(FallbackReverseGeocoder(listOf(failing, nominatimLike))) { "1206" }

        val city = resolver.currentLocationCity(GeoPoint(49.975, 19.828))

        assertEquals("Skawina", city.name)
        assertEquals("1206", city.terytPowiat)
        assertEquals(DataStoreCityRepository.CURRENT_LOCATION_ID, city.id)
        assertTrue(city.isCurrentLocation)

        val unnamed = CityResolver(FallbackReverseGeocoder(listOf(failing))) { null }.currentLocationCity(GeoPoint(0.0, 0.0))
        assertEquals(CityResolver.FALLBACK_NAME, unnamed.name)
    }
}
