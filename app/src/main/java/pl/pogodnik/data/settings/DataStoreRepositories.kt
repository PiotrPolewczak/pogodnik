package pl.pogodnik.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.RefreshDiagnostics
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.repository.SettingsRepository

/*
 * Ustawienia i lista miast są przechowywane jako dokumenty JSON w DataStore Preferences.
 * Nowe pola modeli mają wartości domyślne, a nieznane klucze są ignorowane, więc
 * rozszerzanie `AppSettings` nie wymaga migracji.
 */

private fun <T> Preferences.decode(key: Preferences.Key<String>, serializer: KSerializer<T>): T? =
    this[key]?.let { runCatching { AppJson.decodeFromString(serializer, it) }.getOrNull() }

class DataStoreSettingsRepository(private val store: DataStore<Preferences>) : SettingsRepository {

    override val settings: Flow<AppSettings> =
        store.data.map { it.decode(SETTINGS, AppSettings.serializer()) ?: AppSettings() }.distinctUntilChanged()

    override val diagnostics: Flow<RefreshDiagnostics> =
        store.data.map { it.decode(DIAGNOSTICS, RefreshDiagnostics.serializer()) ?: RefreshDiagnostics() }
            .distinctUntilChanged()

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val current = prefs.decode(SETTINGS, AppSettings.serializer()) ?: AppSettings()
            prefs[SETTINGS] = AppJson.encodeToString(AppSettings.serializer(), transform(current))
        }
    }

    override suspend fun recordBackgroundRefreshSuccess(epochMillis: Long) = updateDiagnostics {
        it.copy(lastSuccessEpochMillis = epochMillis, lastErrorSummary = null)
    }

    override suspend fun recordBackgroundRefreshFailure(epochMillis: Long, reason: String) = updateDiagnostics {
        it.copy(
            lastFailureEpochMillis = epochMillis,
            missedOrFailedCount = it.missedOrFailedCount + 1,
            failedRuns = it.failedRuns + 1,
            lastErrorSummary = reason.take(200),
        )
    }

    override suspend fun recordBackgroundAttempt(epochMillis: Long, missedRuns: Int) = updateDiagnostics {
        it.copy(
            lastAttemptEpochMillis = epochMillis,
            missedRuns = it.missedRuns + missedRuns,
            missedOrFailedCount = it.missedOrFailedCount + missedRuns,
        )
    }

    private suspend fun updateDiagnostics(transform: (RefreshDiagnostics) -> RefreshDiagnostics) {
        store.edit { prefs ->
            val current = prefs.decode(DIAGNOSTICS, RefreshDiagnostics.serializer()) ?: RefreshDiagnostics()
            prefs[DIAGNOSTICS] = AppJson.encodeToString(RefreshDiagnostics.serializer(), transform(current))
        }
    }

    private companion object {
        val SETTINGS = SettingsArchive.SETTINGS_KEY
        val DIAGNOSTICS = stringPreferencesKey("refresh_diagnostics_json")
    }
}

@Serializable
internal data class CitiesState(
    val saved: List<SavedCity> = emptyList(),
    val currentLocation: SavedCity? = null,
    val activeCityId: String? = null,
)

/** „Moja lokalizacja” jest przechowywana osobno i nie wlicza się do limitu [AddCityResult.MAX_SAVED_CITIES]. */
class DataStoreCityRepository(private val store: DataStore<Preferences>) : CityRepository {

    private val state: Flow<CitiesState> =
        store.data.map { it.decode(CITIES, CitiesState.serializer()) ?: CitiesState() }.distinctUntilChanged()

    override val savedCities: Flow<List<SavedCity>> = state.map { it.saved }.distinctUntilChanged()
    override val currentLocationCity: Flow<SavedCity?> = state.map { it.currentLocation }.distinctUntilChanged()
    override val activeCityId: Flow<String?> = state.map { it.activeCityId }.distinctUntilChanged()

    override suspend fun setActiveCity(cityId: String) = update { it.copy(activeCityId = cityId) }

    override suspend fun addCity(city: SavedCity): AddCityResult {
        if (city.isCurrentLocation) {
            updateCurrentLocation(city)
            return AddCityResult.Added
        }
        var result: AddCityResult = AddCityResult.Added
        update { s ->
            when {
                s.saved.any { it.id == city.id } -> s.also { result = AddCityResult.AlreadyExists }
                s.saved.size >= AddCityResult.MAX_SAVED_CITIES ->
                    s.also { result = AddCityResult.LimitReached(AddCityResult.MAX_SAVED_CITIES) }
                else -> s.copy(saved = s.saved + city, activeCityId = s.activeCityId ?: city.id)
            }
        }
        return result
    }

    override suspend fun removeCity(cityId: String) = update { s ->
        val remaining = s.saved.filterNot { it.id == cityId }
        val active = if (s.activeCityId == cityId) {
            s.currentLocation?.id ?: remaining.firstOrNull()?.id
        } else {
            s.activeCityId
        }
        s.copy(saved = remaining, activeCityId = active)
    }

    override suspend fun reorderCities(orderedIds: List<String>) = update { s ->
        val byId = s.saved.associateBy { it.id }
        s.copy(saved = orderedIds.mapNotNull { byId[it] } + s.saved.filterNot { it.id in orderedIds })
    }

    override suspend fun updateCurrentLocation(city: SavedCity) = update { s ->
        val current = city.copy(id = CURRENT_LOCATION_ID, isCurrentLocation = true)
        s.copy(currentLocation = current, activeCityId = s.activeCityId ?: current.id)
    }

    /** Aktualny stan bez subskrypcji (np. dla workerów). */
    suspend fun snapshot(): Pair<List<SavedCity>, SavedCity?> = state.first().let { it.saved to it.currentLocation }

    private suspend fun update(transform: (CitiesState) -> CitiesState) {
        store.edit { prefs ->
            val current = prefs.decode(CITIES, CitiesState.serializer()) ?: CitiesState()
            prefs[CITIES] = AppJson.encodeToString(CitiesState.serializer(), transform(current))
        }
    }

    companion object {
        /** Stały identyfikator „Mojej lokalizacji”, aby cache i widżety nie gubiły jej przy zmianie pozycji. */
        const val CURRENT_LOCATION_ID = "current-location"
        private val CITIES = SettingsArchive.CITIES_KEY
    }
}
