package pl.pogodnik.notify

import java.time.Instant
import kotlinx.serialization.Serializable
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.domain.notify.WeatherNotification
import pl.pogodnik.ui.format.WeatherFormat

enum class AlertType(val channel: NotificationChannelId, val notificationId: Int) {
    RAIN(NotificationChannelId.RAIN_ALERT, 4_401),
    STORM(NotificationChannelId.STORM_ALERT, 4_402),
    ICE(NotificationChannelId.ICE_ALERT, 4_403),
    IMGW(NotificationChannelId.IMGW_WARNING, 4_500),
}

/**
 * Zdarzenie alertu. [dedupKey] identyfikuje „epizod” (np. ten sam opad od tej samej godziny), więc kolejne
 * sprawdzenia w tle nie wysyłają duplikatów. [bypassQuietHours] — tylko ostrzeżenia IMGW 3. stopnia.
 */
data class AlertEvent(
    val type: AlertType,
    val dedupKey: String,
    val title: String,
    val body: String,
    val notificationId: Int = type.notificationId,
    val bypassQuietHours: Boolean = false,
    /** Dla IMGW: identyfikator i stopień, zapamiętywane po wysłaniu. */
    val warningId: String? = null,
    val warningLevel: Int? = null,
)

/** Stan alertów zapisywany między uruchomieniami: wysłane epizody i ostatnio zgłoszony stopień ostrzeżeń IMGW. */
@Serializable
data class AlertState(
    val sent: Map<String, Long> = emptyMap(),
    val warningLevels: Map<String, Int> = emptyMap(),
)

/** Czyste reguły alertów (zad. 5.2) — bez Androida, testowane jednostkowo. */
object AlertRules {
    const val STORM_WINDOW_HOURS = 6
    const val ICE_WINDOW_HOURS = 12
    /** Warunek (c) gołoledzi: spadek ≤ 0°C w ciągu tylu godzin po opadzie. */
    const val ICE_AFTER_PRECIP_HOURS = 6
    private val FREEZING_CODES = setOf(56, 57, 66, 67)

    fun evaluate(snapshot: WeatherSnapshot, cityName: String, settings: AppSettings, nowEpochSeconds: Long, state: AlertState): List<AlertEvent> {
        val hourStart = nowEpochSeconds - nowEpochSeconds % 3600
        val hourly = snapshot.hourly.sortedBy { it.epochSeconds }
        val events = mutableListOf<AlertEvent>()

        if (settings.rainAlertEnabled) {
            val until = hourStart + (settings.rainAlertLeadMinutes.coerceAtLeast(30) + 60) * 60L
            episode(hourly, hourStart, until) { it.precipitationMm >= settings.rainAlertThresholdMm }?.let { (start, first) ->
                val peak = hourly.filter { it.epochSeconds in start..until }.maxOf { it.precipitationMm }
                val prob = first.precipitationProbabilityPercent?.let { ", prawdopodobieństwo $it%" } ?: ""
                events += AlertEvent(
                    AlertType.RAIN, "rain:$start",
                    title = "Nadchodzi deszcz — $cityName",
                    body = "${whenText(start, nowEpochSeconds)}: do ${WeatherFormat.precipitation(peak)}/h$prob.",
                )
            }
        }
        if (settings.stormAlertEnabled) {
            val until = hourStart + STORM_WINDOW_HOURS * 3600L
            episode(hourly, hourStart, until) { it.weatherCode.code in 95..99 || (it.capeJKg ?: 0.0) >= settings.stormAlertCapeThreshold }
                ?.let { (start, first) ->
                    val reason = if (first.weatherCode.code in 95..99) "prognozowana burza" else "duża energia konwekcji (CAPE ${first.capeJKg?.toInt()} J/kg)"
                    events += AlertEvent(
                        AlertType.STORM, "storm:$start",
                        title = "Możliwa burza — $cityName",
                        body = "${whenText(start, nowEpochSeconds)}: $reason.",
                    )
                }
        }
        if (settings.iceAlertEnabled) {
            val until = hourStart + ICE_WINDOW_HOURS * 3600L
            val reasonOf = { i: Int -> iceReason(hourly, i, settings.iceAlertTempThresholdC) }
            val firstIndex = hourly.indices.firstOrNull { hourly[it].epochSeconds in hourStart..until && reasonOf(it) != null }
            if (firstIndex != null) {
                var startIndex = firstIndex
                while (startIndex > 0 && reasonOf(startIndex - 1) != null) startIndex--
                val start = hourly[startIndex].epochSeconds
                events += AlertEvent(
                    AlertType.ICE, "ice:$start",
                    title = "Ryzyko gołoledzi — $cityName",
                    body = "${whenText(hourly[firstIndex].epochSeconds, nowEpochSeconds)}: ${reasonOf(firstIndex)}. Uważaj na drogach i chodnikach.",
                )
            }
        }
        if (settings.imgwWarningAlertEnabled) {
            snapshot.warnings.filter { it.validToEpochSeconds > nowEpochSeconds }.forEach { w ->
                val level = w.severity.level
                val previous = state.warningLevels[w.id]
                if (previous == null || level > previous) {
                    val raised = previous != null
                    val prob = w.probabilityPercent?.let { " · prawdopodobieństwo $it%" } ?: ""
                    events += AlertEvent(
                        AlertType.IMGW, "imgw:${w.id}:$level",
                        title = (if (raised) "Wyższy stopień: " else "Ostrzeżenie IMGW $level. stopnia: ") + w.eventName +
                            (if (raised) " ($level. st.)" else ""),
                        body = "$cityName · ${WeatherFormat.dateTime(w.validFromEpochSeconds * 1000)} – " +
                            "${WeatherFormat.dateTime(w.validToEpochSeconds * 1000)}$prob\n${w.description}".trim(),
                        notificationId = AlertType.IMGW.notificationId + Math.floorMod(w.id.hashCode(), 400),
                        bypassQuietHours = level >= 3,
                        warningId = w.id,
                        warningLevel = level,
                    )
                }
            }
        }
        return events
    }

