package pl.pogodnik

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import pl.pogodnik.work.RefreshScheduler
import pl.pogodnik.di.AppContainer
import pl.pogodnik.domain.repository.AppDependencies

class PogodnikApplication : Application(), DependencyProvider {
    lateinit var container: AppContainer
        private set

    override val dependencies: AppDependencies get() = container

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
        container.notificationChannels.ensureChannelsCreated()
        // Zad. 5.1: cykl odświeżania w tle; zmiana interwału w ustawieniach przeplanowuje zadanie.
        appScope.launch {
            container.settingsRepository.settings
                .map { it.refreshIntervalMinutes }
                .distinctUntilChanged()
                .collect { RefreshScheduler.schedule(this@PogodnikApplication, it) }
        }
        // Zad. 5.2: poranny skrót — włączenie, godzina lub tryb dokładny przeplanowują uruchomienie.
        appScope.launch {
            container.settingsRepository.settings
                .distinctUntilChanged { a, b ->
                    a.morningBriefEnabled == b.morningBriefEnabled && a.morningBriefHour == b.morningBriefHour &&
                        a.morningBriefMinute == b.morningBriefMinute && a.morningBriefExactAlarm == b.morningBriefExactAlarm
                }
                .collect { pl.pogodnik.work.MorningBriefScheduler.onSettings(this@PogodnikApplication, it) }
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
