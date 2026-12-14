package pl.pogodnik.data.weather

import java.time.Instant
import java.time.ZoneId
import pl.pogodnik.domain.model.DailyForecast
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WmoWeatherCode

/**
 * Dni z godzin dla modeli bez prognozy dobowej (MET Norway). Opad liczony z wagą odstępu do następnego punktu
 * (MET po 2–3 dobach podaje punkty co 6 h, z opadem jako średnią mm/h). Kod dnia = najbardziej „pogodowy” kod
 * w godzinach 6–21 (wyższy kod WMO ≈ poważniejsze zjawisko). Wschód/zachód słońca z prognozy referencyjnej.
 */
object DailyAggregation {
    fun fromHourly(hourly: List<HourlyForecast>, zone: ZoneId, reference: List<DailyForecast>): List<DailyForecast> {
        val sorted = hourly.sortedBy { it.epochSeconds }
        val byRefDate = reference.associateBy { it.dateIso }
        return sorted.indices.groupBy { Instant.ofEpochSecond(sorted[it].epochSeconds).atZone(zone).toLocalDate() }
            .map { (date, indices) ->
                val hours = indices.map { sorted[it] }
                val precipitation = indices.sumOf { i ->
                    val next = sorted.getOrNull(i + 1)?.epochSeconds ?: (sorted[i].epochSeconds + 3600)
                    sorted[i].precipitationMm * ((next - sorted[i].epochSeconds) / 3600.0).coerceIn(1.0, 6.0)
                }
                val daytime = hours.filter { Instant.ofEpochSecond(it.epochSeconds).atZone(zone).hour in 6..21 }.ifEmpty { hours }
                val ref = byRefDate[date.toString()]
                DailyForecast(
                    dateIso = date.toString(),
                    minTempC = hours.minOf { it.temperatureC },
                    maxTempC = hours.maxOf { it.temperatureC },
                    precipitationSumMm = precipitation,
                    precipitationProbabilityMaxPercent = hours.mapNotNull { it.precipitationProbabilityPercent }.maxOrNull(),
                    windSpeedMaxKmh = hours.mapNotNull { it.windSpeedKmh }.maxOrNull(),
                    uvIndexMax = ref?.uvIndexMax,
                    sunriseEpochSeconds = ref?.sunriseEpochSeconds,
                    sunsetEpochSeconds = ref?.sunsetEpochSeconds,
                    weatherCode = WmoWeatherCode(daytime.maxOf { it.weatherCode.code }),
                )
            }
    }
}
