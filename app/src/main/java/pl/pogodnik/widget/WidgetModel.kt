package pl.pogodnik.widget

import java.time.Instant
import java.time.LocalDate
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.ui.format.WeatherFormat

/** Godzina w pasku „Teraz, 21:00, 22:00…”. */
data class HourCell(val label: String, val temperature: String, val category: WeatherIconCategory, val isDay: Boolean)

/**
 * Wiersz dnia w stylu paska zakresu: [startFraction]–[endFraction] to położenie min/max na wspólnej skali
 * wszystkich pokazanych dni; [markerFraction] — bieżąca temperatura (tylko „Dziś”).
 */
data class DayRow(
    val label: String,
    val category: WeatherIconCategory,
    val min: String,
    val max: String,
    val startFraction: Float,
    val endFraction: Float,
    val markerFraction: Float?,
    val description: String,
)

data class WidgetModel(
    val cityName: String,
    val temperature: String,
    val condition: String,
    val category: WeatherIconCategory,
    val isDay: Boolean,
    val feelsLike: String,
    val minMax: String,
    val warning: String?,
    val hours: List<HourCell>,
    val days: List<DayRow>,
    val updatedAt: String,
    val isStale: Boolean,
    val contentDescription: String,
    /** Dodatkowe wartości dla klocków Widget Studio. */
    val wind: String? = null,
    val humidity: String? = null,
    val pressure: String? = null,
    val airQuality: String? = null,
)

/** Czyste mapowanie migawki na model widżetu (testowane jednostkowo, bez zależności od RemoteViews). */
object WidgetModelMapper {
    private const val STALE_AFTER_MILLIS = 3L * 60 * 60 * 1000

    fun map(
        snapshot: WeatherSnapshot,
        nowEpochMillis: Long,
        hours: Int = 8,
        days: Int = WeatherWidgetRenderer.MAX_DAYS,
        windUnit: pl.pogodnik.domain.model.WindUnit = pl.pogodnik.domain.model.WindUnit.KMH,
    ): WidgetModel {
        val nowSeconds = nowEpochMillis / 1000
        val today: LocalDate = Instant.ofEpochMilli(nowEpochMillis).atZone(WeatherFormat.ZONE).toLocalDate()
        val c = snapshot.current
        val todayForecast = snapshot.daily.firstOrNull { it.dateIso == today.toString() } ?: snapshot.daily.firstOrNull()

        val hourStart = nowSeconds - nowSeconds % 3600
        val hourCells = snapshot.hourly.filter { it.epochSeconds >= hourStart }.take(hours).mapIndexed { i, h ->
            HourCell(
                label = if (i == 0) "Teraz" else WeatherFormat.hour(h.epochSeconds),
                temperature = WeatherFormat.temperature(h.temperatureC),
                category = h.weatherCode.category,
                isDay = h.isDay,
            )
        }

        val shownDays = snapshot.daily.filter { it.dateIso >= today.toString() }.take(days)
        val low = minOf(shownDays.minOfOrNull { it.minTempC } ?: 0.0, c.temperatureC)
        val high = maxOf(shownDays.maxOfOrNull { it.maxTempC } ?: 0.0, c.temperatureC)
        val span = (high - low).takeIf { it > 0.1 } ?: 1.0
        fun frac(t: Double) = ((t - low) / span).toFloat().coerceIn(0f, 1f)
        val dayRows = shownDays.map { d ->
            val label = WeatherFormat.dayLabel(d.dateIso, today)
            DayRow(
                label = label.substringBefore(' '),
                category = d.weatherCode.category,
                min = WeatherFormat.temperature(d.minTempC),
                max = WeatherFormat.temperature(d.maxTempC),
                startFraction = frac(d.minTempC),
                endFraction = frac(d.maxTempC),
                markerFraction = if (d.dateIso == today.toString()) frac(c.temperatureC) else null,
                description = "$label: ${d.weatherCode.polishDescription}, od ${WeatherFormat.temperature(d.minTempC)} do ${WeatherFormat.temperature(d.maxTempC)}",
            )
        }

        val topWarning = snapshot.warnings.maxByOrNull { it.severity.level }
        val warning = topWarning?.let { "⚠ ${it.eventName} (${it.severity.level}. st.)" }
        val minMax = todayForecast?.let { "${WeatherFormat.temperature(it.minTempC)} / ${WeatherFormat.temperature(it.maxTempC)}" } ?: ""
        return WidgetModel(
            cityName = snapshot.cityName,
            temperature = WeatherFormat.temperature(c.temperatureC),
            condition = c.weatherCode.polishDescription.lowercase(),
            category = c.weatherCode.category,
            isDay = c.isDay,
            feelsLike = "odczuwalna ${WeatherFormat.temperature(c.apparentTemperatureC)}",
            minMax = minMax,
            warning = warning,
            hours = hourCells,
            days = dayRows,
            updatedAt = WeatherFormat.hour(snapshot.fetchedAtEpochMillis / 1000),
            isStale = nowEpochMillis - snapshot.fetchedAtEpochMillis > STALE_AFTER_MILLIS,
            wind = c.windSpeedKmh?.let { "${WeatherFormat.wind(it, windUnit)} ${WeatherFormat.windDirection(c.windDirectionDeg)}".trim() },
            humidity = c.humidityPercent?.let { "$it%" },
            pressure = c.pressureHpa?.let { WeatherFormat.pressure(it) },
            airQuality = snapshot.airQuality?.index?.polishLabel,
            contentDescription = WeatherFormat.currentDescription(snapshot.cityName, c, todayForecast) +
                (topWarning?.let { ". Ostrzeżenie IMGW ${it.severity.level}. stopnia: ${it.eventName}" } ?: ""),
        )
    }
}
