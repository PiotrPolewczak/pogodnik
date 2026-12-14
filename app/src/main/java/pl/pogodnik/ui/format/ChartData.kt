package pl.pogodnik.ui.format

import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WmoWeatherCode

/** Punkt wykresu temperatury i opadu (1 h lub zagregowane okno 3 h). */
data class ChartPoint(
    val epochSeconds: Long,
    val temperatureC: Double,
    val precipitationMm: Double,
    val precipitationProbabilityPercent: Int?,
    val weatherCode: WmoWeatherCode,
    val isDay: Boolean = true,
)

object ChartData {

    /**
     * Wybiera godziny od bieżącej (włącznie) i agreguje je w okna [stepHours] (1 lub 3):
     * temperatura = średnia, opad = suma, prawdopodobieństwo = maksimum, kod pogody = najgroźniejszy w oknie.
     * Niepełne okno na końcu horyzontu jest pomijane, żeby suma opadu nie była zaniżona.
     */
    fun points(hourly: List<HourlyForecast>, nowEpochSeconds: Long, stepHours: Int, windows: Int): List<ChartPoint> {
        require(stepHours == 1 || stepHours == 3) { "Obsługiwany krok: 1 h lub 3 h" }
        val startHour = nowEpochSeconds - nowEpochSeconds % 3600
        val upcoming = hourly.filter { it.epochSeconds >= startHour }.sortedBy { it.epochSeconds }
        return upcoming.chunked(stepHours)
            .filter { it.size == stepHours }
            .take(windows)
            .map { window ->
                ChartPoint(
                    epochSeconds = window.first().epochSeconds,
                    temperatureC = window.map { it.temperatureC }.average(),
                    precipitationMm = window.sumOf { it.precipitationMm },
                    precipitationProbabilityPercent = window.mapNotNull { it.precipitationProbabilityPercent }.maxOrNull(),
                    weatherCode = window.map { it.weatherCode }.maxBy { severity(it) },
                    isDay = window.first().isDay,
                )
            }
    }

    /** Ranking „groźności” zjawisk do wyboru ikony okna: burza > marznący opad > śnieg > deszcz > mżawka > mgła > chmury. */
    fun severity(code: WmoWeatherCode): Int = when {
        code.isThunderstorm -> 9
        code.isFreezingPrecipitation -> 8
        code.code in 71..77 || code.code in 85..86 -> 7
        code.code in 61..65 || code.code in 80..82 -> 6
        code.code in 51..55 -> 5
        code.code == 45 || code.code == 48 -> 4
        code.code == 3 -> 3
        code.code in 1..2 -> 2
        else -> 1
    }
}
