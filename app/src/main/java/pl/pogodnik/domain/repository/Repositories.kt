package pl.pogodnik.domain.repository

import kotlinx.coroutines.flow.Flow
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.RefreshDiagnostics
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherSnapshot

interface WeatherRepository {
    fun observeWeather(cityId: String): Flow<WeatherSnapshot?>
    suspend fun getCached(cityId: String): WeatherSnapshot?
    suspend fun refresh(city: SavedCity, force: Boolean = false): Result<WeatherSnapshot>
}

interface CityRepository {
    val savedCities: Flow<List<SavedCity>>
    val currentLocationCity: Flow<SavedCity?>
    val activeCityId: Flow<String?>

    suspend fun setActiveCity(cityId: String)
    suspend fun addCity(city: SavedCity): AddCityResult
    suspend fun removeCity(cityId: String)
    suspend fun reorderCities(orderedIds: List<String>)
    suspend fun updateCurrentLocation(city: SavedCity)
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    val diagnostics: Flow<RefreshDiagnostics>

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings)
    suspend fun recordBackgroundRefreshSuccess(epochMillis: Long)
    suspend fun recordBackgroundRefreshFailure(epochMillis: Long, reason: String)
    suspend fun recordBackgroundAttempt(epochMillis: Long, missedRuns: Int)
}
