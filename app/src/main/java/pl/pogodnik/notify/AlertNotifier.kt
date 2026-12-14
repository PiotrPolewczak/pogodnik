package pl.pogodnik.notify

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.domain.notify.NotificationPublisher
import pl.pogodnik.domain.notify.WeatherNotification
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.repository.SettingsRepository
import pl.pogodnik.ui.format.WeatherFormat
import pl.pogodnik.domain.repository.activeCity

/**
 * Sprawdza alerty dla monitorowanego miasta po każdym odświeżeniu w tle: reguły ([AlertRules]), deduplikacja
 * i ciche godziny, publikacja na kanałach alertów. Stan (wysłane epizody, stopnie IMGW) jest trwały ([load]/[save]).
 */
class AlertNotifier(
    private val settings: SettingsRepository,
    private val publisher: NotificationPublisher,
    private val load: suspend () -> AlertState,
    private val save: suspend (AlertState) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** @return wysłane alerty (puste, gdy nic nowego, ciche godziny albo brak zgody na powiadomienia). */
    suspend fun check(city: SavedCity, snapshot: WeatherSnapshot): List<AlertEvent> {
        val s = settings.settings.first()
        val t = now()
        val state = load()
        val events = AlertRules.evaluate(snapshot, city.name, s, t / 1000, state)
        val (toSend, newState) = AlertRules.decide(events, s, t, state, snapshot.warnings.map { it.id }.toSet())
        if (toSend.isNotEmpty() && !publisher.hasNotificationPermission()) return emptyList()
        val published = toSend.filter { publisher.publish(AlertRules.notificationOf(it)) }
        if (published.size == toSend.size) {
            save(newState)
        } else {
            // Nieopublikowane nie są oznaczane jako wysłane — spróbujemy przy następnym cyklu.
            val failed = toSend - published.toSet()
            val failedKeys = failed.map { it.dedupKey }.toSet()
            // Review 🟠5: dla nieopublikowanych ostrzeżeń IMGW przywracamy poprzedni stopień — inaczej nigdy nie wrócą.
            val levels = newState.warningLevels.toMutableMap()
            failed.mapNotNull { it.warningId }.forEach { id ->
                state.warningLevels[id]?.let { levels[id] = it } ?: levels.remove(id)
            }
            save(newState.copy(sent = newState.sent - failedKeys, warningLevels = levels))
        }
        return published
    }
}

/** Miasto alertów: wybrane w ustawieniach albo aktywne (bez lokalizacji w tle — spec). */
suspend fun alertCity(settings: SettingsRepository, cities: CityRepository): SavedCity? {
    val all = listOfNotNull(cities.currentLocationCity.first()) + cities.savedCities.first()
    val chosen = settings.settings.first().alertCityId
    return all.firstOrNull { it.id == chosen } ?: cities.activeCity()
}

/** Poranny skrót (zad. 5.2): czysta treść i czas następnego uruchomienia. */
object MorningBrief {
    const val NOTIFICATION_ID = 4_600
    private const val STRONG_GUST_KMH = 50.0

    fun build(snapshot: WeatherSnapshot, cityName: String, nowEpochMillis: Long): WeatherNotification {
        val zone = WeatherFormat.ZONE
        val today: LocalDate = Instant.ofEpochMilli(nowEpochMillis).atZone(zone).toLocalDate()
        val day = snapshot.daily.firstOrNull { it.dateIso == today.toString() } ?: snapshot.daily.firstOrNull()
        val hours = snapshot.hourly.filter { Instant.ofEpochSecond(it.epochSeconds).atZone(zone).toLocalDate() == today }
        val title = if (day != null) {
            "Dzień dobry — $cityName: ${WeatherFormat.temperature(day.minTempC)} … ${WeatherFormat.temperature(day.maxTempC)}"
        } else {
            "Dzień dobry — $cityName"
        }
        val lines = buildList {
            day?.let { add(it.weatherCode.polishDescription) }
            hours.mapNotNull { it.apparentTemperatureC }.minOrNull()?.let { add("Odczuwalna do ${WeatherFormat.temperature(it)}") }
            val rain = hours.sumOf { it.precipitationMm }
            val prob = hours.mapNotNull { it.precipitationProbabilityPercent }.maxOrNull()
            if (rain >= 0.1) {
                val wet = hours.filter { it.precipitationMm >= 0.1 }
                add("Opad ${WeatherFormat.precipitation(rain)} (${WeatherFormat.hour(wet.first().epochSeconds)}–${WeatherFormat.hour(wet.last().epochSeconds)})")
            } else if (prob != null) {
                add("Bez opadów (szansa do $prob%)")
            }
            hours.mapNotNull { it.windGustKmh }.maxOrNull()?.takeIf { it >= STRONG_GUST_KMH }?.let { add("Silny wiatr: porywy do ${it.toInt()} km/h") }
            snapshot.warnings.filter { it.validToEpochSeconds * 1000 > nowEpochMillis }.forEach {
                add("⚠ ${it.eventName} (${it.severity.level}. st.) do ${WeatherFormat.dateTime(it.validToEpochSeconds * 1000)}")
            }
        }
        return WeatherNotification(
            id = NOTIFICATION_ID,
            channel = NotificationChannelId.MORNING_BRIEF,
            title = title,
            body = lines.take(2).joinToString(" · "),
            expandedBody = lines.joinToString("\n"),
            iconCategory = day?.weatherCode?.category,
            iconIsDay = true,
        )
    }

    /** Najbliższe wystąpienie godziny [hour]:[minute] (dziś, jeśli jeszcze nie minęła, inaczej jutro). */
    fun nextTriggerEpochMillis(nowEpochMillis: Long, hour: Int, minute: Int): Long {
        val now: ZonedDateTime = Instant.ofEpochMilli(nowEpochMillis).atZone(WeatherFormat.ZONE)
        var next = now.withHour(hour.coerceIn(0, 23)).withMinute(minute.coerceIn(0, 59)).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli()
    }
}
