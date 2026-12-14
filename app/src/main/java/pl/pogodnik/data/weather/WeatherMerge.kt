package pl.pogodnik.data.weather

import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WeatherModelId

/**
 * Deterministyczne scalanie modeli (zad. 6.2, design §2):
 * - temperatura, odczuwalna, wiatr, porywy, ciśnienie, wilgotność, UV, grunt: **mediana** wartości dostępnych modeli,
 * - opad, prawdopodobieństwo opadu i CAPE: **maksimum** (ostrożnie — lepiej uprzedzić o deszczu/burzy),
 * - kod pogody (ikona) i dzień/noc: z modelu priorytetowego — `icon_seamless` do 48 h, `ecmwf_ifs025` dalej,
 *   a gdy go brak w danej godzinie — z następnego dostępnego,
 * - bez interpolacji: model z punktami co 6 h (MET po 2–3 dobach) uczestniczy tylko w swoich godzinach.
 * Wynik nie zależy od kolejności serii na wejściu.
 */
object WeatherMerge {
    private val NEAR_PRIORITY = listOf(
        WeatherModelId.ICON_SEAMLESS, WeatherModelId.ECMWF_IFS, WeatherModelId.GFS_SEAMLESS,
        WeatherModelId.MET_NORWAY,
    )
    private val FAR_PRIORITY = listOf(
        WeatherModelId.ECMWF_IFS, WeatherModelId.ICON_SEAMLESS, WeatherModelId.GFS_SEAMLESS,
        WeatherModelId.MET_NORWAY,
    )
    const val NEAR_HOURS = 48

    fun merge(series: Map<WeatherModelId, List<HourlyForecast>>, nowEpochSeconds: Long): List<HourlyForecast> {
        val byModel = series.filterKeys { it != WeatherModelId.MERGED }
            .mapValues { (_, rows) -> rows.associateBy { it.epochSeconds } }
            .filterValues { it.isNotEmpty() }
        if (byModel.isEmpty()) return emptyList()
        val times = byModel.values.flatMap { it.keys }.toSortedSet()
        val nearLimit = nowEpochSeconds + NEAR_HOURS * 3600L
        return times.map { t ->
            val rows = byModel.values.mapNotNull { it[t] }
            val priority = if (t <= nearLimit) NEAR_PRIORITY else FAR_PRIORITY
            val lead = priority.firstNotNullOfOrNull { byModel[it]?.get(t) } ?: rows.first()
            HourlyForecast(
                epochSeconds = t,
                temperatureC = median(rows.map { it.temperatureC })!!,
                apparentTemperatureC = median(rows.mapNotNull { it.apparentTemperatureC }),
                precipitationMm = rows.maxOf { it.precipitationMm },
                precipitationProbabilityPercent = rows.mapNotNull { it.precipitationProbabilityPercent }.maxOrNull(),
                windSpeedKmh = median(rows.mapNotNull { it.windSpeedKmh }),
                windGustKmh = median(rows.mapNotNull { it.windGustKmh }),
                pressureHpa = median(rows.mapNotNull { it.pressureHpa }),
                uvIndex = median(rows.mapNotNull { it.uvIndex }),
                humidityPercent = median(rows.mapNotNull { it.humidityPercent?.toDouble() })?.toInt(),
                soilTemperature0cmC = median(rows.mapNotNull { it.soilTemperature0cmC }),
                capeJKg = rows.mapNotNull { it.capeJKg }.maxOrNull(),
                weatherCode = lead.weatherCode,
                isDay = lead.isDay,
            )
        }
    }

    /** Mediana (dla parzystej liczby — średnia dwóch środkowych); `null` dla pustej listy. */
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }
}
