package pl.pogodnik.ui.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.HomeCard
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.repository.AppDependencies

enum class Screen { HOME, CITIES, MAP, ROUTE, SETTINGS, STUDIO, CITY_BACKGROUNDS, ABOUT }

data class HomeUiState(
    val loaded: Boolean = false,
    val cities: List<SavedCity> = emptyList(),
    val activeCity: SavedCity? = null,
    val snapshot: WeatherSnapshot? = null,
    val isRefreshing: Boolean = false,
    val refreshError: String? = null,
    val settings: AppSettings = AppSettings(),
    val screen: Screen = Screen.HOME,
    val expandedDays: Set<String> = emptySet(),
    /** Tryb edycji kafelków (przytrzymanie kafelka). */
    val editing: Boolean = false,
    /** Licznik zmian lokalnych teł miast — wymusza ponowne odczytanie pliku po wygenerowaniu/imporcie. */
    val backgroundRevision: Long = 0L,
)

/**
 * Stan ekranu głównego. Przetrwa zmianę konfiguracji (składanie/rozkładanie Folda) jak każdy ViewModel,
 * a ekran i rozwinięte dni trafiają do [SavedStateHandle], więc przetrwają też śmierć procesu.
 * Odświeżenie jest „cache first” — repozytorium nie dotyka sieci, gdy migawka jest świeża.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val deps: AppDependencies,
    private val saved: SavedStateHandle,
) : ViewModel() {

    private val refreshState = MutableStateFlow(RefreshState())
    private var refreshJob: Job? = null

    private val citiesFlow = combine(
        deps.cityRepository.currentLocationCity,
        deps.cityRepository.savedCities,
        deps.cityRepository.activeCityId,
    ) { current, savedCities, activeId ->
        val all = listOfNotNull(current) + savedCities
        all to (all.firstOrNull { it.id == activeId } ?: all.firstOrNull())
    }.distinctUntilChanged()

    private val snapshotFlow = citiesFlow
        .map { it.second?.id }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else deps.weatherRepository.observeWeather(id) }

    private val navAndRevFlow = combine(
        saved.getStateFlow(KEY_SCREEN, Screen.HOME.name),
        saved.getStateFlow(KEY_EXPANDED, emptyList<String>()),
        saved.getStateFlow(KEY_EDITING, false),
        deps.cityBackgroundStore?.revision ?: flowOf(0L),
    ) { s, e, edit, rev -> NavAndRevision(s, e, edit, rev) }

    val state: StateFlow<HomeUiState> = combine(
        citiesFlow,
        snapshotFlow,
        deps.settingsRepository.settings,
        refreshState,
        navAndRevFlow,
    ) { (cities, active), snapshot, settings, refresh, nav ->
        HomeUiState(
            loaded = true,
            cities = cities,
            activeCity = active,
            snapshot = snapshot?.takeIf { it.cityId == active?.id },
            isRefreshing = refresh.running,
            refreshError = refresh.error,
            settings = settings,
            screen = runCatching { Screen.valueOf(nav.screen) }.getOrDefault(Screen.HOME),
            expandedDays = nav.expanded.toSet(),
            editing = nav.editing,
            backgroundRevision = nav.backgroundRevision,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        // Każda zmiana aktywnego miasta → odświeżenie „cache first” (bez sieci, jeśli migawka jest świeża)
        // oraz natychmiastowe przerysowanie widżetów (w tym przełączenie tła miasta).
        viewModelScope.launch {
            citiesFlow.map { it.second }.distinctUntilChanged { a, b -> a?.id == b?.id && a?.location == b?.location }
                .collect { city ->
                    if (city != null) {
                        runCatching { deps.widgetUpdater.updateAllWidgets() }
                        refresh(city, force = false)
                    }
                }
        }
        // Review 🔴2: zmiana modelu od razu przelicza migawkę — repozytorium robi to z zapisanych
        // serii bez sieci; refresh() po sukcesie przerysowuje też widżety.
        viewModelScope.launch {
            deps.settingsRepository.settings
                .map { it.preferredModel }
                .distinctUntilChanged()
                .drop(1)
                .collect { citiesFlow.first().second?.let { city -> refresh(city, force = false) } }
        }
        // Zmiana motywu/stylu ikon/jednostki wiatru albo włączenie karty blokady od razu przerysowuje widżety i kartę.
        viewModelScope.launch {
            deps.settingsRepository.settings
                .map { listOf(it.theme, it.iconPackStyle, it.grayscaleCharts, it.lockScreenCardEnabled, it.weatherBackground, it.backgroundStyle, it.windUnit) }
                .distinctUntilChanged()
                .collect { runCatching { deps.widgetUpdater.updateAllWidgets() } }
        }
        // Zmiana lokalnych teł miast (wygenerowanie, import ZIP, usunięcie) od razu odświeża widżety.
        deps.cityBackgroundStore?.let { store ->
            viewModelScope.launch {
                store.revision.drop(1).collect { runCatching { deps.widgetUpdater.updateAllWidgets() } }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val city = citiesFlow.first().second ?: return@launch
            refresh(city, force = true)
        }
    }

    private fun refresh(city: SavedCity, force: Boolean) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            refreshState.update { it.copy(running = true) }
            val result = deps.weatherRepository.refresh(city, force)
            refreshState.value = RefreshState(running = false, error = result.exceptionOrNull()?.let(::describe))
            if (result.isSuccess) runCatching { deps.widgetUpdater.updateAllWidgets() }
        }
    }

    fun selectCity(cityId: String) {
        viewModelScope.launch { deps.cityRepository.setActiveCity(cityId) }
    }

    fun nextCity() {
        val s = state.value
        if (s.cities.size < 2) return
        val index = s.cities.indexOfFirst { it.id == s.activeCity?.id }
        selectCity(s.cities[(index + 1) % s.cities.size].id)
    }

    fun toggleDay(dateIso: String) {
        val current = saved.get<List<String>>(KEY_EXPANDED).orEmpty()
        saved[KEY_EXPANDED] = if (dateIso in current) current - dateIso else current + dateIso
    }

    fun navigate(screen: Screen) {
        saved[KEY_SCREEN] = screen.name
    }

    fun setEditing(editing: Boolean) {
        saved[KEY_EDITING] = editing
    }

    /** Kolejność widocznych kafelków po upuszczeniu przeciąganego kafelka. */
    fun reorderCards(visible: List<HomeCard>) = updateSettings { Dashboard.withVisibleOrder(it, visible) }

    fun resizeCard(card: HomeCard, dw: Int, dh: Int, columns: Int) = updateSettings { s ->
        s.copy(cardLayouts = s.cardLayouts + (card to Dashboard.resize(Dashboard.layoutOf(s, card), card, dw, dh, columns)))
    }

    fun setCardHidden(card: HomeCard, hidden: Boolean) = updateSettings { s ->
        s.copy(hiddenCards = if (hidden) s.hiddenCards + card else s.hiddenCards - card)
    }

    fun resetCards() = updateSettings(Dashboard::reset)

    /** @return `true`, jeśli cofnięcie zostało obsłużone (koniec edycji kafelków lub powrót do ekranu głównego). */
    fun back(): Boolean {
        if (state.value.editing) {
            setEditing(false)
            return true
        }
        if (state.value.screen == Screen.HOME) return false
        if (state.value.screen == Screen.CITY_BACKGROUNDS) {
            navigate(Screen.SETTINGS)
            return true
        }
        navigate(Screen.HOME)
        return true
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { deps.settingsRepository.updateSettings(transform) }
    }

    private fun describe(error: Throwable): String = when (error) {
        is java.net.UnknownHostException, is java.net.ConnectException -> "Brak połączenia z internetem"
        is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "Serwer pogody nie odpowiada"
        is pl.pogodnik.data.net.HttpStatusException -> "Błąd serwera pogody (HTTP ${error.code})"
        else -> "Nie udało się odświeżyć prognozy"
    }

    private data class RefreshState(val running: Boolean = false, val error: String? = null)
    private data class NavAndRevision(
        val screen: String,
        val expanded: List<String>,
        val editing: Boolean,
        val backgroundRevision: Long,
    )

    private companion object {
        const val KEY_SCREEN = "screen"
        const val KEY_EXPANDED = "expanded_days"
        const val KEY_EDITING = "editing_cards"
    }
}
