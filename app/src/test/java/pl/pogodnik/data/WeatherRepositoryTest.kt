package pl.pogodnik.data

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.cache.JsonFileStore
import pl.pogodnik.data.imgw.ImgwClient
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.data.weather.DefaultWeatherRepository
import pl.pogodnik.domain.model.AirQualityIndex
import pl.pogodnik.domain.model.AirQualitySnapshot
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.testutil.Fixtures
import pl.pogodnik.testutil.TestServer

class WeatherRepositoryTest {

    private val server = TestServer()
    private val dir: File = Files.createTempDirectory("pf-weather").toFile()

    // Chwila zbliżona do momentu pobrania fixture (24.11.2026, ~18:50 CET), aby ostrzeżenia były jeszcze ważne.
    private var now = java.time.Instant.parse("2026-11-24T17:50:00Z").toEpochMilli()
    private val settings = MutableStateFlow(AppSettings())
    private var airQualityCalls = 0

    private val krakow = SavedCity(id = "krk", name = "Kraków", location = GeoPoint(50.0647, 19.945))

    private val metHours by lazy {
        pl.pogodnik.data.metno.MetNorwayParser.parse(pl.pogodnik.data.net.AppJson.parseToJsonElement(Fixtures.read("metno_compact_krakow.json")))
    }

    private fun repository(
        store: JsonFileStore<WeatherSnapshot> = JsonFileStore(dir, WeatherSnapshot.serializer()),
        metNorway: (suspend (GeoPoint) -> List<pl.pogodnik.domain.model.HourlyForecast>)? = null,
    ) =
        DefaultWeatherRepository(
            openMeteo = OpenMeteoClient(server.httpClient(), server.baseUrl, server.baseUrl, server.baseUrl),
            imgw = ImgwClient(server.httpClient(), server.baseUrl),
            airQuality = {
                airQualityCalls++
                AirQualitySnapshot(pm25 = 8.0, index = AirQualityIndex.GOOD, sourceLabel = "test")
            },
            terytOf = { if (it.latitude in 49.9..50.2) "1261" else null },
            store = store,
            settings = settings,
            clock = { now },
            metNorway = metNorway,
        )

    init {
        server.fixture("/v1/forecast", "openmeteo_forecast_krakow_multimodel.json")
        server.fixture("/api/data/warningsmeteo", "imgw_warningsmeteo.json")
        server.fixture("/api/data/synop", "imgw_synop.json")
    }

    @After
    fun tearDown() {
        server.close()
        dir.deleteRecursively()
    }

    @Test
    fun `refresh builds snapshot from icon_seamless with all models, warnings for the powiat and station data`() = runTest {
        val snapshot = repository().refresh(krakow).getOrThrow()

        assertEquals(WeatherModelId.ICON_SEAMLESS, snapshot.activeModel)
        assertFalse(snapshot.isFallbackSource)
        assertEquals(168, snapshot.hourly.size)
        assertEquals(7, snapshot.daily.size)
        assertEquals(3, snapshot.modelSeries.size)
        assertEquals(listOf("Oblodzenie"), snapshot.warnings.map { it.eventName }) // tylko ostrzeżenie obejmujące TERYT 1261
        assertEquals("Kraków", snapshot.stationObservation?.stationName)
        assertEquals(AirQualityIndex.GOOD, snapshot.airQuality?.index)
    }

    @Test
    fun `fresh cache is returned without network until ttl passes or refresh is forced`() = runTest {
        val repo = repository()
        repo.refresh(krakow).getOrThrow()

        now += 29 * 60_000L
        repo.refresh(krakow).getOrThrow()
        assertEquals(1, server.requestsTo("/v1/forecast").size)

        repo.refresh(krakow, force = true).getOrThrow()
        assertEquals(2, server.requestsTo("/v1/forecast").size)

        now += 31 * 60_000L
        repo.refresh(krakow).getOrThrow()
        assertEquals(3, server.requestsTo("/v1/forecast").size)
        assertEquals(3, airQualityCalls)
    }

