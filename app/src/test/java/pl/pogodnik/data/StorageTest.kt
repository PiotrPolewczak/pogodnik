package pl.pogodnik.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.pogodnik.data.cache.JsonFileStore
import pl.pogodnik.data.settings.DataStoreCityRepository
import pl.pogodnik.data.settings.DataStoreSettingsRepository
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.testutil.InMemoryPreferencesDataStore

class StorageTest {

    private val dir: File = Files.createTempDirectory("pf-storage").toFile()
    private val stores = mutableMapOf<String, InMemoryPreferencesDataStore>()

    /** Ta sama „fizyczna” pamięć dla danej nazwy — nowe repozytorium na niej symuluje restart aplikacji. */
    private fun dataStore(name: String) = stores.getOrPut(name) { InMemoryPreferencesDataStore() }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun city(i: Int) = SavedCity(id = "c$i", name = "Miasto $i", location = GeoPoint(50.0 + i / 10.0, 20.0))

    @Test
    fun `city repository persists list, current location and 10-city limit across restarts`() = runTest {
        val repo = DataStoreCityRepository(dataStore("cities"))
        repo.addCity(SavedCity(id = "gps", name = "Kraków", location = GeoPoint(50.06, 19.94), isCurrentLocation = true))
        repeat(10) { assertEquals(AddCityResult.Added, repo.addCity(city(it))) }
        assertEquals(AddCityResult.LimitReached(10), repo.addCity(city(10)))
        assertEquals(AddCityResult.AlreadyExists, repo.addCity(city(3)))
        repo.reorderCities(listOf("c9", "c0"))
        repo.setActiveCity("c9")

        val reopened = DataStoreCityRepository(dataStore("cities"))

        val saved = reopened.savedCities.first()
        assertEquals(10, saved.size)
        assertEquals(listOf("c9", "c0", "c1"), saved.take(3).map { it.id })
        assertEquals(DataStoreCityRepository.CURRENT_LOCATION_ID, reopened.currentLocationCity.first()?.id)
        assertEquals("c9", reopened.activeCityId.first())
    }

    @Test
    fun `removing the active city moves selection to my location`() = runTest {
        val repo = DataStoreCityRepository(dataStore("cities2"))
        repo.addCity(city(1))
        repo.updateCurrentLocation(SavedCity(id = "x", name = "Tu", location = GeoPoint(52.0, 21.0)))
        repo.setActiveCity("c1")

        repo.removeCity("c1")

        assertEquals(DataStoreCityRepository.CURRENT_LOCATION_ID, repo.activeCityId.first())
        assertEquals(emptyList<SavedCity>(), repo.savedCities.first())
    }

    @Test
    fun `settings and diagnostics survive restart`() = runTest {
        val repo = DataStoreSettingsRepository(dataStore("settings"))
        repo.updateSettings { it.copy(theme = AppTheme.BLUE, iceAlertEnabled = true, alertCityId = "c1") }
        repo.recordBackgroundRefreshFailure(10L, "timeout")
        repo.recordBackgroundRefreshFailure(20L, "x".repeat(500))

        val reopened = DataStoreSettingsRepository(dataStore("settings"))

        val settings = reopened.settings.first()
        assertEquals(AppTheme.BLUE, settings.theme)
        assertEquals("c1", settings.alertCityId)
        val diag = reopened.diagnostics.first()
        assertEquals(2, diag.missedOrFailedCount)
        assertEquals(200, diag.lastErrorSummary!!.length)
    }

    @Test
    fun `corrupt settings json falls back to defaults`() = runTest {
        val store = InMemoryPreferencesDataStore(
            androidx.datastore.preferences.core.preferencesOf(
                androidx.datastore.preferences.core.stringPreferencesKey("app_settings_json") to "{zepsute",
            ),
        )
        assertEquals(pl.pogodnik.domain.model.AppSettings(), DataStoreSettingsRepository(store).settings.first())
    }

    @Test
    fun `json file store round-trips snapshots and treats corrupt files as missing`() = runTest {
        val store = JsonFileStore(File(dir, "snapshots"), WeatherSnapshot.serializer())
        val snapshot = WeatherSnapshot(
            cityId = "geo:50.065,19.945",
            cityName = "Kraków",
            fetchedAtEpochMillis = 1L,
            activeModel = WeatherModelId.ICON_SEAMLESS,
            sourceLabel = "test",
            current = CurrentWeather(temperatureC = 3.0),
            hourly = emptyList(),
            daily = emptyList(),
        )
        store.write(snapshot.cityId, snapshot)
        assertEquals(snapshot, store.read(snapshot.cityId))

        File(dir, "snapshots").listFiles()!!.single().writeText("{ to nie jest JSON")
        assertNull(store.read(snapshot.cityId))
        assertNull(store.read("nieistniejace"))
    }
}
