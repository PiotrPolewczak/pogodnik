package pl.pogodnik.ui.route

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.pogodnik.data.route.RouteBreak
import pl.pogodnik.data.route.RoutePlanResult
import pl.pogodnik.data.route.RouteService
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.ui.format.WeatherFormat

/** Wybór wyjazdu: dzień (0 = dziś … 6) i godzina; `now = true` — wyjazd teraz. */
data class Departure(val now: Boolean = true, val dayOffset: Int = 0, val hour: Int = 7, val minute: Int = 0) {
    fun epochSeconds(nowEpochMillis: Long): Long {
        if (now) return nowEpochMillis / 1000
        val date: LocalDate = Instant.ofEpochMilli(nowEpochMillis).atZone(WeatherFormat.ZONE).toLocalDate().plusDays(dayOffset.toLong())
        return date.atTime(hour, minute).atZone(WeatherFormat.ZONE).toEpochSecond()
    }
}

data class RouteUiState(
    val input: String = "",
    val departure: Departure = Departure(),
    val breaks: List<RouteBreak> = emptyList(),
    val loading: Boolean = false,
    val result: RoutePlanResult? = null,
    val message: String? = null,
)

class RouteViewModel(
    private val service: RouteService,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow(RouteUiState())
    val state: StateFlow<RouteUiState> = _state.asStateFlow()
    private val choices = mutableMapOf<Int, PlaceSearchResult>()
    private var job: Job? = null

    /** Tekst z „Udostępnij” w Google Maps — od razu wyznaczamy trasę. */
    fun onShared(text: String) {
        setInput(text)
        plan()
    }

    fun setInput(text: String) {
        choices.clear()
        _state.update { it.copy(input = text, result = null, message = null) }
    }

    fun setDeparture(departure: Departure) = _state.update { it.copy(departure = departure) }

    fun addBreak(afterHours: Int, minutes: Int) = _state.update { s ->
        s.copy(breaks = (s.breaks + RouteBreak(afterHours * 60, minutes)).sortedBy { it.afterDrivingMinutes })
    }

    fun removeBreak(item: RouteBreak) = _state.update { it.copy(breaks = it.breaks - item) }

    fun choose(stopIndex: Int, place: PlaceSearchResult) {
        choices[stopIndex] = place
        plan()
    }

    fun dismissAmbiguity() = _state.update { it.copy(result = null) }

    fun plan() {
        job?.cancel()
        job = viewModelScope.launch {
            val s = _state.value
            _state.update { it.copy(loading = true, message = null) }
            // Rozwinięcie skróconego linku wymaga sieci — jej brak to inny błąd niż „to nie jest trasa”.
            val stops = runCatching { service.stopsFrom(s.input) }
            val result = stops.fold(
                onSuccess = { list ->
                    if (list == null) {
                        RoutePlanResult.Failure(RoutePlanResult.Reason.NOT_A_ROUTE)
                    } else {
                        service.plan(list, s.departure.epochSeconds(now()), s.breaks, choices.toMap())
                    }
                },
                onFailure = { RoutePlanResult.Failure(RoutePlanResult.Reason.ROUTING_UNAVAILABLE, it.message) },
            )
            _state.update { it.copy(loading = false, result = result) }
        }
    }
}