    @Test
    fun `preferred model missing in response falls back to ecmwf and is labelled`() = runTest {
        val onlyEcmwf = Fixtures.read("openmeteo_forecast_krakow_multimodel.json")
            .replace(Regex("\"[a-z0-9_]+_(icon_seamless|gfs_seamless)\""), "\"ignored_\$1\"")
        server.body("/v1/forecast", onlyEcmwf)

        val snapshot = repository().refresh(krakow).getOrThrow()

        assertEquals(WeatherModelId.ECMWF_IFS, snapshot.activeModel)
        assertTrue(snapshot.isFallbackSource)
        assertTrue(snapshot.sourceLabel.contains("zastępcze"))
    }

    @Test
    fun `offline refresh fails but cached snapshot stays available after restart`() = runTest {
        repository().refresh(krakow).getOrThrow()
        server.body("/v1/forecast", "", code = 503)
        now += 60 * 60_000L

        val restarted = repository()
        val cachedBefore = restarted.getCached("krk")
        val result = restarted.refresh(krakow)

        assertTrue(result.isFailure)
        assertNotNull(cachedBefore)
        assertEquals(cachedBefore, restarted.observeWeather("krk").first())
        assertFalse(cachedBefore!!.isFresh(now))
    }

    @Test
    fun `optional sources failing keep previous warnings and do not block the snapshot`() = runTest {
        val repo = repository()
        repo.refresh(krakow).getOrThrow()
        server.body("/api/data/warningsmeteo", "", code = 500)
        server.body("/api/data/synop", "", code = 500)

        val second = repo.refresh(krakow, force = true).getOrThrow()

        assertEquals(listOf("Oblodzenie"), second.warnings.map { it.eventName })
        assertEquals("Kraków", second.stationObservation?.stationName)
    }

    @Test
    fun `expired warnings are dropped`() = runTest {
        now = java.time.Instant.parse("2026-11-25T09:00:00Z").toEpochMilli() // po 09:00 CET 25.11
        val snapshot = repository().refresh(krakow).getOrThrow()
        assertTrue(snapshot.warnings.isEmpty())
    }

    @Test
    fun `MET Norway series is added to model comparison and can be the active model with daily aggregated from hours`() = runTest {
        val withMet = repository(metNorway = { metHours }).refresh(krakow).getOrThrow()
        assertEquals(4, withMet.modelSeries.size)
        assertTrue(withMet.modelSeries.any { it.model == WeatherModelId.MET_NORWAY })
        assertEquals(WeatherModelId.ICON_SEAMLESS, withMet.activeModel)

        settings.value = AppSettings(preferredModel = WeatherModelId.MET_NORWAY)
        val met = repository(metNorway = { metHours }).refresh(krakow, force = true).getOrThrow()
        assertEquals(WeatherModelId.MET_NORWAY, met.activeModel)
        assertEquals("MET Norway", met.sourceLabel)
        assertTrue(met.daily.size >= 9)
        val first = met.daily.first()
        assertTrue(first.minTempC <= first.maxTempC)
        assertNotNull(met.daily[1].sunriseEpochSeconds) // wschód/zachód z prognozy referencyjnej
    }

    @Test
    fun `saved MET Norway choice without a MET client uses ICON without fallback label`() = runTest {
        settings.value = AppSettings(preferredModel = WeatherModelId.MET_NORWAY)
        val snapshot = repository(metNorway = null).refresh(krakow).getOrThrow()
        assertEquals(WeatherModelId.ICON_SEAMLESS, snapshot.activeModel)
        assertFalse(snapshot.isFallbackSource)
        assertTrue(snapshot.modelSeries.none { it.model == WeatherModelId.MET_NORWAY })
    }

    @Test
    fun `failing MET Norway falls back to Open-Meteo`() = runTest {
        settings.value = AppSettings(preferredModel = WeatherModelId.MET_NORWAY)
        val fallback = repository(metNorway = { error("api.met.no niedostępne") }).refresh(krakow).getOrThrow()
        assertEquals(WeatherModelId.ICON_SEAMLESS, fallback.activeModel)
        assertTrue(fallback.isFallbackSource)
    }