    /**
     * Pierwsza godzina w oknie spełniająca [predicate] i początek jej epizodu (cofamy się, dopóki poprzednie godziny
     * też spełniają warunek) — dzięki temu trwający opad nie daje nowego alertu co godzinę.
     */
    private fun episode(hourly: List<HourlyForecast>, from: Long, until: Long, predicate: (HourlyForecast) -> Boolean): Pair<Long, HourlyForecast>? {
        val index = hourly.indexOfFirst { it.epochSeconds in from..until && predicate(it) }
        if (index < 0) return null
        var start = index
        while (start > 0 && predicate(hourly[start - 1])) start--
        return hourly[start].epochSeconds to hourly[index]
    }

    /** Warunki gołoledzi (a)/(b)/(c) z planu; `null`, gdy godzina jest bezpieczna. */
    private fun iceReason(hourly: List<HourlyForecast>, i: Int, tempThreshold: Double): String? {
        val h = hourly[i]
        if (h.weatherCode.code in FREEZING_CODES) return "prognozowany marznący opad"
        val soil = h.soilTemperature0cmC
        if (h.precipitationMm > 0 && h.temperatureC <= tempThreshold && soil != null && soil <= 0.0) {
            return "opad przy ${WeatherFormat.temperature(h.temperatureC)} i zamarzniętym gruncie"
        }
        if (h.temperatureC <= 0.0) {
            // Review 🟠6: okno po czasie (serie co 6 h / brakujące godziny), opad także przy dokładnie 0 °C.
            val windowStart = h.epochSeconds - ICE_AFTER_PRECIP_HOURS * 3600L
            val after = hourly.any { it.epochSeconds in windowStart until h.epochSeconds && it.precipitationMm > 0 && it.temperatureC >= 0.0 }
            if (after) return "spadek temperatury do ${WeatherFormat.temperature(h.temperatureC)} po opadzie"
        }
        return null
    }

    private fun whenText(epochSeconds: Long, now: Long): String =
        if (epochSeconds <= now) "Już teraz" else "Od ok. ${WeatherFormat.hour(epochSeconds)}"

    /** Ciche godziny w czasie lokalnym; zakres może przechodzić przez północ (np. 22–7). */
    fun isQuietHour(settings: AppSettings, epochSeconds: Long): Boolean {
        if (!settings.quietHoursEnabled) return false
        val hour = Instant.ofEpochSecond(epochSeconds).atZone(WeatherFormat.ZONE).hour
        val start = settings.quietHoursStartHour
        val end = settings.quietHoursEndHour
        return if (start <= end) hour in start until end else hour >= start || hour < end
    }

    /** Wynik jednego sprawdzenia: co wysłać i nowy stan (wysłane epizody, stopnie IMGW, wygasłe wpisy usunięte). */
    fun decide(events: List<AlertEvent>, settings: AppSettings, nowEpochMillis: Long, state: AlertState, activeWarningIds: Set<String>): Pair<List<AlertEvent>, AlertState> {
        val quiet = isQuietHour(settings, nowEpochMillis / 1000)
        val toSend = events.filter { it.dedupKey !in state.sent && (!quiet || it.bypassQuietHours) }
        val keepAfter = nowEpochMillis - 48 * 3_600_000L
        val sent = state.sent.filterValues { it >= keepAfter } + toSend.associate { it.dedupKey to nowEpochMillis }
        val levels = state.warningLevels.filterKeys { it in activeWarningIds } +
            toSend.mapNotNull { e -> e.warningId?.let { it to e.warningLevel!! } }
        return toSend to AlertState(sent, levels)
    }

    fun notificationOf(event: AlertEvent): WeatherNotification = WeatherNotification(
        id = event.notificationId,
        channel = event.type.channel,
        title = event.title,
        body = event.body.lineSequence().first(),
        expandedBody = event.body,
    )
}
