package pl.pogodnik.data.weather

import pl.pogodnik.data.openmeteo.OPEN_METEO_MODELS
import pl.pogodnik.data.openmeteo.openMeteoKey
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.DailyForecast
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherZone

/**
 * Wybór aktywnego modelu z dostępnych serii (wspólny dla pobrania z sieci i przeliczenia bez sieci po zmianie
 * modelu w ustawieniach — review 🔴2). Wybrany model zostaje „chcianym” także, gdy jego serii zabrakło; wtedy
 * aktywny jest zastępczy (`isFallback`).
 */
object ModelSelection {
    data class Selection(
        val active: WeatherModelId,
        val isFallback: Boolean,
        val hourly: List<HourlyForecast>,
        val daily: List<DailyForecast>,
        val current: CurrentWeather,
        val sourceLabel: String,
    )

    fun select(
        series: Map<WeatherModelId, List<HourlyForecast>>,
        preferred: WeatherModelId,
        nowSeconds: Long,
        openMeteoDaily: Map<WeatherModelId, List<DailyForecast>>,
        referenceDaily: List<DailyForecast>,
        openMeteoCurrent: CurrentWeather?,
    ): Selection? {
        val available = series.filterValues { it.isNotEmpty() }
        // Tryb scalony (zad. 6.2): mediana/maksimum ze wszystkich modeli; przy jednym modelu nie ma czego scalać.
        val merged = if (preferred == WeatherModelId.MERGED && available.size >= 2) WeatherMerge.merge(available, nowSeconds) else emptyList()
        val wanted = preferred.takeIf { it != WeatherModelId.MERGED || merged.isNotEmpty() } ?: WeatherModelId.ICON_SEAMLESS
        val active = if (merged.isNotEmpty()) {
            WeatherModelId.MERGED
        } else {
            (listOf(wanted) + OPEN_METEO_MODELS + available.keys).firstOrNull { !available[it].isNullOrEmpty() } ?: return null
        }
        val isFallback = active != wanted || (preferred == WeatherModelId.MERGED && merged.isEmpty())
        val hourly = if (active == WeatherModelId.MERGED) merged else available.getValue(active)
        val daily = openMeteoDaily[active]?.takeIf { it.isNotEmpty() }
            ?: DailyAggregation.fromHourly(hourly, WeatherZone.POLAND, referenceDaily).ifEmpty { referenceDaily }
        return Selection(
            active = active,
            isFallback = isFallback,
            hourly = hourly,
            daily = daily,
            // Blok `current` Open-Meteo dotyczy modelu domyślnego (ICON) — dla innych/scalonego bieżąca godzina serii.
            current = openMeteoCurrent?.takeIf { active == WeatherModelId.ICON_SEAMLESS } ?: currentFromHourly(hourly, nowSeconds),
            sourceLabel = when (active) {
                WeatherModelId.MERGED -> "Scalony: " + available.keys.sortedBy { it.ordinal }.joinToString(", ") { it.displayName }
                else -> (if (active.openMeteoKey != null) "Open-Meteo · " else "") + active.displayName
            } + if (isFallback) " (zastępcze)" else "",
        )
    }

    fun currentFromHourly(hourly: List<HourlyForecast>, nowSeconds: Long): CurrentWeather {
        val h = hourly.lastOrNull { it.epochSeconds <= nowSeconds } ?: hourly.first()
        return CurrentWeather(
            temperatureC = h.temperatureC,
            apparentTemperatureC = h.apparentTemperatureC,
            humidityPercent = h.humidityPercent,
            windSpeedKmh = h.windSpeedKmh,
            windGustKmh = h.windGustKmh,
            pressureHpa = h.pressureHpa,
            uvIndex = h.uvIndex,
            precipitationMm = h.precipitationMm,
            weatherCode = h.weatherCode,
            isDay = h.isDay,
        )
    }
}
