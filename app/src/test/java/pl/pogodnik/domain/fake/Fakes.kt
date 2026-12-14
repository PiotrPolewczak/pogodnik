package pl.pogodnik.domain.fake

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.RefreshDiagnostics
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.notify.NotificationChannels
import pl.pogodnik.domain.notify.NotificationPublisher
import pl.pogodnik.domain.notify.WeatherNotification
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.repository.SettingsRepository
import pl.pogodnik.domain.repository.WeatherRepository
import pl.pogodnik.domain.widget.WidgetUpdater

class FakeWeatherRepository(
    initialSnapshots: Map<String, WeatherSnapshot> = emptyMap(),
) : WeatherRepository {
    private val snapshots = MutableStateFlow(initialSnapshots)
    var refreshCallCount: Int = 0
        private set
    var nextRefreshResult: ((SavedCity) -> Result<WeatherSnapshot>)? = null

    override fun observeWeather(cityId: String): Flow<WeatherSnapshot?> =
        snapshots.map { it[cityId] }

    override suspend fun getCached(cityId: String): WeatherSnapshot? = snapshots.value[cityId]

    override suspend fun refresh(city: SavedCity, force: Boolean): Result<WeatherSnapshot> {
        refreshCallCount++
        val result = nextRefreshResult?.invoke(city)
            ?: snapshots.value[city.id]?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("Brak zdefiniowanej odpowiedzi testowej"))
        result.onSuccess { snapshot ->
            snapshots.update { it + (city.id to snapshot) }
        }
        return result
    }
}

class FakeCityRepository(
    initialCities: List<SavedCity> = emptyList(),
    initialCurrentLocation: SavedCity? = null,
) : CityRepository {
    private val _savedCities = MutableStateFlow(initialCities)
    private val _currentLocation = MutableStateFlow(initialCurrentLocation)
    private val _activeCityId = MutableStateFlow(initialCities.firstOrNull()?.id)

    override val savedCities: Flow<List<SavedCity>> = _savedCities.asStateFlow()
    override val currentLocationCity: Flow<SavedCity?> = _currentLocation.asStateFlow()
    override val activeCityId: Flow<String?> = _activeCityId.asStateFlow()

    override suspend fun setActiveCity(cityId: String) {
        _activeCityId.value = cityId
    }

    override suspend fun addCity(city: SavedCity): AddCityResult {
        if (city.isCurrentLocation) {
            updateCurrentLocation(city)
            return AddCityResult.Added
        }
        val current = _savedCities.value
        if (current.any { it.id == city.id }) return AddCityResult.AlreadyExists
        if (current.size >= AddCityResult.MAX_SAVED_CITIES) {
            return AddCityResult.LimitReached(AddCityResult.MAX_SAVED_CITIES)
        }
        _savedCities.value = current + city
        if (_activeCityId.value == null) _activeCityId.value = city.id
        return AddCityResult.Added
    }

    override suspend fun removeCity(cityId: String) {
        _savedCities.update { list -> list.filterNot { it.id == cityId } }
    }

    override suspend fun reorderCities(orderedIds: List<String>) {
        _savedCities.update { list ->
            val byId = list.associateBy { it.id }
            orderedIds.mapNotNull { byId[it] } + list.filterNot { it.id in orderedIds }
        }
    }

    override suspend fun updateCurrentLocation(city: SavedCity) {
        _currentLocation.value = city.copy(isCurrentLocation = true)
    }
}

class FakeSettingsRepository(
    initialSettings: AppSettings = AppSettings(),
) : SettingsRepository {
    private val _settings = MutableStateFlow(initialSettings)
    private val _diagnostics = MutableStateFlow(RefreshDiagnostics())

    override val settings: Flow<AppSettings> = _settings.asStateFlow()
    override val diagnostics: Flow<RefreshDiagnostics> = _diagnostics.asStateFlow()

    override suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _settings.update(transform)
    }

    override suspend fun recordBackgroundRefreshSuccess(epochMillis: Long) {
        _diagnostics.update { it.copy(lastSuccessEpochMillis = epochMillis, lastErrorSummary = null) }
    }

    override suspend fun recordBackgroundRefreshFailure(epochMillis: Long, reason: String) {
        _diagnostics.update {
            it.copy(
                lastFailureEpochMillis = epochMillis,
                missedOrFailedCount = it.missedOrFailedCount + 1,
                failedRuns = it.failedRuns + 1,
                lastErrorSummary = reason,
            )
        }
    }

    override suspend fun recordBackgroundAttempt(epochMillis: Long, missedRuns: Int) {
        _diagnostics.update {
            it.copy(
                lastAttemptEpochMillis = epochMillis,
                missedRuns = it.missedRuns + missedRuns,
                missedOrFailedCount = it.missedOrFailedCount + missedRuns,
            )
        }
    }

    /** Ustawia diagnostykę wprost (testy luk między uruchomieniami). */
    fun setDiagnostics(value: RefreshDiagnostics) {
        _diagnostics.value = value
    }
}

class FakeWidgetUpdater : WidgetUpdater {
    var updateAllCount: Int = 0
        private set
    val updatedCityIds = mutableListOf<String>()

    override suspend fun updateAllWidgets() {
        updateAllCount++
    }

    override suspend fun updateWidgetsForCity(cityId: String) {
        updatedCityIds += cityId
    }
}

class FakeNotificationChannels : NotificationChannels {
    var createdCount: Int = 0
        private set

    override fun ensureChannelsCreated() {
        createdCount++
    }
}

class FakeNotificationPublisher(
    var permissionGranted: Boolean = true,
) : NotificationPublisher {
    val published = mutableListOf<WeatherNotification>()
    val cancelledIds = mutableListOf<Int>()

    override fun hasNotificationPermission(): Boolean = permissionGranted

    override fun publish(notification: WeatherNotification): Boolean {
        if (!permissionGranted) return false
        published += notification
        return true
    }

    override fun cancel(notificationId: Int) {
        cancelledIds += notificationId
    }
}