    @Test
    fun `snapshot saved by a version with ICM loads without the ICM series (public release 2_1)`() = runTest {
        repository(metNorway = { metHours }).refresh(krakow).getOrThrow()
        val file = dir.listFiles()!!.single { it.name.endsWith(".json") }
        val json = pl.pogodnik.data.net.AppJson.parseToJsonElement(file.readText()).jsonObject
        val legacy = kotlinx.serialization.json.JsonObject(
            json + mapOf(
                "activeModel" to kotlinx.serialization.json.JsonPrimitive("ICM_UM"),
                "modelSeries" to kotlinx.serialization.json.JsonArray(
                    json.getValue("modelSeries").jsonArray + pl.pogodnik.data.net.AppJson.parseToJsonElement(
                        """{"model":"ICM_UM","hours":[{"epochSeconds":1,"temperatureC":9.0}]}""",
                    ),
                ),
            ),
        )
        file.writeText(legacy.toString())

        val restored = repository().getCached(krakow.id)!!
        assertEquals(WeatherModelId.ICON_SEAMLESS, restored.activeModel)
        assertEquals(
            setOf(WeatherModelId.ICON_SEAMLESS, WeatherModelId.ECMWF_IFS, WeatherModelId.GFS_SEAMLESS, WeatherModelId.MET_NORWAY),
            restored.modelSeries.map { it.model }.toSet(),
        )
        val oldSettings = pl.pogodnik.data.net.AppJson.decodeFromString(
            AppSettings.serializer(),
            """{"preferredModel":"ICM_UM","experimentalIcmEnabled":true,"theme":"OLED"}""",
        )
        assertEquals(WeatherModelId.ICON_SEAMLESS, oldSettings.preferredModel)
        assertEquals(pl.pogodnik.domain.model.AppTheme.OLED, oldSettings.theme)
    }

    @Test
    fun `merged mode combines all models and labels the source`() = runTest {
        settings.value = AppSettings(preferredModel = WeatherModelId.MERGED)
        val merged = repository(metNorway = { metHours }).refresh(krakow).getOrThrow()
        assertEquals(WeatherModelId.MERGED, merged.activeModel)
        assertFalse(merged.isFallbackSource)
        assertTrue(merged.sourceLabel, merged.sourceLabel.startsWith("Scalony: ") && merged.sourceLabel.contains("MET Norway"))
        assertTrue(merged.hourly.size >= 168)
        assertTrue(merged.daily.isNotEmpty())
    }

    @Test
    fun `changing the preferred model rebuilds the fresh snapshot from saved series without network (review 2)`() = runTest {
        val repo = repository(metNorway = { metHours })
        val icon = repo.refresh(krakow).getOrThrow()
        assertEquals(WeatherModelId.ICON_SEAMLESS, icon.activeModel)
        assertEquals(1, server.requestsTo("/v1/forecast").size)

        settings.value = AppSettings(preferredModel = WeatherModelId.MERGED)
        val merged = repo.refresh(krakow, force = false).getOrThrow()
        assertEquals(WeatherModelId.MERGED, merged.activeModel)
        assertEquals(1, server.requestsTo("/v1/forecast").size) // bez sieci
        // „Teraz” z bieżącej godziny scalonej serii, a nie z bloku current Open-Meteo (ICON).
        val nowHour = merged.hourly.last { it.epochSeconds <= now / 1000 }
        assertEquals(nowHour.temperatureC, merged.current.temperatureC, 1e-9)

        settings.value = AppSettings(preferredModel = WeatherModelId.MET_NORWAY)
        assertEquals(WeatherModelId.MET_NORWAY, repo.refresh(krakow, force = false).getOrThrow().activeModel)
        assertEquals(1, server.requestsTo("/v1/forecast").size)

        // Wybór modelu, którego serii brak w migawce — potrzebna sieć (po 5 min od ostatniego pobrania).
        now += 6 * 60_000L
        val withoutMet = repository(metNorway = { emptyList() }) // klient MET jest, ale bez danych
        withoutMet.refresh(krakow, force = true).getOrThrow()
        now += 6 * 60_000L
        settings.value = AppSettings(preferredModel = WeatherModelId.MET_NORWAY)
        withoutMet.refresh(krakow, force = false).getOrThrow()
        assertEquals(3, server.requestsTo("/v1/forecast").size)
    }
}
