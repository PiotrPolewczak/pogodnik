package pl.pogodnik.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.domain.model.HomeCard
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WindUnit
import pl.pogodnik.domain.model.WmoWeatherCode
import pl.pogodnik.ui.about.Attributions
import pl.pogodnik.ui.format.ChartData
import pl.pogodnik.ui.format.WeatherFormat
import pl.pogodnik.ui.home.HomeLayout
import pl.pogodnik.ui.home.homeLayoutFor
import pl.pogodnik.ui.map.MapLayer
import pl.pogodnik.ui.map.MapUrls
import pl.pogodnik.domain.model.GeoPoint

class UiLogicTest {

    private fun hour(i: Int, temp: Double, precip: Double = 0.0, code: Int = 0, prob: Int? = null) =
        HourlyForecast(epochSeconds = 1_800_000_000L + i * 3600L, temperatureC = temp, precipitationMm = precip,
            precipitationProbabilityPercent = prob, weatherCode = WmoWeatherCode(code))

    @Test
    fun `temperature and units are formatted the polish way`() {
        assertEquals("0°", WeatherFormat.temperature(-0.4))
        assertEquals("-3°", WeatherFormat.temperature(-3.5))
        assertEquals("13°", WeatherFormat.temperature(12.5))
        assertEquals("–", WeatherFormat.temperature(null))
        assertEquals("36 km/h", WeatherFormat.wind(36.0, WindUnit.KMH))
        assertEquals("10 m/s", WeatherFormat.wind(36.0, WindUnit.MS))
        assertEquals("<0,1 mm", WeatherFormat.precipitation(0.05))
        assertEquals("2,4 mm", WeatherFormat.precipitation(2.4))
        assertEquals("1016 hPa", WeatherFormat.pressure(1015.6))
        assertEquals("SW", WeatherFormat.windDirection(225))
        assertEquals("N", WeatherFormat.windDirection(350))
        assertEquals("N", WeatherFormat.windDirection(-10))
    }

    @Test
    fun `day labels use today, tomorrow and short polish weekday`() {
        val today = LocalDate.of(2026, 11, 24)
        assertEquals("Dziś", WeatherFormat.dayLabel("2026-11-24", today))
        assertEquals("Jutro", WeatherFormat.dayLabel("2026-11-25", today))
        val friday = WeatherFormat.dayLabel("2026-11-27", today)
        assertTrue(friday, friday.startsWith("pt") && friday.endsWith(" 27.11"))
    }

    @Test
    fun `1h step keeps hours from the current one onwards`() {
        val hours = (0 until 30).map { hour(it, it.toDouble()) }
        val now = hours[5].epochSeconds + 1_200 // 20 min po pełnej godzinie
        val points = ChartData.points(hours, now, stepHours = 1, windows = 24)
        assertEquals(24, points.size)
        assertEquals(hours[5].epochSeconds, points.first().epochSeconds)
        assertEquals(5.0, points.first().temperatureC, 0.0)
    }

    @Test
    fun `3h step averages temperature, sums precipitation and keeps the most severe weather`() {
        val hours = listOf(
            hour(0, 1.0, 0.2, code = 61, prob = 40),
            hour(1, 2.0, 0.0, code = 95, prob = 70),
            hour(2, 3.0, 1.3, code = 3, prob = 10),
            hour(3, 4.0),
            hour(4, 5.0), // niepełne okno — pominięte
        )
        val points = ChartData.points(hours, hours[0].epochSeconds, stepHours = 3, windows = 16)
        assertEquals(1, points.size)
        assertEquals(2.0, points[0].temperatureC, 1e-9)
        assertEquals(1.5, points[0].precipitationMm, 1e-9)
        assertEquals(70, points[0].precipitationProbabilityPercent)
        assertEquals(95, points[0].weatherCode.code)
    }

    @Test
    fun `card order respects user order, hides cards and appends new card types`() {
        val visible = WeatherFormat.visibleCards(
            order = listOf(HomeCard.DAILY, HomeCard.CURRENT, HomeCard.DAILY),
            hidden = setOf(HomeCard.WIND),
        )
        assertEquals(HomeCard.DAILY, visible[0])
        assertEquals(HomeCard.CURRENT, visible[1])
        assertTrue(HomeCard.WIND !in visible)
        assertEquals(HomeCard.entries.size - 1, visible.size)
    }

    @Test
    fun `fold 6 window widths map to one or two panes`() {
        assertEquals(HomeLayout.SINGLE_COLUMN, homeLayoutFor(360))
        assertEquals(HomeLayout.TWO_PANE_MEDIUM, homeLayoutFor(700))
        assertEquals(HomeLayout.TWO_PANE_EXPANDED, homeLayoutFor(820))
    }

    @Test
    fun `map urls are https and centred on the city`() {
        val krk = GeoPoint(50.0647, 19.945)
        MapLayer.entries.forEach { assertTrue(MapUrls.forLayer(it, krk).startsWith("https://")) }
        val radar = MapUrls.forLayer(MapLayer.RADAR, krk)
        assertEquals("https://www.windy.com/?radar,50.0647,19.9450,8", radar)
        assertTrue(MapUrls.forLayer(MapLayer.AIR, krk).startsWith("https://airly.org/map/pl/#50.0647,19.9450"))
    }

    @Test
    fun `about screen contains every legally required attribution`() {
        val text = Attributions.dataSources.joinToString("\n") { "${it.source} ${it.notice} ${it.license}" }
        listOf(
            "Źródłem pochodzenia danych jest Instytut Meteorologii i Gospodarki Wodnej – Państwowy Instytut Badawczy",
            "Open-Meteo", "CC BY 4.0", "GIOŚ - EKOINFONET", "zostały przetworzone", "GUGiK", "© OpenStreetMap contributors", "ODbL",
        ).forEach { assertTrue("Brak atrybucji: $it", text.contains(it)) }
        assertTrue(Attributions.libraries.all { it.license.isNotBlank() })
        assertEquals("MET Norway tylko tam, gdzie wariant go używa", pl.pogodnik.BuildConfig.MET_NORWAY_ENABLED, text.contains("MET Norway"))
    }

    @Test
    fun `user agent identifies the app by its public repository, without an e-mail (public release 3_1)`() {
        val ua = pl.pogodnik.BuildConfig.HTTP_USER_AGENT
        assertEquals("Pogodnik/${pl.pogodnik.BuildConfig.VERSION_NAME} (+https://github.com/PiotrPolewczak/pogodnik)", ua)
        assertTrue(ua, '@' !in ua)
        assertTrue(pl.pogodnik.BuildConfig.PRIVACY_URL.startsWith(pl.pogodnik.BuildConfig.REPO_URL))
    }

    @Test
    fun `licence links in the about screen are https (public release 3_1)`() {
        val links = Attributions.dataSources.mapNotNull { it.licenseUrl } + pl.pogodnik.ui.about.APACHE_LICENSE_URL
        assertTrue(links.size >= 8)
        links.forEach { assertTrue(it, it.startsWith("https://")) }
        val text = Attributions.dataSources.joinToString(" | ") { "${it.source} ${it.notice}" }
        assertTrue(text.contains("© openrouteservice by HeiGIT | Data from OpenStreetMap"))
    }
}
