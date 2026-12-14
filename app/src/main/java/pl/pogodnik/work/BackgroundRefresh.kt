package pl.pogodnik.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import pl.pogodnik.PogodnikApplication
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.repository.SettingsRepository
import pl.pogodnik.domain.repository.WeatherRepository
import pl.pogodnik.domain.widget.WidgetUpdater
import pl.pogodnik.domain.repository.activeCity

/**
 * Jeden cykl odświeżania w tle (zad. 5.1), bez zależności od WorkManagera — testowany jednostkowo.
 * Odświeża aktywne miasto i miasto alertów („cache first”), przerysowuje widżety i kartę blokady ([WidgetUpdater])
 * oraz zapisuje diagnostykę: próbę, pominięte cykle (luki dłuższe niż interwał — typowe dla Deep Sleep w One UI),
 * sukces albo błąd.
 */
class BackgroundRefresher(
    private val settings: SettingsRepository,
    private val cities: CityRepository,
    private val weather: WeatherRepository,
    private val surfaces: WidgetUpdater,
    private val alerts: pl.pogodnik.notify.AlertNotifier? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** @return `true`, jeśli wszystkie odświeżenia się udały (albo nie było czego odświeżać). */
    suspend fun run(): Boolean {
        val s = settings.settings.first()
        val diagnostics = settings.diagnostics.first()
        val t = now()
        val missed = diagnostics.lastAttemptEpochMillis?.let { missedRuns(t - it, s.refreshIntervalMinutes) } ?: 0
        settings.recordBackgroundAttempt(t, missed)

        val all = listOfNotNull(cities.currentLocationCity.first()) + cities.savedCities.first()
        val targets = listOfNotNull(cities.activeCity(), all.firstOrNull { it.id == s.alertCityId }).distinctBy { it.id }
        val failure = targets.map { weather.refresh(it, force = false) }.firstNotNullOfOrNull { it.exceptionOrNull() }
        runCatching { surfaces.updateAllWidgets() }
        // Zad. 5.2: alerty dla miasta alertów (wybrane albo aktywne) — także z cache, gdy sieć zawiodła.
        alerts?.let { notifier ->
            runCatching {
                pl.pogodnik.notify.alertCity(settings, cities)?.let { city ->
                    weather.getCached(city.id)?.let { notifier.check(city, it) }
                }
            }
        }

        if (failure == null) {
            settings.recordBackgroundRefreshSuccess(now())
        } else {
            settings.recordBackgroundRefreshFailure(now(), describe(failure))
        }
        return failure == null
    }

    companion object {
        /** Liczba cykli, które nie wystartowały: luka 2,1 × interwał → 1 pominięty; do 2 × interwał → 0 (tolerancja WorkManagera). */
        fun missedRuns(gapMillis: Long, intervalMinutes: Int): Int {
            // Review 🟡17: luka > 3 dni to raczej przywrócona kopia zapasowa / nowa instalacja niż Deep Sleep.
            if (gapMillis > 3 * 24 * 3_600_000L) return 0
            val interval = intervalMinutes.coerceAtLeast(15) * 60_000L
            return (gapMillis / interval - 1).toInt().coerceAtLeast(0)
        }

        fun describe(error: Throwable): String = when (error) {
            is java.net.UnknownHostException, is java.net.ConnectException -> "Brak połączenia z internetem"
            is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "Serwer pogody nie odpowiada"
            is pl.pogodnik.data.net.HttpStatusException -> "Błąd serwera pogody (HTTP ${error.code})"
            else -> error.javaClass.simpleName + (error.message?.let { ": $it" } ?: "")
        }
    }
}

/** Okresowe zadanie WorkManagera z warunkiem sieci; przy błędzie ponawia (backoff WorkManagera). */
class WeatherRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as? PogodnikApplication)?.container ?: return Result.failure()
        val ok = container.backgroundRefresher.run()
        return if (ok || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
    }

    private companion object {
        const val MAX_RETRIES = 2
    }
}

object RefreshScheduler {
    const val WORK_NAME = "weather-refresh"

    private const val PREFS = "refresh_scheduler"
    private const val KEY_INTERVAL = "scheduled_interval_minutes"

    /**
     * Planuje cykl przy starcie aplikacji. Ponowne zgłoszenie z `UPDATE` przy każdym starcie procesu przesuwało termin
     * o pełny interwał (sprawdzone na Foldzie: po kliknięciu ⟳ w widżecie następny cykl za 60 min) — przy częstym
     * otwieraniu aplikacji odświeżanie w tle mogło się nie wykonać wcale. Dlatego `KEEP`, a `UPDATE` tylko po zmianie interwału.
     */
    fun schedule(context: Context, intervalMinutes: Int) {
        val minutes = intervalMinutes.coerceAtLeast(15)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val changed = prefs.getInt(KEY_INTERVAL, -1) != minutes
        val request = PeriodicWorkRequestBuilder<WeatherRefreshWorker>(minutes.toLong(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME, if (changed) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP, request,
        )
        if (changed) prefs.edit().putInt(KEY_INTERVAL, minutes).apply()
    }
}
