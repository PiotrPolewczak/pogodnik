package pl.pogodnik.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.settings.DataStoreCityRepository
import pl.pogodnik.data.settings.DataStoreSettingsRepository
import pl.pogodnik.data.settings.DataStoreStudioRepository
import pl.pogodnik.data.settings.SettingsArchive
import pl.pogodnik.data.settings.SettingsImportResult
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WindUnit
import pl.pogodnik.domain.widget.StudioConfig
import pl.pogodnik.testutil.InMemoryPreferencesDataStore

/** Eksport/import ustawień przy zmianie podpisu APK (change `public-release-and-city-backgrounds`, zad. 1.1). */
class SettingsArchiveTest {

    private class Install {
        val settingsStore = InMemoryPreferencesDataStore()
        val citiesStore = InMemoryPreferencesDataStore()
        val studioStore = InMemoryPreferencesDataStore()
        val settings = DataStoreSettingsRepository(settingsStore)
        val cities = DataStoreCityRepository(citiesStore)
        val studio = DataStoreStudioRepository(studioStore)
        val archive = SettingsArchive(settingsStore, citiesStore, studioStore, "0.1.0") { 1_800_000_000_000L }
    }

    private val lodz = SavedCity(id = "lodz", name = "Łódź", region = "łódzkie", location = GeoPoint(51.76, 19.46), terytPowiat = "1061")
    private val krakow = SavedCity(id = "krakow", name = "Kraków", location = GeoPoint(50.06, 19.94))

    @Test
    fun `export then import into a fresh install restores settings, cities and Studio`() = runTest {
        val old = Install()
        old.settings.updateSettings { it.copy(theme = AppTheme.OLED, preferredModel = WeatherModelId.MERGED, windUnit = WindUnit.MS, backgroundStyle = "city") }
        old.cities.addCity(lodz)
        old.cities.addCity(krakow)
        old.cities.updateCurrentLocation(lodz.copy(name = "Tu"))
        old.cities.setActiveCity("krakow")
        old.studio.save(StudioConfig.starter("s1", "Mój"))
        old.studio.bind(42, "s1")
        old.settings.recordBackgroundRefreshFailure(1L, "x")

        val json = old.archive.export()
        assertTrue(json.contains("\"format\": \"pogodnik-settings\""))
        assertFalse("identyfikatory widżetów nie przetrwają reinstalacji", json.contains("\"42\""))
        assertFalse("diagnostyka nie jest eksportowana", json.contains("lastErrorSummary"))

        val fresh = Install()
        val result = fresh.archive.import(json) as SettingsImportResult.Imported
        assertEquals(3, result.cities)
        assertEquals(1, result.studioConfigs)
        assertEquals(emptyList<String>(), result.skipped)
        assertEquals(old.settings.settings.first(), fresh.settings.settings.first())
        assertEquals(listOf(lodz, krakow), fresh.cities.savedCities.first())
        assertEquals("Tu", fresh.cities.currentLocationCity.first()?.name)
        assertEquals("krakow", fresh.cities.activeCityId.first())
        assertEquals(listOf(StudioConfig.starter("s1", "Mój")), fresh.studio.configs.first())
        assertNull(fresh.studio.configFor(42))
    }

    @Test
    fun `import on the same install keeps widget bindings only for configs present in the file`() = runTest {
        val install = Install()
        install.studio.save(StudioConfig.starter("s1"))
        val json = install.archive.export()
        install.studio.save(StudioConfig.starter("s2"))
        install.studio.bind(7, "s1")
        install.studio.bind(8, "s2")
        install.archive.import(json)
        assertEquals("s1", install.studio.configFor(7)?.id)
        assertNull(install.studio.configFor(8))
    }

    @Test
    fun `withdrawn model and unknown fields are replaced with defaults and reported`() = runTest {
        val install = Install()
        val json = """
            {"format":"pogoda-fold-settings","formatVersion":1,
             "settings":{"preferredModel":"ICM_UM_REMOVED","theme":"OLED","futureOption":true},
             "cities":{"saved":[{"id":"lodz","name":"Łódź","location":{"latitude":51.76,"longitude":19.46}}],"activeCityId":"gone"}}
        """.trimIndent()
        val result = install.archive.import(json) as SettingsImportResult.Imported
        val s = install.settings.settings.first()
        assertEquals(AppTheme.OLED, s.theme)
        assertEquals(pl.pogodnik.domain.model.AppSettings().preferredModel, s.preferredModel)
        assertTrue(result.skipped.any { it.startsWith("ustawienia: część wartości") })
        assertTrue(result.skipped.any { it.startsWith("Widget Studio: brak") })
        assertNull("aktywne miasto spoza listy jest pomijane", install.cities.activeCityId.first())
        assertEquals(1, result.cities)
    }

    @Test
    fun `foreign, broken, newer-format and empty files are rejected without changes`() = runTest {
        val install = Install()
        install.settings.updateSettings { it.copy(theme = AppTheme.BLUE) }
        listOf(
            "nie json",
            """{"format":"inna-aplikacja","formatVersion":1}""",
            """{"format":"pogoda-fold-settings","formatVersion":99,"settings":{}}""",
            """{"format":"pogoda-fold-settings","formatVersion":1}""",
            """{"format":"pogoda-fold-settings","formatVersion":1,"settings":"zepsute"}""",
        ).forEach { assertTrue(it, install.archive.import(it) is SettingsImportResult.Rejected) }
        assertEquals(AppTheme.BLUE, install.settings.settings.first().theme)
    }

    @Test
    fun `withdrawn preferred model alone is reported, not silently swapped`() = runTest {
        val install = Install()
        val json = """{"format":"pogodnik-settings","formatVersion":1,"settings":{"preferredModel":"ICM_UM","theme":"MONO"}}"""
        val result = install.archive.import(json) as SettingsImportResult.Imported
        assertEquals(AppTheme.MONO, install.settings.settings.first().theme)
        assertEquals(WeatherModelId.ICON_SEAMLESS, install.settings.settings.first().preferredModel)
        assertTrue(result.skipped.toString(), result.skipped.any { "ICM_UM" in it })
    }

    @Test
    fun `non-positive format version is rejected`() = runTest {
        val install = Install()
        listOf(0, -1).forEach { v ->
            val json = """{"format":"pogodnik-settings","formatVersion":$v,"settings":{"theme":"MONO"}}"""
            assertTrue(install.archive.import(json) is SettingsImportResult.Rejected)
        }
    }

    @Test
    fun `hand-edited city list is deduplicated and capped at the saved-city limit`() = runTest {
        val install = Install()
        val cities = (1..13).map { """{"id":"c$it","name":"Miasto $it","location":{"latitude":50.0,"longitude":19.0}}""" } +
            """{"id":"c1","name":"Duplikat","location":{"latitude":50.0,"longitude":19.0}}"""
        val json = """{"format":"pogodnik-settings","formatVersion":1,"cities":{"saved":[${cities.joinToString(",")}]}}"""
        val result = install.archive.import(json) as SettingsImportResult.Imported
        val saved = install.cities.savedCities.first()
        assertEquals(10, saved.size)
        assertEquals("Miasto 1", saved.first().name)
        assertEquals(10, result.cities)
        assertTrue(result.skipped.any { it.startsWith("miasta:") })
    }
}
