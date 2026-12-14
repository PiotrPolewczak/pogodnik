package pl.pogodnik.widget

import pl.pogodnik.domain.repository.activeCity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.pogodnik.MainActivity
import pl.pogodnik.PogodnikApplication
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.repository.AppDependencies
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.widget.WidgetUpdater
import pl.pogodnik.ui.theme.isDarkTheme


private val PROVIDERS: Map<WidgetKind, Class<out WeatherWidgetProvider>> = mapOf(
    WidgetKind.SMALL to SmallWeatherWidget::class.java,
    WidgetKind.WIDE to WideWeatherWidget::class.java,
    WidgetKind.MEDIUM to MediumWeatherWidget::class.java,
    WidgetKind.LARGE to LargeWeatherWidget::class.java,
)

/** Implementacja [WidgetUpdater]: renderuje wszystkie aktywne instancje z migawki w cache (bez sieci). */
class AppWidgetUpdater(
    private val context: Context,
    private val deps: () -> AppDependencies,
) : WidgetUpdater {

    override suspend fun updateAllWidgets() {
        val manager = AppWidgetManager.getInstance(context)
        PROVIDERS.forEach { (kind, cls) ->
            val ids = manager.getAppWidgetIds(ComponentName(context, cls))
            if (ids.isNotEmpty()) update(kind, ids)
        }
        StudioRenderer.updateAll(context)
    }

    override suspend fun updateWidgetsForCity(cityId: String) = updateAllWidgets()

    suspend fun update(kind: WidgetKind, ids: IntArray) {
        val d = deps()
        val settings = d.settingsRepository.settings.first()
        val city = d.cityRepository.activeCity()
        val snapshot = city?.let { d.weatherRepository.getCached(it.id) }
        val model = snapshot?.let { WidgetModelMapper.map(it, System.currentTimeMillis(), windUnit = settings.windUnit) }
        val look = WidgetLook(
            dark = isDarkTheme(settings.theme),
            iconStyle = settings.iconPackStyle,
            grayscale = settings.grayscaleCharts,
            weatherBackground = settings.weatherBackground,
            backgroundStyle = settings.backgroundStyle,
            cityId = city?.let(pl.pogodnik.data.backgrounds.CityBackgroundStore::storageKey),
        )
        val manager = AppWidgetManager.getInstance(context)
        ids.forEach { id ->
            manager.updateAppWidget(
                id,
                WeatherWidgetRenderer.build(
                    context = context,
                    kind = kind,
                    model = model,
                    look = look,
                    intents = intents(kind, id),
                    resolver = d.backgroundResolver,
                ),
            )
        }
    }

    private fun intents(kind: WidgetKind, id: Int): WidgetIntents {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            flags,
        )
        fun broadcast(action: String, slot: Int) = PendingIntent.getBroadcast(
            context, id * 2 + slot,
            Intent(context, PROVIDERS.getValue(kind)).setAction(action).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            flags,
        )
        return WidgetIntents(open, broadcast(ACTION_REFRESH, 0), broadcast(ACTION_NEXT_CITY, 1))
    }

    companion object {
        const val ACTION_REFRESH = "pl.pogodnik.widget.ACTION_REFRESH"
        const val ACTION_NEXT_CITY = "pl.pogodnik.widget.ACTION_NEXT_CITY"
    }
}

/**
 * Wspólny provider: aktualizacja z cache natychmiast, potem odświeżenie „cache first” w tle
 * (do czasu `WeatherRefreshWorker` z zad. 5.1 to `updatePeriodMillis` = 30 min wyzwala okresowe pobranie).
 */
/**
 * Wszystko, co pokazuje prognozę poza aplikacją: widżety ekranu startowego i karta ekranu blokady.
 * Jeden punkt wywołania po odświeżeniu, więc karta odsunięta gestem wraca przy kolejnym cyklu.
 */
class ForecastSurfaces(
    private val widgets: AppWidgetUpdater,
    private val lockScreenCard: pl.pogodnik.notify.LockScreenCardNotifier,
) : WidgetUpdater {
    override suspend fun updateAllWidgets() {
        widgets.updateAllWidgets()
        runCatching { lockScreenCard.sync() }
    }

    override suspend fun updateWidgetsForCity(cityId: String) = updateAllWidgets()

    suspend fun update(kind: WidgetKind, ids: IntArray) = widgets.update(kind, ids)
}

abstract class WeatherWidgetProvider(private val kind: WidgetKind) : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        runAsync(context) { container ->
            container.widgetUpdater.update(kind, appWidgetIds)
            refresh(container, force = false)
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        runAsync(context) { container -> container.widgetUpdater.update(kind, intArrayOf(appWidgetId)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            AppWidgetUpdater.ACTION_REFRESH -> runAsync(context) { refresh(it, force = true) }
            AppWidgetUpdater.ACTION_NEXT_CITY -> runAsync(context) { container ->
                val repo = container.cityRepository
                val all = listOfNotNull(repo.currentLocationCity.first()) + repo.savedCities.first()
                if (all.size > 1) {
                    val current = repo.activeCity()
                    val next = all[(all.indexOfFirst { it.id == current?.id } + 1) % all.size]
                    repo.setActiveCity(next.id)
                    container.widgetUpdater.updateAllWidgets()
                    refresh(container, force = false)
                }
            }
        }
    }

    private suspend fun refresh(container: pl.pogodnik.di.AppContainer, force: Boolean) {
        val city = container.cityRepository.activeCity() ?: return
        withTimeoutOrNull(REFRESH_TIMEOUT_MILLIS) { container.weatherRepository.refresh(city, force) }
        container.widgetUpdater.updateAllWidgets()
    }

    private fun runAsync(context: Context, block: suspend (pl.pogodnik.di.AppContainer) -> Unit) {
        val container = (context.applicationContext as? PogodnikApplication)?.container ?: return
        val pending = goAsync()
        scope.launch {
            try {
                block(container)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        /** `goAsync` daje ok. 10 s — zostawiamy zapas. */
        const val REFRESH_TIMEOUT_MILLIS = 8_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

class SmallWeatherWidget : WeatherWidgetProvider(WidgetKind.SMALL)
class WideWeatherWidget : WeatherWidgetProvider(WidgetKind.WIDE)
class MediumWeatherWidget : WeatherWidgetProvider(WidgetKind.MEDIUM)
class LargeWeatherWidget : WeatherWidgetProvider(WidgetKind.LARGE)
