package pl.pogodnik.notify

import kotlinx.coroutines.flow.first
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.domain.notify.NotificationPublisher
import pl.pogodnik.domain.notify.WeatherNotification
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.repository.SettingsRepository
import pl.pogodnik.domain.repository.WeatherRepository
import pl.pogodnik.widget.WidgetModelMapper
import pl.pogodnik.domain.repository.activeCity

/**
 * Karta pogody na ekranie blokady (zad. 4.3). One UI 9 nie hostuje widżetów firm trzecich na blokadzie (Spike 1.3),
 * więc jedynym mechanizmem jest ciche powiadomienie `VISIBILITY_PUBLIC` na kanale [NotificationChannelId.LOCK_SCREEN_CARD].
 * Treść powstaje z tego samego modelu co widżety ([WidgetModelMapper]).
 */
object LockScreenCardBuilder {
    const val NOTIFICATION_ID = 4_301
    private const val HOURS_IN_CARD = 6
    private const val DAYS_IN_CARD = 3

    fun build(snapshot: WeatherSnapshot, nowEpochMillis: Long): WeatherNotification {
        val m = WidgetModelMapper.map(snapshot, nowEpochMillis)
        val title = "${m.cityName} · ${m.temperature}C, ${m.condition}"
        val body = listOf(m.minMax.replace(" / ", " … "), m.feelsLike, m.warning).filter { !it.isNullOrBlank() }.joinToString(" · ")
        val hours = m.hours.take(HOURS_IN_CARD).joinToString("  ") { "${it.label} ${it.temperature}" }
        val days = m.days.drop(1).take(DAYS_IN_CARD).joinToString("  ") { "${it.label} ${it.min}…${it.max}" }
        val expanded = listOfNotNull(
            m.warning,
            "${m.feelsLike.replaceFirstChar { it.uppercase() }} · dziś ${m.minMax.replace(" / ", " … ")}",
            hours.takeIf { it.isNotBlank() },
            days.takeIf { it.isNotBlank() },
            if (m.isStale) "Dane z ${m.updatedAt} — brak świeższej prognozy" else "Aktualizacja ${m.updatedAt}",
        ).joinToString("\n")
        return WeatherNotification(
            id = NOTIFICATION_ID,
            channel = NotificationChannelId.LOCK_SCREEN_CARD,
            title = title,
            body = body,
            expandedBody = expanded,
            publicVisibility = true,
            silent = true,
            onlyAlertOnce = true,
            ongoing = true,
            iconCategory = m.category,
            iconIsDay = m.isDay,
            whenEpochMillis = snapshot.fetchedAtEpochMillis,
        )
    }
}

/**
 * Publikuje lub usuwa kartę zależnie od ustawienia. Wywoływany po każdym odświeżeniu (aplikacja, widżety, praca w tle),
 * więc karta odsunięta gestem wraca przy kolejnym cyklu — bez Foreground Service.
 */
class LockScreenCardNotifier(
    private val settings: SettingsRepository,
    private val cities: CityRepository,
    private val weather: WeatherRepository,
    private val publisher: NotificationPublisher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** @return `true`, jeśli karta jest teraz opublikowana. */
    suspend fun sync(): Boolean {
        if (!settings.settings.first().lockScreenCardEnabled) {
            publisher.cancel(LockScreenCardBuilder.NOTIFICATION_ID)
            return false
        }
        val snapshot = cities.activeCity()?.let { weather.getCached(it.id) }
        if (snapshot == null) {
            publisher.cancel(LockScreenCardBuilder.NOTIFICATION_ID)
            return false
        }
        return publisher.publish(LockScreenCardBuilder.build(snapshot, now()))
    }
}
