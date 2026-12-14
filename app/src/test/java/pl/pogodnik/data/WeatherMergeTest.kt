package pl.pogodnik.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.weather.WeatherMerge
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.ModelHourlySeries
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WmoWeatherCode
import pl.pogodnik.testutil.SampleData
import pl.pogodnik.ui.home.ModelComparison

class WeatherMergeTest {

    private val now = 1_800_000_000L - 1_800_000_000L % 3600

    private fun h(offsetH: Int, temp: Double, rain: Double = 0.0, code: Int = 3, gust: Double? = null) =
        HourlyForecast(epochSeconds = now + offsetH * 3600L, temperatureC = temp, precipitationMm = rain, weatherCode = WmoWeatherCode(code), windGustKmh = gust)

    @Test
    fun `median for temperature and wind, maximum for precipitation`() {
        val merged = WeatherMerge.merge(
            mapOf(
                WeatherModelId.ICON_SEAMLESS to listOf(h(1, 2.0, 0.2, gust = 30.0)),
                WeatherModelId.ECMWF_IFS to listOf(h(1, 4.0, 1.5, gust = 50.0)),
                WeatherModelId.GFS_SEAMLESS to listOf(h(1, 10.0, 0.0, gust = 40.0)),
            ),
            now,
        ).single()
        assertEquals(4.0, merged.temperatureC, 1e-9) // mediana odporna na skrajny GFS
        assertEquals(1.5, merged.precipitationMm, 1e-9)
        assertEquals(40.0, merged.windGustKmh!!, 1e-9)
        assertEquals(3.0, WeatherMerge.median(listOf(2.0, 4.0))!!, 1e-9)
        assertNull(WeatherMerge.median(emptyList()))
    }

    @Test
    fun `icon decides the weather icon up to 48 h, ecmwf later, with fallback to the next model`() {
        val series = mapOf(
            WeatherModelId.ICON_SEAMLESS to listOf(h(10, 1.0, code = 61), h(60, 1.0, code = 61)),
            WeatherModelId.ECMWF_IFS to listOf(h(10, 1.0, code = 71), h(60, 1.0, code = 71), h(20, 1.0, code = 71)),
        )
        val merged = WeatherMerge.merge(series, now).associateBy { ((it.epochSeconds - now) / 3600).toInt() }
        assertEquals(61, merged.getValue(10).weatherCode.code)  // ≤ 48 h → ICON
        assertEquals(71, merged.getValue(60).weatherCode.code)  // > 48 h → ECMWF
        assertEquals(71, merged.getValue(20).weatherCode.code)  // ICON nie ma tej godziny → następny model
    }

    @Test
    fun `six-hourly points are not interpolated and input order does not matter`() {
        val icon = (0..12).map { h(it, it.toDouble()) }
        val met = listOf(h(0, 100.0), h(6, 100.0), h(12, 100.0)) // punkty co 6 h
        val a = WeatherMerge.merge(linkedMapOf(WeatherModelId.ICON_SEAMLESS to icon, WeatherModelId.MET_NORWAY to met), now)
        val b = WeatherMerge.merge(linkedMapOf(WeatherModelId.MET_NORWAY to met, WeatherModelId.ICON_SEAMLESS to icon), now)
        assertEquals(a, b)
        val byOffset = a.associateBy { ((it.epochSeconds - now) / 3600).toInt() }
        assertEquals(3.0, byOffset.getValue(3).temperatureC, 1e-9) // tylko ICON — MET nie „rozlany” na 3:00
        assertEquals((6.0 + 100.0) / 2, byOffset.getValue(6).temperatureC, 1e-9)
    }

    @Test
    fun `model comparison rows show each model, no value where a model has no point, and the spread`() {
        val snapshot = SampleData.snapshot.copy(
            activeModel = WeatherModelId.ICON_SEAMLESS,
            modelSeries = listOf(
                ModelHourlySeries(WeatherModelId.ICON_SEAMLESS, (0..48).map { h(it, 2.0, rain = 0.5) }),
                ModelHourlySeries(WeatherModelId.MET_NORWAY, listOf(h(0, 4.0), h(6, 4.0), h(12, 4.0))),
            ),
        )
        val rows = ModelComparison.rows(snapshot, now + 600)
        assertEquals(listOf(WeatherModelId.ICON_SEAMLESS, WeatherModelId.MET_NORWAY), rows.map { it.model })
        assertTrue(rows.first().active)
        assertNull(rows[1].temperatures[1]) // +3 h: MET nie ma punktu
        assertEquals(12.0, rows.first().precipitation24hMm!!, 1e-9)
        assertEquals(2.0, ModelComparison.spread(rows)[0]!!, 1e-9)
        assertNull(ModelComparison.spread(rows)[1])
    }
}
