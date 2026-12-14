package pl.pogodnik.work

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.domain.fake.FakeCityRepository
import pl.pogodnik.domain.fake.FakeSettingsRepository
import pl.pogodnik.domain.fake.FakeWeatherRepository
import pl.pogodnik.domain.fake.FakeWidgetUpdater
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.RefreshDiagnostics
import pl.pogodnik.testutil.SampleData

class BackgroundRefresherTest {

    private val now = 1_800_000_000_000L
    private val settings = FakeSettingsRepository(AppSettings(refreshIntervalMinutes = 60, alertCityId = SampleData.gdansk.id))
    private val cities = FakeCityRepository(listOf(SampleData.krakow, SampleData.gdansk))
    private val weather = FakeWeatherRepository(mapOf(SampleData.krakow.id to SampleData.snapshot))
    private val surfaces = FakeWidgetUpdater()
    private val refresher = BackgroundRefresher(settings, cities, weather, surfaces) { now }

    @Test
    fun `successful cycle refreshes active and alert city, redraws widgets and records success`() = runTest {
        weather.nextRefreshResult = { Result.success(SampleData.snapshot.copy(cityId = it.id)) }
        assertTrue(refresher.run())
        assertEquals(2, weather.refreshCallCount) // Kraków (aktywne) + Gdańsk (alerty)
        assertEquals(1, surfaces.updateAllCount)
        val d = settings.diagnostics.first()
        assertEquals(now, d.lastSuccessEpochMillis)
        assertEquals(now, d.lastAttemptEpochMillis)
        assertNull(d.lastErrorSummary)
    }

    @Test
    fun `failed cycle still redraws from cache and records the failure`() = runTest {
        weather.nextRefreshResult = { Result.failure(java.net.UnknownHostException("api.open-meteo.com")) }
        assertFalse(refresher.run())
        assertEquals(1, surfaces.updateAllCount)
        val d = settings.diagnostics.first()
        assertEquals(1, d.failedRuns)
        assertEquals("Brak połączenia z internetem", d.lastErrorSummary)
    }

    @Test
    fun `gaps longer than twice the interval are counted as missed runs (Deep Sleep)`() = runTest {
        weather.nextRefreshResult = { Result.success(SampleData.snapshot) }
        settings.setDiagnostics(RefreshDiagnostics(lastAttemptEpochMillis = now - (3 * 60 + 30) * 60_000L)) // 3,5 h przy interwale 1 h
        refresher.run()
        assertEquals(2, settings.diagnostics.first().missedRuns)

        assertEquals(0, BackgroundRefresher.missedRuns(gapMillis = 115 * 60_000L, intervalMinutes = 60))
        assertEquals(1, BackgroundRefresher.missedRuns(gapMillis = 125 * 60_000L, intervalMinutes = 60))
        assertEquals(0, BackgroundRefresher.missedRuns(gapMillis = 25 * 60_000L, intervalMinutes = 5)) // minimum WorkManagera 15 min
    }
}
