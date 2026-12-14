package pl.pogodnik.data

import java.io.File
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.imgw.ImgwParser
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.teryt.PowiatLocator
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.WarningSeverity
import pl.pogodnik.testutil.Fixtures

class ImgwAndTerytTest {

    @Test
    fun `warnings fixture parses severity, validity in Warsaw time and teryt lists`() {
        val warnings = ImgwParser.parseWarnings(AppJson.parseToJsonElement(Fixtures.read("imgw_warningsmeteo.json")).jsonArray)

        assertEquals(3, warnings.size)
        val ice = warnings.single { it.id == "Sk20261124105039048" }
        assertEquals("Oblodzenie", ice.eventName)
        assertEquals(WarningSeverity.LEVEL_1, ice.severity)
        assertEquals(80, ice.probabilityPercent)
        assertTrue("1261" in ice.terytPowiaty)
        // "2026-11-25 09:00:00" czasu polskiego (CET, UTC+1) = 08:00 UTC
        assertEquals(java.time.Instant.parse("2026-11-25T08:00:00Z").epochSecond, ice.validToEpochSeconds)
    }

    @Test
    fun `malformed warnings are skipped`() {
        val json = """[{"id":"x","nazwa_zdarzenia":"Burze","stopien":"7","obowiazuje_od":"2026-01-01 00:00:00","obowiazuje_do":"2026-01-02 00:00:00"},
                       {"id":"y","stopien":"2"}]"""
        assertTrue(ImgwParser.parseWarnings(AppJson.parseToJsonElement(json).jsonArray).isEmpty())
    }

    @Test
    fun `synop parses quoted numbers and matches station by normalized city name`() {
        val stations = ImgwParser.parseSynop(AppJson.parseToJsonElement(Fixtures.read("imgw_synop.json")).jsonArray)

        assertTrue(stations.size > 50)
        val bielsko = ImgwParser.matchStation(stations, "Bielsko-Biała")
        assertNotNull(bielsko)
        assertEquals("Bielsko Biała", bielsko!!.stationName)
        assertEquals(-0.8, bielsko.temperatureC!!, 0.0)
        assertEquals(95.7, bielsko.humidityPercent!!, 0.0)
        assertNotNull(ImgwParser.matchStation(stations, "KRAKÓW"))
        assertNull(ImgwParser.matchStation(stations, "Wieliczka"))
    }

    private val locator = PowiatLocator { File("src/main/assets/poland_powiaty_teryt.geojson").inputStream() }

    @Test
    fun `point in polygon resolves cities, surrounding land powiaty and enclaves`() {
        assertEquals("1261", locator.locate(GeoPoint(50.0647, 19.9450))?.teryt) // Kraków (miasto na prawach powiatu)
        assertEquals("1206", locator.locate(GeoPoint(49.9750, 19.8280))?.teryt) // Skawina, powiat krakowski
        assertEquals("1219", locator.locate(GeoPoint(49.9870, 20.0650))?.teryt) // Wieliczka, powiat wielicki
        assertEquals("1465", locator.locate(GeoPoint(52.2297, 21.0122))?.teryt) // Warszawa
        assertEquals("2261", locator.locate(GeoPoint(54.3520, 18.6466))?.teryt) // Gdańsk
        assertEquals("powiat Kraków", locator.locate(GeoPoint(50.0647, 19.9450))?.name)
    }

    @Test
    fun `points outside Poland have no powiat`() {
        assertNull(locator.locate(GeoPoint(52.5200, 13.4050))) // Berlin
        assertNull(locator.locate(GeoPoint(55.5000, 17.0000))) // Bałtyk
    }
}
