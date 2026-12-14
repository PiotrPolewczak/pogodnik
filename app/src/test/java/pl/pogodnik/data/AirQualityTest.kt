package pl.pogodnik.data

import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.cache.JsonFileStore
import pl.pogodnik.data.gios.AirQualityProvider
import pl.pogodnik.data.gios.CachedStations
import pl.pogodnik.data.gios.GiosClient
import pl.pogodnik.data.gios.GiosParser
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.domain.model.AirQualityIndex
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

class AirQualityTest {

    private val krakow = GeoPoint(50.0647, 19.9450)

    private fun TestServer.giosFixtures() {
        fixture("/pjp-api/v1/rest/station/findAll", "gios_station_findall.json")
        fixture("/pjp-api/v1/rest/station/sensors/400", "gios_sensors_400.json")
        fixture("/pjp-api/v1/rest/aqindex/getIndex/400", "gios_aqindex_400.json")
        fixture("/pjp-api/v1/rest/data/getData/2752", "gios_getdata_pm25.json")
        body("/pjp-api/v1/rest/data/getData/2750", """{"Lista danych pomiarowych":[{"Data":"x","Wartość":null},{"Data":"y","Wartość":21.4}]}""")
        fixture("/v1/air-quality", "openmeteo_airquality_krakow.json")
    }

    private fun provider(server: TestServer, now: () -> Long = { 1_000_000L }): AirQualityProvider {
        val http = server.httpClient()
        return AirQualityProvider(
            gios = GiosClient(http, server.baseUrl),
            openMeteo = OpenMeteoClient(http, server.baseUrl, server.baseUrl, server.baseUrl),
            stationCache = JsonFileStore(Files.createTempDirectory("gios").toFile(), CachedStations.serializer()),
            clock = now,
        )
    }

    @Test
    fun `gios parsers read polish keys, latest non-null value and index category`() {
        val stations = GiosParser.parseStations(AppJson.parseToJsonElement(Fixtures.read("gios_station_findall.json")).jsonObject)
        assertEquals(288, stations.size)
        val s400 = stations.single { it.id == 400L }
        assertEquals(50.057678, s400.location.latitude, 1e-6)
        assertEquals(10.7, GiosParser.parseLatestValue(AppJson.parseToJsonElement(Fixtures.read("gios_getdata_pm25.json")).jsonObject)!!, 0.0)
        assertEquals(AirQualityIndex.VERY_GOOD, GiosParser.parseIndex(AppJson.parseToJsonElement(Fixtures.read("gios_aqindex_400.json")).jsonObject))
        assertEquals(AirQualityIndex.UNKNOWN, GiosParser.parseIndex(null))
    }

    @Test
    fun `nearby gios station is used with measured PM and official index`() = runTest {
        TestServer().use { server ->
            server.giosFixtures()
            val aq = provider(server).airQuality(krakow)!!

            assertEquals(AirQualityProvider.SOURCE_GIOS, aq.sourceLabel)
            assertFalse(aq.isForecastFallback)
            assertEquals(10.7, aq.pm25!!, 0.0)
            assertEquals(21.4, aq.pm10!!, 0.0)
            assertEquals(AirQualityIndex.VERY_GOOD, aq.index)
            assertTrue(aq.stationDistanceKm!! < 25.0)
            assertEquals(48, aq.hourlyForecast.size) // prognoza Open-Meteo dołączona także przy pomiarze GIOŚ
        }
    }

    @Test
    fun `no station within 25 km falls back to open-meteo forecast`() = runTest {
        TestServer().use { server ->
            server.giosFixtures()
            val aq = provider(server).airQuality(GeoPoint(47.0, 10.0))!! // Alpy, daleko od stacji GIOŚ

            assertEquals(AirQualityProvider.SOURCE_OPEN_METEO, aq.sourceLabel)
            assertTrue(aq.isForecastFallback)
            assertEquals(19.5, aq.pm25!!, 0.0)
            assertEquals(AirQualityIndex.MODERATE, aq.index) // EAQI 43
            assertNull(aq.stationName)
            assertTrue(server.requestsTo("/pjp-api/v1/rest/station/sensors/400").isEmpty())
        }
    }

    @Test
    fun `gios outage falls back to open-meteo`() = runTest {
        TestServer().use { server ->
            server.fixture("/v1/air-quality", "openmeteo_airquality_krakow.json")
            server.body("/pjp-api/v1/rest/station/findAll", "", code = 503)

            val aq = provider(server).airQuality(krakow)!!

            assertTrue(aq.isForecastFallback)
        }
    }

    @Test
    fun `station list is cached for 24 hours`() = runTest {
        TestServer().use { server ->
            server.giosFixtures()
            var now = 0L
            val p = provider(server) { now }

            p.airQuality(krakow)
            now += 23 * 3_600_000L
            p.airQuality(krakow)
            assertEquals(1, server.requestsTo("/pjp-api/v1/rest/station/findAll").size)

            now += 2 * 3_600_000L
            p.airQuality(krakow)
            assertEquals(2, server.requestsTo("/pjp-api/v1/rest/station/findAll").size)
        }
    }

    @Test
    fun `european aqi bands map to six polish categories`() {
        assertEquals(AirQualityIndex.VERY_GOOD, AirQualityProvider.europeanAqiToIndex(15))
        assertEquals(AirQualityIndex.SUFFICIENT, AirQualityProvider.europeanAqiToIndex(75))
        assertEquals(AirQualityIndex.VERY_BAD, AirQualityProvider.europeanAqiToIndex(140))
        assertEquals(AirQualityIndex.UNKNOWN, AirQualityProvider.europeanAqiToIndex(null))
    }
}
