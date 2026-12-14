package pl.pogodnik.domain

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.domain.fake.FakeCityRepository
import pl.pogodnik.domain.fake.FakeNotificationPublisher
import pl.pogodnik.domain.fake.FakeSettingsRepository
import pl.pogodnik.domain.fake.FakeWeatherRepository
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.model.WmoWeatherCode
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.domain.notify.WeatherNotification

class DomainContractsTest {

    @Test
    fun `city repository enforces 10 saved cities excluding current location`() = runTest {
        val repo = FakeCityRepository()

        val gpsCity = SavedCity(
            id = "current",
            name = "Kraków",
            location = GeoPoint(50.0647, 19.9450),
            isCurrentLocation = true,
        )
        assertEquals(AddCityResult.Added, repo.addCity(gpsCity))

        repeat(10) { idx ->
            val result = repo.addCity(
                SavedCity(
                    id = "city-$idx",
                    name = "Miasto $idx",
                    location = GeoPoint(50.0 + idx * 0.1, 19.0),
                ),
            )
            assertEquals(AddCityResult.Added, result)
        }

        val eleventh = repo.addCity(
            SavedCity(
                id = "city-10",
                name = "Miasto 10",
                location = GeoPoint(52.0, 21.0),
            ),
        )
        assertEquals(AddCityResult.LimitReached(10), eleventh)
        assertEquals(10, repo.savedCities.first().size)
        assertEquals("current", repo.currentLocationCity.first()?.id)
    }

    @Test
    fun `wmo codes classify thunderstorms and freezing precipitation accurately`() {
        assertTrue(WmoWeatherCode(95).isThunderstorm)
        assertTrue(WmoWeatherCode(99).isThunderstorm)
        assertFalse(WmoWeatherCode(61).isThunderstorm)

        listOf(56, 57, 66, 67).forEach { code ->
            assertTrue("Expected freezing precip for $code", WmoWeatherCode(code).isFreezingPrecipitation)
        }
        assertFalse(WmoWeatherCode(61).isFreezingPrecipitation)
    }

    @Test
    fun `weather snapshot freshness respects 30 minute ttl and serializes cleanly`() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        val baseTime = 1_700_000_000_000L
        val snapshot = WeatherSnapshot(
            cityId = "krakow",
            cityName = "Kraków",
            fetchedAtEpochMillis = baseTime,
            activeModel = WeatherModelId.ICON_SEAMLESS,
            sourceLabel = "Open-Meteo (ICON seamless)",
            current = CurrentWeather(
                temperatureC = 12.5,
                weatherCode = WmoWeatherCode(2),
            ),
            hourly = emptyList(),
            daily = emptyList(),
        )

        assertTrue(snapshot.isFresh(baseTime + 29 * 60_000L))
        assertFalse(snapshot.isFresh(baseTime + 31 * 60_000L))

        val encoded = json.encodeToString(snapshot)
        val decoded = json.decodeFromString<WeatherSnapshot>(encoded)
        assertEquals(snapshot, decoded)

        val repo = FakeWeatherRepository(mapOf("krakow" to snapshot))
        assertEquals(snapshot, repo.getCached("krakow"))
    }

    @Test
    fun `settings diagnostics and notification publisher respect permission`() = runTest {
        val settingsRepo = FakeSettingsRepository()
        settingsRepo.recordBackgroundRefreshFailure(1000L, "timeout")
        settingsRepo.recordBackgroundRefreshSuccess(2000L)
        val diag = settingsRepo.diagnostics.first()
        assertEquals(1, diag.missedOrFailedCount)
        assertEquals(2000L, diag.lastSuccessEpochMillis)
        assertEquals(null, diag.lastErrorSummary)

        val deniedPublisher = FakeNotificationPublisher(permissionGranted = false)
        val published = deniedPublisher.publish(
            WeatherNotification(
                id = 1,
                channel = NotificationChannelId.LOCK_SCREEN_CARD,
                title = "Kraków 12°",
                body = "Częściowo pochmurno",
                publicVisibility = true,
                silent = true,
            ),
        )
        assertFalse(published)
        assertTrue(deniedPublisher.published.isEmpty())
    }
}
