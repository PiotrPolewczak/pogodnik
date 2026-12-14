package pl.pogodnik.data

import java.time.Instant
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.metno.MetNorwayClient
import pl.pogodnik.data.metno.MetNorwayParser
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

class MultiModelClientsTest {

    private val krakow = GeoPoint(50.06471234, 19.94499876)

    @Test
    fun `MET Norway compact is parsed into hourly forecast with WMO codes`() {
        val hours = MetNorwayParser.parse(AppJson.parseToJsonElement(Fixtures.read("metno_compact_krakow.json")))
        assertEquals(90, hours.size)
        assertEquals(Instant.parse("2026-11-24T23:00:00Z").epochSecond, hours.first().epochSeconds)
        assertEquals(0.1, hours.first().temperatureC, 1e-9)
        assertEquals(3, hours.first().weatherCode.code) // „cloudy”
        assertEquals(3.3 * 3.6, hours.first().windSpeedKmh!!, 1e-9)
        assertTrue(hours.zipWithNext().all { (a, b) -> b.epochSeconds > a.epochSeconds })
        assertEquals(0, MetNorwayParser.symbolToWmo("clearsky_night"))
        assertEquals(95, MetNorwayParser.symbolToWmo("rainandthunder"))
        assertEquals(73, MetNorwayParser.symbolToWmo("sleet")) // nie marznący opad — bez fałszywej gołoledzi
        assertFalse(MetNorwayParser.parse(AppJson.parseToJsonElement(Fixtures.read("metno_compact_krakow.json")))
            .first { it.weatherCode.code == 0 && !it.isDay }.isDay)
    }

    @Test
    fun `MET Norway client rounds coordinates, honours Expires and revalidates with If-Modified-Since`() = runTest {
        TestServer().use { server ->
            val path = "/compact"
            var first = true
            server.routes[path] = {
                if (first) {
                    first = false
                    MockResponse().setResponseCode(200).setBody(Fixtures.read("metno_compact_krakow.json"))
                        .addHeader("Expires", "Wed, 25 Nov 2026 00:08:05 GMT")
                        .addHeader("Last-Modified", "Tue, 24 Nov 2026 23:36:22 GMT")
                } else {
                    MockResponse().setResponseCode(304).addHeader("Expires", "Wed, 25 Nov 2026 01:00:00 GMT")
                }
            }
            var now = Instant.parse("2026-11-24T23:50:00Z").toEpochMilli()
            val client = MetNorwayClient(server.httpClient(), server.baseUrl, now = { now })

            assertEquals(90, client.forecast(krakow).size)
            val request = server.requestsTo(path).single()
            assertEquals("50.0647", request.requestUrl!!.queryParameter("lat"))
            assertEquals("19.9450", request.requestUrl!!.queryParameter("lon"))
            assertNull(request.getHeader("If-Modified-Since"))

            // Przed Expires — bez zapytania.
            client.forecast(krakow)
            assertEquals(1, server.requestsTo(path).size)

            // Po Expires — zapytanie warunkowe, 304 → dane z pamięci.
            now = Instant.parse("2026-11-25T00:10:00Z").toEpochMilli()
            assertEquals(90, client.forecast(krakow).size)
            assertEquals("Tue, 24 Nov 2026 23:36:22 GMT", server.requestsTo(path)[1].getHeader("If-Modified-Since"))
        }
    }
}
