package pl.pogodnik

import android.graphics.Color
import android.os.Bundle
import pl.pogodnik.widget.WidgetModelMapper
import pl.pogodnik.widget.StudioRenderer
import pl.pogodnik.ui.studio.StudioViewModel
import pl.pogodnik.ui.studio.StudioScreen
import pl.pogodnik.ui.route.RouteViewModel
import pl.pogodnik.ui.route.RouteScreen
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.repository.AppDependencies
import pl.pogodnik.ui.about.AboutScreen
import pl.pogodnik.ui.cities.CitiesScreen
import pl.pogodnik.ui.cities.CitiesViewModel
import pl.pogodnik.ui.home.HomeActions
import pl.pogodnik.ui.home.HomeScreen
import pl.pogodnik.ui.home.HomeViewModel
import pl.pogodnik.ui.home.Screen
import pl.pogodnik.ui.map.MapScreen
import pl.pogodnik.ui.settings.SettingsScreen
import pl.pogodnik.ui.theme.PogodaTheme
import pl.pogodnik.ui.theme.isDarkTheme

/** Aplikacja (lub testowa aplikacja Robolectric) dostarcza zależności UI. */
interface DependencyProvider {
    val dependencies: AppDependencies
}

class MainActivity : ComponentActivity() {
    /** Tekst z „Udostępnij” (np. link trasy z Google Maps) — trafia na ekran trasy (zad. 8.2). */
    private var shared by mutableStateOf<SharedText?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val deps = (application as DependencyProvider).dependencies
        if (savedInstanceState == null) shared = sharedTextOf(intent)
        setContent { PogodaApp(deps, shared, onSharedConsumed = { shared = null }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedTextOf(intent)?.let { shared = it }
    }

    private fun sharedTextOf(intent: Intent?): SharedText? =
        intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
            ?.let { SharedText(it, System.nanoTime()) }
}

/** Udostępniony tekst; [id] odróżnia dwa kolejne udostępnienia tego samego linku. */
data class SharedText(val text: String, val id: Long)

@Composable
fun PogodaApp(deps: AppDependencies, shared: SharedText? = null, onSharedConsumed: () -> Unit = {}) {
    val home: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(deps, createSavedStateHandle()) } })
    val state by home.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val activity = LocalActivity.current as? ComponentActivity

    LaunchedEffect(settings.theme) {
        val dark = isDarkTheme(settings.theme)
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        activity?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    PogodaTheme(settings.theme, settings.iconPackStyle, settings.grayscaleCharts, settings.readableMode) {
        BackHandler(enabled = state.screen != Screen.HOME || state.editing) { home.back() }
        val routeService = deps.routeService
        val routeVm: RouteViewModel? = routeService?.let { svc -> viewModel(factory = viewModelFactory { initializer { RouteViewModel(svc) } }) }
        LaunchedEffect(shared) {
            if (shared != null && routeVm != null) {
                home.navigate(Screen.ROUTE)
                routeVm.onShared(shared.text)
                onSharedConsumed()
            }
        }
        when (state.screen) {
            Screen.HOME -> HomeScreen(
                state = state,
                actions = HomeActions(
                    onRefresh = home::refresh,
                    onSelectCity = home::selectCity,
                    onToggleDay = home::toggleDay,
                    onOpenCities = { home.navigate(Screen.CITIES) },
                    onOpenMap = { home.navigate(Screen.MAP) },
                    onOpenSettings = { home.navigate(Screen.SETTINGS) },
                    onOpenRoute = { home.navigate(Screen.ROUTE) },
                    onEditCards = home::setEditing,
                    onReorderCards = home::reorderCards,
                    onResizeCard = home::resizeCard,
                    onSetCardHidden = home::setCardHidden,
                    onResetCards = home::resetCards,
                ),
                backgroundResolver = deps.backgroundResolver,
            )
            Screen.CITIES -> {
                val citiesVm: CitiesViewModel = viewModel(factory = viewModelFactory { initializer { CitiesViewModel(deps) } })
                val citiesState by citiesVm.state.collectAsStateWithLifecycle()
                CitiesScreen(citiesState, citiesVm, onBack = { home.back() }, onDone = { home.navigate(Screen.HOME) })
            }
            Screen.MAP -> MapScreen(
                point = state.activeCity?.location ?: GeoPoint(52.0693, 19.4803), // środek Polski
                cityName = state.activeCity?.name ?: "Polska",
                onBack = { home.back() },
            )
            Screen.ROUTE -> if (routeVm != null) {
                val routeState by routeVm.state.collectAsStateWithLifecycle()
                RouteScreen(
                    routeState,
                    routeVm,
                    onBack = { home.back() },
                    routingAttribution = "Trasa: © openrouteservice by HeiGIT | Data from OpenStreetMap"
                        .takeIf { settings.routingProvider == pl.pogodnik.domain.model.RoutingProviderId.OPENROUTESERVICE },
                    onConfigureRouting = { home.navigate(Screen.SETTINGS) },
                )
            } else {
                LaunchedEffect(Unit) { home.navigate(Screen.HOME) }
            }
            Screen.SETTINGS -> SettingsScreen(
                settings = settings,
                diagnostics = deps.settingsRepository.diagnostics
                    .collectAsStateWithLifecycle(pl.pogodnik.domain.model.RefreshDiagnostics()).value,
                cities = state.cities,
                onUpdate = home::updateSettings,
                onOpenAbout = { home.navigate(Screen.ABOUT) },
                onOpenStudio = { home.navigate(Screen.STUDIO) },
                onOpenCityBackgrounds = { home.navigate(Screen.CITY_BACKGROUNDS) },
                settingsArchive = deps.settingsArchive,
                secretStore = deps.secretStore,
                onSettingsImported = { _ ->
                    home.refresh()
                    deps.widgetUpdater.updateAllWidgets()
                },
                onBack = { home.back() },
            )
            Screen.CITY_BACKGROUNDS -> {
                val store = deps.cityBackgroundStore
                if (store == null) {
                    LaunchedEffect(Unit) { home.navigate(Screen.SETTINGS) }
                } else {
                    pl.pogodnik.ui.background.CityBackgroundsScreen(
                        cities = state.cities,
                        activeCityId = state.activeCity?.id,
                        initialStyle = settings.backgroundStyle,
                        store = store,
                        secretStore = deps.secretStore,
                        kieAiClient = deps.kieAiClient,
                        archive = deps.cityBackgroundArchive,
                        weatherBackgroundEnabled = settings.weatherBackground,
                        activeBackgroundStyle = settings.backgroundStyle,
                        onActivateStyle = { cityId, style ->
                            home.updateSettings { it.copy(weatherBackground = true, backgroundStyle = style) }
                            if (state.activeCity?.id != cityId) home.selectCity(cityId)
                        },
                        onBackgroundsChanged = { store.notifyChanged() },
                        onBack = { home.navigate(Screen.SETTINGS) },
                    )
                }
            }
            Screen.STUDIO -> {
                val repo = deps.studioRepository
                if (repo == null) {
                    LaunchedEffect(Unit) { home.navigate(Screen.SETTINGS) }
                } else {
                    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
                    val studio: StudioViewModel = viewModel(factory = viewModelFactory {
                        initializer { StudioViewModel(repo) { StudioRenderer.updateAll(context) } }
                    })
                    val configs by studio.configs.collectAsStateWithLifecycle()
                    val draft by studio.draft.collectAsStateWithLifecycle()
                    val model = state.snapshot?.let { WidgetModelMapper.map(it, System.currentTimeMillis(), windUnit = settings.windUnit) }
                    StudioScreen(
                        vm = studio,
                        configs = configs,
                        draft = draft,
                        previewModel = model,
                        iconStyle = settings.iconPackStyle,
                        onPin = { StudioRenderer.requestPin(context, it.id) },
                        backgroundStyle = settings.backgroundStyle,
                        cityId = state.activeCity?.let(pl.pogodnik.data.backgrounds.CityBackgroundStore::storageKey),
                        backgroundResolver = deps.backgroundResolver,
                        onBack = { home.navigate(Screen.SETTINGS) },
                    )
                }
            }
            Screen.ABOUT -> AboutScreen(
                onBack = { home.navigate(Screen.SETTINGS) },
                settings = settings,
                onUpdate = home::updateSettings,
                distribution = deps.distribution,
            )
        }
    }
}
