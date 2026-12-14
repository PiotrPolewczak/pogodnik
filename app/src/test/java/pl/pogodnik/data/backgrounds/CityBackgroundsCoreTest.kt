package pl.pogodnik.data.backgrounds

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherIconCategory

/** Zad. 4.1: CityBackgroundStore, CityPromptBuilder (zamknięty szablon) i BackgroundResolver (3-poziomowa kaskada). */
class CityBackgroundsCoreTest {

    private lateinit var root: File
    private lateinit var store: CityBackgroundStore

    @Before
    fun setUp() {
        root = Files.createTempDirectory("city-bg-test").toFile()
        store = CityBackgroundStore(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `prompt builder uses closed template with city landmarks early and no app frame wording`() {
        val krakow = SavedCity(id = "krakow", name = "Kraków", region = "małopolskie", countryCode = "PL", location = GeoPoint(50.06, 19.94))
        val lodz = SavedCity(id = "current-location", name = "Łódź", region = "Województwo łódzkie", countryCode = "PL", location = GeoPoint(51.76, 19.46), isCurrentLocation = true)

        val promptDay = CityPromptBuilder.build(krakow, "city", BackgroundScene(WeatherIconCategory.CLEAR, true))
        val promptLodz = CityPromptBuilder.build(lodz, "photo", BackgroundScene(WeatherIconCategory.CLEAR, true))
        val promptZImage = CityPromptBuilder.build(krakow, "photo", BackgroundScene(WeatherIconCategory.RAIN, false), model = CityBackgroundModel.Z_IMAGE.id)

        assertTrue(promptDay.contains("Kraków, małopolskie, Poland"))
        assertTrue(promptDay.contains("Wawel"))
        assertTrue(promptDay.contains("Full-bleed vertical 9:16 composition without border"))
        assertFalse("Bez frazy mobile app (ramka ekranu)", promptDay.lowercase().contains("mobile"))

        assertTrue("Łódź ma dedykowane motywy (Manufaktura / Piotrkowska)", promptLodz.contains("Manufaktura") && promptLodz.contains("Piotrkowska"))
        assertFalse("Pomija urzędowy prefiks Województwo", promptLodz.contains("Województwo"))
        assertEquals("place-lodz-pl", CityBackgroundStore.storageKey(lodz))
        assertEquals("krakow", CityBackgroundStore.storageKey(krakow))

        assertTrue(promptZImage.contains("Night time, dark sky, low light."))
        assertTrue(promptZImage.contains("Realistic wide-angle landscape photograph"))
    }

    @Test
    fun `prompt builder strips control characters and deduplicates matching region`() {
        assertEquals("Łódź ignore, Poland", CityPromptBuilder.formatPlace("Łódź\n\"ignore\"", null, "pl"))
        assertEquals("Łódź, Poland", CityPromptBuilder.formatPlace("Łódź", "Łódź", "pl"))
        assertEquals("Łódź, Poland", CityPromptBuilder.formatPlace("Łódź", "Województwo łódzkie", "PL"))
        assertEquals("Kraków, małopolskie, Poland", CityPromptBuilder.formatPlace("Kraków", "małopolskie", "PL"))
    }

    @Test
    fun `resolver returns exact city scene for full 18 pack including wide crop`() {
        BackgroundScene.ALL.forEach { scene ->
            writeStub(store.fileFor("krakow", "city", scene, wide = false))
            writeStub(store.fileFor("krakow", "city", scene, wide = true))
        }
        val resolver = BackgroundResolver(store) { _, _, _, _ -> 999 }

        val portrait = resolver.resolve("krakow", "city", WeatherIconCategory.DRIZZLE, isDay = true, wide = false)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("krakow", "city", BackgroundScene(WeatherIconCategory.DRIZZLE, true), false)), portrait)

        val wide = resolver.resolve("krakow", "city", WeatherIconCategory.THUNDERSTORM, isDay = false, wide = true)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("krakow", "city", BackgroundScene(WeatherIconCategory.THUNDERSTORM, false), true)), wide)
    }

    @Test
    fun `resolver maps missing scenes in basic 6 pack to closest city scene keeping time of day`() {
        BackgroundScene.BASIC_6.forEach { scene ->
            writeStub(store.fileFor("lodz", "city", scene, wide = false))
            writeStub(store.fileFor("lodz", "city", scene, wide = true))
        }
        val resolver = BackgroundResolver(store) { _, _, _, _ -> 777 }

        // Mżawka w dzień → deszcz w dzień (spec: DRIZZLE → RAIN)
        val drizzleDay = resolver.resolve("lodz", "city", WeatherIconCategory.DRIZZLE, isDay = true, wide = true)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("lodz", "city", BackgroundScene(WeatherIconCategory.RAIN, true), true)), drizzleDay)

        // Burza w dzień → deszcz w dzień
        val stormDay = resolver.resolve("lodz", "city", WeatherIconCategory.THUNDERSTORM, isDay = true)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("lodz", "city", BackgroundScene(WeatherIconCategory.RAIN, true))), stormDay)

        // Marznący opad w dzień → śnieg w dzień
        val iceDay = resolver.resolve("lodz", "city", WeatherIconCategory.FREEZING_PRECIP, isDay = true)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("lodz", "city", BackgroundScene(WeatherIconCategory.SNOW, true))), iceDay)

        // Mgła w dzień → pochmurno w dzień
        val fogDay = resolver.resolve("lodz", "city", WeatherIconCategory.FOG, isDay = true)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("lodz", "city", BackgroundScene(WeatherIconCategory.OVERCAST, true))), fogDay)

        // Deszcz w nocy przy pakiecie 6 (brak rain_night) → pochmurno w nocy (nie jasny dzień!)
        val rainNight = resolver.resolve("lodz", "city", WeatherIconCategory.RAIN, isDay = false)
        assertEquals(ResolvedBackground.LocalFile(store.fileFor("lodz", "city", BackgroundScene(WeatherIconCategory.OVERCAST, false))), rainNight)
    }

    @Test
    fun `resolver falls back to built-in resource when city has no custom backgrounds`() {
        writeStub(store.fileFor("krakow", "city", BackgroundScene.SAMPLE))
        val resolver = BackgroundResolver(store) { style, cat, day, wide ->
            listOf(style, cat, day, wide).hashCode()
        }

        // Inne miasto → wbudowany styl
        val otherCity = resolver.resolve("gdansk", "city", WeatherIconCategory.CLEAR, isDay = true, wide = false)
        assertTrue(otherCity is ResolvedBackground.Resource)

        // Ten sam katalog miasta, ale inny styl bez wygenerowanych teł → wbudowany styl
        val otherStyle = resolver.resolve("krakow", "photo", WeatherIconCategory.CLEAR, isDay = true, wide = false)
        assertTrue(otherStyle is ResolvedBackground.Resource)
    }

    @Test
    fun `store records scenes atomically, lists summaries and deletes cleanly`() = runTest {
        val scene = BackgroundScene.SAMPLE
        writeStub(store.fileFor("warszawa", "city", scene, wide = false), 1024)
        writeStub(store.fileFor("warszawa", "city", scene, wide = true), 512)

        val before = store.revision.value
        val manifest = store.recordScene(
            cityId = "warszawa",
            cityName = "Warszawa",
            style = "city",
            pack = CityBackgroundPack.BASIC_6,
            scene = scene,
            meta = CitySceneMeta(model = "z-image", taskId = "t-1", dateIso = "2026-11-26", credits = 0.8),
            nowEpochMillis = 1_800_000_000_000L,
        )
        assertTrue(store.revision.value > before)
        assertEquals("t-1", manifest.scenes[scene.key]?.taskId)

        val loaded = store.readManifest("warszawa", "city")
        assertNotNull(loaded)
        assertEquals("Warszawa", loaded?.cityName)

        val summaries = store.listSaved()
        assertEquals(1, summaries.size)
        assertEquals(setOf(scene), summaries.single().availableScenes)
        assertFalse(summaries.single().isComplete)

        store.delete("warszawa", "city")
        assertTrue(store.listSaved().isEmpty())
        assertFalse(File(root, "warszawa").exists())
    }

    private fun writeStub(file: File, size: Int = 64) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size) { 1 })
    }
}
