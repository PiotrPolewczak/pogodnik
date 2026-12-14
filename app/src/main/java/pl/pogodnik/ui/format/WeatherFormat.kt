package pl.pogodnik.ui.format

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.DailyForecast
import pl.pogodnik.domain.model.HomeCard
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WindUnit

/** Czyste funkcje formatujące (testowane jednostkowo, niezależne od Compose). */
object WeatherFormat {
    val ZONE: ZoneId = pl.pogodnik.domain.model.WeatherZone.POLAND
    private val PL: Locale = Locale.forLanguageTag("pl-PL")
    private val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", PL)

    /** „-0°” nie istnieje: zaokrąglenie z normalizacją zera ujemnego. */
    fun temperature(celsius: Double?): String {
        if (celsius == null) return "–"
        val rounded = celsius.roundToInt()
        return "${if (rounded == 0) 0 else rounded}°"
    }

    fun wind(kmh: Double?, unit: WindUnit): String = when {
        kmh == null -> "–"
        unit == WindUnit.MS -> "${(kmh / 3.6).roundToInt()} m/s"
        else -> "${kmh.roundToInt()} km/h"
    }

    fun precipitation(mm: Double?): String = when {
        mm == null -> "–"
        mm == 0.0 -> "0 mm"
        mm < 0.1 -> "<0,1 mm"
        mm < 10 -> String.format(PL, "%.1f mm", mm)
        else -> "${mm.roundToInt()} mm"
    }

    fun pressure(hpa: Double?): String = hpa?.let { "${it.roundToInt()} hPa" } ?: "–"

    fun uv(index: Double?): String = index?.let { String.format(PL, "%.0f", it) } ?: "–"

    fun percent(value: Int?): String = value?.let { "$it%" } ?: "–"

    fun hour(epochSeconds: Long): String = HOUR.format(Instant.ofEpochSecond(epochSeconds).atZone(ZONE))

    /** „25.11 06:30” — czas w diagnostyce (milisekundy epoki). */
    fun dateTime(epochMillis: Long): String =
        java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm").format(Instant.ofEpochMilli(epochMillis).atZone(ZONE))

    /** „Dziś”, „Jutro”, potem skrót dnia tygodnia z datą: „pt 27.11”. */
    fun dayLabel(dateIso: String, today: LocalDate): String {
        val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
        return when (date) {
            today -> "Dziś"
            today.plusDays(1) -> "Jutro"
            else -> "${date.dayOfWeek.getDisplayName(TextStyle.SHORT, PL)} ${date.dayOfMonth}.${"%02d".format(date.monthValue)}"
        }
    }

    /** Kierunek wiatru (skąd wieje) w 8 rumbach. */
    fun windDirection(degrees: Int?): String {
        if (degrees == null) return ""
        val names = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return names[(((degrees % 360) + 360) % 360 + 22) / 45 % 8]
    }

    fun uvLevel(index: Double?): String = when {
        index == null -> ""
        index < 3 -> "niski"
        index < 6 -> "umiarkowany"
        index < 8 -> "wysoki"
        index < 11 -> "bardzo wysoki"
        else -> "ekstremalny"
    }

    /** Opis dla TalkBack karty bieżących warunków. */
    fun currentDescription(cityName: String, current: CurrentWeather, today: DailyForecast?): String = buildString {
        append("$cityName: ${temperature(current.temperatureC)}, ${current.weatherCode.polishDescription}")
        current.apparentTemperatureC?.let { append(", odczuwalna ${temperature(it)}") }
        today?.let { append(", od ${temperature(it.minTempC)} do ${temperature(it.maxTempC)}") }
    }

    /** Godziny danego dnia (lokalnie) — do rozwijanej listy 7 dni. */
    fun hoursOfDay(hourly: List<HourlyForecast>, dateIso: String): List<HourlyForecast> =
        hourly.filter { Instant.ofEpochSecond(it.epochSeconds).atZone(ZONE).toLocalDate().toString() == dateIso }

    /** Widoczne karty w kolejności użytkownika; nowe typy kart (po aktualizacji) dopisywane na końcu. */
    fun visibleCards(order: List<HomeCard>, hidden: Set<HomeCard>): List<HomeCard> =
        (order.distinct() + HomeCard.entries.filterNot { it in order }).filterNot { it in hidden }
}
