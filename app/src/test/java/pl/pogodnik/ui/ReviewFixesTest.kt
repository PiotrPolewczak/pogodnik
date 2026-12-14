package pl.pogodnik.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.weather.ModelSelection
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.notify.MorningBrief
import pl.pogodnik.ui.map.MapUrls
import pl.pogodnik.work.BackgroundRefresher
import pl.pogodnik.work.MorningBriefScheduler

/** Testy poprawek z review Antigravity (2026-11-25). */
class ReviewFixesTest {

    @Test
    fun `current conditions follow the selected model, Open-Meteo current only for ICON (review 2c)`() {
        val t = 1_800_000_000L - 1_800_000_000L % 3600
        val series = mapOf(
            WeatherModelId.ICON_SEAMLESS to listOf(HourlyForecast(t, 1.0)),
            WeatherModelId.ECMWF_IFS to listOf(HourlyForecast(t, 5.0)),
        )
        val omCurrent = CurrentWeather(temperatureC = 0.4)
        val icon = ModelSelection.select(series, WeatherModelId.ICON_SEAMLESS, t + 600, emptyMap(), emptyList(), omCurrent)!!
        assertEquals(0.4, icon.current.temperatureC, 1e-9)
        val ecmwf = ModelSelection.select(series, WeatherModelId.ECMWF_IFS, t + 600, emptyMap(), emptyList(), omCurrent)!!
        assertEquals(5.0, ecmwf.current.temperatureC, 1e-9)
        val merged = ModelSelection.select(series, WeatherModelId.MERGED, t + 600, emptyMap(), emptyList(), omCurrent)!!
        assertEquals(WeatherModelId.MERGED, merged.active)
        assertEquals(3.0, merged.current.temperatureC, 1e-9)
    }

    @Test
    fun `morning brief rescheduled after a run never lands on the same day (review 3)`() {
        val at7 = java.time.Instant.parse("2026-11-25T06:00:00Z").toEpochMilli() // 07:00 czasu polskiego
        val earlyWake = at7 - 40 // 06:59:59.960
        assertEquals(at7 + 24 * 3_600_000L, MorningBrief.nextTriggerEpochMillis(earlyWake + MorningBriefScheduler.AFTER_RUN_GAP_MILLIS, 7, 0))
        val lateWake = at7 + 14 * 60_000L // spóźniony o 14 min
        assertEquals(at7 + 24 * 3_600_000L, MorningBrief.nextTriggerEpochMillis(lateWake + MorningBriefScheduler.AFTER_RUN_GAP_MILLIS, 7, 0))
    }

    @Test
    fun `every map layer opens an https Windy or Airly page centred on the city (public release 2_2)`() {
        val krakow = pl.pogodnik.domain.model.GeoPoint(50.06143, 19.93658)
        val urls = pl.pogodnik.ui.map.MapLayer.entries.associateWith { MapUrls.forLayer(it, krakow) }
        assertEquals(6, urls.size)
        urls.values.forEach { url ->
            val u = java.net.URI(url)
            assertEquals(url, "https", u.scheme)
            assertTrue(url, u.host == "www.windy.com" || u.host == "airly.org")
            assertTrue(url, "50.0614" in url && "19.9366" in url)
        }
        assertEquals("https://www.windy.com/?radar,50.0614,19.9366,8", urls[pl.pogodnik.ui.map.MapLayer.RADAR])
        assertEquals("https://www.windy.com/?temp,50.0614,19.9366,8", urls[pl.pogodnik.ui.map.MapLayer.TEMPERATURE])
        assertEquals("https://airly.org/map/pl/#50.0614,19.9366,11", urls[pl.pogodnik.ui.map.MapLayer.AIR])
        assertEquals(setOf("radar", "rain", "clouds", "wind", "temp"), urls.values.filter { "windy" in it }.map { it.substringAfter("?").substringBefore(",") }.toSet())
    }

    @Test
    fun `no WebView anywhere in the app sources (public release 2_2)`() {
        val offenders = java.io.File("src").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "/test" !in it.invariantSeparatorsPath.substringAfter("src") }
            .filter { "android.webkit.WebView" in it.readText() }
            .map { it.path }.toList()
        assertTrue(offenders.toString(), offenders.isEmpty())
    }

    @Test
    fun `gaps longer than three days are not counted as missed runs (review 17)`() {
        assertEquals(0, BackgroundRefresher.missedRuns(gapMillis = 30L * 24 * 3_600_000L, intervalMinutes = 60))
        assertEquals(1, BackgroundRefresher.missedRuns(gapMillis = 125 * 60_000L, intervalMinutes = 60))
    }

    @Test
    fun `release build keeps background resources looked up by name (review 1)`() {
        val keep = java.io.File("src/main/res/raw/keep.xml").readText()
        assertTrue(keep.contains("tools:keep=\"@drawable/bg_*\""))
    }
}
