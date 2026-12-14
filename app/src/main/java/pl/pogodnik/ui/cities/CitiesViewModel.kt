package pl.pogodnik.ui.cities

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.pogodnik.data.location.CitySearchService
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.repository.AppDependencies
import pl.pogodnik.domain.repository.CurrentLocationOutcome

data class CitiesUiState(
    val query: String = "",
    val results: List<PlaceSearchResult> = emptyList(),
    val searching: Boolean = false,
    val message: String? = null,
    val savedCities: List<SavedCity> = emptyList(),
    val currentLocation: SavedCity? = null,
    val locating: Boolean = false,
    val locationProblem: CurrentLocationOutcome? = null,
)

/**
 * Wyszukiwarka z debounce 400 ms (tylko Open-Meteo podczas pisania), zatwierdzenie (kod pocztowy → Nominatim),
 * zarządzanie listą do 10 miast i „Moją lokalizacją”.
 */
@OptIn(FlowPreview::class)
class CitiesViewModel(private val deps: AppDependencies) : ViewModel() {

    private val local = MutableStateFlow(CitiesUiState())
    private var searchJob: Job? = null

    val state: StateFlow<CitiesUiState> = combine(
        local,
        deps.cityRepository.savedCities,
        deps.cityRepository.currentLocationCity,
    ) { l, saved, current -> l.copy(savedCities = saved, currentLocation = current) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CitiesUiState())

    fun onQueryChange(query: String) {
        local.update { it.copy(query = query, message = null) }
        searchJob?.cancel()
        if (query.trim().length < CitySearchService.MIN_QUERY_LENGTH) {
            local.update { it.copy(results = emptyList(), searching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(400)
            runSearch { deps.cityLookup.searchAsYouType(query) }
        }
    }

    fun onSubmit() {
        val query = local.value.query
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            runSearch { deps.cityLookup.searchSubmitted(query) }
            if (local.value.results.isEmpty() && local.value.message == null) {
                local.update { it.copy(message = "Nie znaleziono miejscowości „${query.trim()}”") }
            }
        }
    }

    private suspend fun runSearch(block: suspend () -> List<PlaceSearchResult>) {
        local.update { it.copy(searching = true) }
        val result = runCatching { block() }
        local.update {
            it.copy(
                searching = false,
                results = result.getOrDefault(emptyList()),
                message = if (result.isFailure) "Wyszukiwanie niedostępne — sprawdź połączenie" else null,
            )
        }
    }

    fun add(result: PlaceSearchResult, onAdded: () -> Unit) {
        viewModelScope.launch {
            val city = deps.cityLookup.toSavedCity(result)
            when (val outcome = deps.cityRepository.addCity(city)) {
                AddCityResult.Added -> {
                    deps.cityRepository.setActiveCity(city.id)
                    local.update { CitiesUiState() }
                    onAdded()
                }
                AddCityResult.AlreadyExists -> {
                    deps.cityRepository.setActiveCity(city.id)
                    onAdded()
                }
                is AddCityResult.LimitReached -> local.update {
                    it.copy(message = "Możesz zapisać maksymalnie ${outcome.maxCities} miast. Usuń jedno z listy, aby dodać nowe.")
                }
            }
        }
    }

    fun remove(cityId: String) {
        viewModelScope.launch { deps.cityRepository.removeCity(cityId) }
    }

    fun move(cityId: String, delta: Int) {
        val ids = state.value.savedCities.map { it.id }.toMutableList()
        val from = ids.indexOf(cityId)
        val to = (from + delta).coerceIn(0, ids.lastIndex)
        if (from < 0 || from == to) return
        ids.add(to, ids.removeAt(from))
        viewModelScope.launch { deps.cityRepository.reorderCities(ids) }
    }

    fun useCurrentLocation(onFound: () -> Unit) {
        viewModelScope.launch {
            local.update { it.copy(locating = true, locationProblem = null) }
            when (val outcome = deps.cityLookup.currentLocationCity()) {
                is CurrentLocationOutcome.Found -> {
                    deps.cityRepository.updateCurrentLocation(outcome.city)
                    deps.cityRepository.setActiveCity(outcome.city.id)
                    local.update { it.copy(locating = false) }
                    onFound()
                }
                else -> local.update { it.copy(locating = false, locationProblem = outcome) }
            }
        }
    }
}
