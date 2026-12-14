package pl.pogodnik.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.openmeteo.OPEN_METEO_MODELS
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.data.openmeteo.OpenMeteoParser
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

class OpenMeteoTest {

    private fun fixture(name: String): JsonObject = AppJson.parseToJsonElement(Fixtures.read(name)).jsonObject

    @Test
    fun `multi-model forecast parses all three models and tolerates null-only columns`() {
        val forecast = OpenMeteoParser.parseForecast(fixture("openmeteo_forecast_krakow_multimodel.json"), OPEN_METEO_MODELS)

        assertEquals(OPEN_METEO_MODELS.toSet(), forecast.hourly.keys)
        forecast.hourly.values.forEach { assertEquals(168, it.size) }
        assertEquals(3600, forecast.utcOffsetSeconds)
        // W fixture ECMWF i ICON nie mają UV, a GFS nie ma temperatury gruntu — kolumny same nulle → null, bez wyjątku.
        assertNull(forecast.hourly.getValue(WeatherModelId.ECMWF_IFS).first().uvIndex)
        assertNull(forecast.hourly.getValue(WeatherModelId.GFS_SEAMLESS).first().soilTemperature0cmC)
        assertNotNull(forecast.hourly.getValue(WeatherModelId.ICON_SEAMLESS).first().soilTemperature0cmC)
        assertNotNull(forecast.current)
        val daily = forecast.daily.getValue(WeatherModelId.ICON_SEAMLESS)
        assertEquals(7, daily.size)
        assertTrue(daily.all { it.dateIso.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && it.maxTempC >= it.minTempC })
        assertNotNull(daily.first().sunriseEpochSeconds)
    }

    @Test
    fun `model requested but absent in response is skipped instead of failing`() {
        // icon_d2 bywa pomijany przez Open-Meteo dla punktów poza domeną (np. Kraków) — zachowujemy się tak samo dla ICON.
        val root = AppJson.parseToJsonElement(
            """
            {"utc_offset_seconds":3600,
             "hourly":{"time":[1700000000,1700003600],
                       "temperature_2m_ecmwf_ifs025":[1.5,2.0],
                       "weather_code_ecmwf_ifs025":[3,61]},
             "daily":{"time":[1699999200],
                      "temperature_2m_max_ecmwf_ifs025":[4.0],"temperature_2m_min_ecmwf_ifs025":[-1.0]}}
            """.trimIndent(),
        ).jsonObject
        val forecast = OpenMeteoParser.parseForecast(root, listOf(WeatherModelId.ICON_SEAMLESS, WeatherModelId.ECMWF_IFS))

        assertEquals(setOf(WeatherModelId.ECMWF_IFS), forecast.hourly.keys)
        assertEquals(61, forecast.hourly.getValue(WeatherModelId.ECMWF_IFS)[1].weatherCode.code)
        assertNull(forecast.current)
    }

    @Test
    fun `single model response without suffixes is parsed`() {
        val root = AppJson.parseToJsonElement(
            """{"hourly":{"time":[1700000000],"temperature_2m":["7.25"],"precipitation":[null]}}""",
        ).jsonObject
        val rows = OpenMeteoParser.parseForecast(root, listOf(WeatherModelId.ICON_SEAMLESS)).hourly.getValue(WeatherModelId.ICON_SEAMLESS)
        assertEquals(7.25, rows.single().temperatureC, 0.0)
        assertEquals(0.0, rows.single().precipitationMm, 0.0)
    }

    @Test
    fun `air quality and geocoding fixtures parse`() {
        val aq = OpenMeteoParser.parseAirQuality(fixture("openmeteo_airquality_krakow.json"))
        assertEquals(19.5, aq.pm25!!, 0.0)
        assertEquals(43, aq.europeanAqi)
        assertEquals(48, aq.hourly.size)

        val places = OpenMeteoParser.parseSearch(fixture("openmeteo_geocoding_krakow.json"))
        assertEquals("Kraków", places.first().name)
        assertEquals("PL", places.first().countryCode)
        assertTrue(OpenMeteoParser.parseSearch(fixture("openmeteo_geocoding_postal_30-001.json")).isEmpty())
    }

    @Test
    fun `client sends models, coordinates and unixtime to forecast endpoint`() = runTest {
        TestServer().use { server ->
            server.fixture("/v1/forecast", "openmeteo_forecast_krakow_multimodel.json")
            val client = OpenMeteoClient(server.httpClient(), server.baseUrl, server.baseUrl, server.baseUrl)

            val forecast = client.forecast(GeoPoint(50.06471234, 19.945))

            assertEquals(3, forecast.hourly.size)
            val url = server.requestsTo("/v1/forecast").single().requestUrl!!
            assertEquals("ecmwf_ifs025,icon_seamless,gfs_seamless".split(",").toSet(),
                url.queryParameter("models")!!.split(",").toSet())
            assertEquals("50.0647", url.queryParameter("latitude"))
            assertEquals("unixtime", url.queryParameter("timeformat"))
            assertEquals("Pogodnik-test/1.0", server.requests.single().getHeader("User-Agent"))
        }
    }

    @Test
    fun `search ignores one-letter queries and returns empty list for unknown place`() = runTest {
        TestServer().use { server ->
            server.fixture("/v1/search", "openmeteo_geocoding_empty.json")
            val client = OpenMeteoClient(server.httpClient(), server.baseUrl, server.baseUrl, server.baseUrl)

            assertTrue(client.search("K").isEmpty())
            assertTrue(server.requests.isEmpty())
            assertTrue(client.search("Qxzqxzqxz").isEmpty())
            assertFalse(server.requests.isEmpty())
        }
    }
}
