package pl.pogodnik.work

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.pogodnik.data.backgrounds.BackgroundScene
import pl.pogodnik.data.backgrounds.CityBackgroundGenerator
import pl.pogodnik.data.backgrounds.CityBackgroundPack
import pl.pogodnik.data.backgrounds.CityBackgroundStore
import pl.pogodnik.data.backgrounds.GenerationMode
import pl.pogodnik.data.backgrounds.GenerationRunResult
import pl.pogodnik.data.backgrounds.KieAiErrorReason
import pl.pogodnik.data.backgrounds.KieAiException
import pl.pogodnik.data.backgrounds.KieAiGenerationResult
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherIconCategory

/** Zad. 5.1: testy logiki kolejki generowania teł miasta (wznawianie bez straty kredytów i regeneracja 1 sceny). */
class CityBackgroundGeneratorTest {

    private lateinit var root: File
    private lateinit var store: CityBackgroundStore
    private val krakow = SavedCity("krakow", "Kraków", "małopolskie", "PL", GeoPoint(50.06, 19.94))

    @Before
    fun setUp() {
        root = Files.createTempDirectory("city-bg-gen-test").toFile()
        store = CityBackgroundStore(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `interrupted 6-scene pack resumes and generates only the 3 missing scenes`() = runTest {
        var calls = 0
        val failingAfterThree = CityBackgroundGenerator(
            store = store,
            generateSceneFile = { _, _, model, portrait, wide ->
                calls++
                if (calls == 4) throw KieAiException(KieAiErrorReason.NETWORK_ERROR, "offline")
                portrait.parentFile?.mkdirs()
                portrait.writeBytes(ByteArray(32) { calls.toByte() })
                wide.writeBytes(ByteArray(16) { calls.toByte() })
                KieAiGenerationResult("task-$calls", 0.8, model)
            },
        )
        val first = failingAfterThree.run("key", krakow, "city", CityBackgroundPack.BASIC_6, GenerationMode.PACK)
        assertTrue(first is GenerationRunResult.Failed)
        first as GenerationRunResult.Failed
        assertEquals(3, first.done)
        assertEquals(6, first.total)
        assertEquals(3, store.existingScenes("krakow", "city").size)

        // Wznowienie — generuje dokładnie 3 brakujące sceny (bez powtarzania pierwszych 3!).
        val resumedCalls = mutableListOf<String>()
        val resuming = CityBackgroundGenerator(
            store = store,
            generateSceneFile = { _, _, model, portrait, wide ->
                resumedCalls += portrait.name
                portrait.parentFile?.mkdirs()
                portrait.writeBytes(ByteArray(32) { 9 })
                wide.writeBytes(ByteArray(16) { 9 })
                KieAiGenerationResult("resume-${resumedCalls.size}", 0.8, model)
            },
        )
        val second = resuming.run("key", krakow, "city", CityBackgroundPack.BASIC_6, GenerationMode.PACK)
        assertEquals(GenerationRunResult.Completed(generated = 3, skipped = 3, total = 6), second)
        assertEquals(3, resumedCalls.size)
        assertEquals(6, store.existingScenes("krakow", "city").size)
    }

    @Test
    fun `single scene regeneration overwrites only the selected scene`() = runTest {
        BackgroundScene.BASIC_6.forEach { scene ->
            store.fileFor("krakow", "city", scene, false).apply { parentFile?.mkdirs(); writeText("OLD-${scene.key}") }
            store.fileFor("krakow", "city", scene, true).apply { parentFile?.mkdirs(); writeText("OLD-W-${scene.key}") }
        }
        val target = BackgroundScene(WeatherIconCategory.RAIN, true)
        val generator = CityBackgroundGenerator(
            store = store,
            generateSceneFile = { _, _, model, portrait, wide ->
                portrait.writeText("NEW-RAIN")
                wide.writeText("NEW-W-RAIN")
                KieAiGenerationResult("regen-1", 6.0, model)
            },
        )
        val outcome = generator.run("key", krakow, "city", CityBackgroundPack.BASIC_6, GenerationMode.SINGLE, singleScene = target)
        assertEquals(GenerationRunResult.Completed(generated = 1, skipped = 0, total = 1), outcome)
        assertEquals("NEW-RAIN", store.fileFor("krakow", "city", target, false).readText())
        assertEquals("NEW-W-RAIN", store.fileFor("krakow", "city", target, true).readText())
        assertEquals("OLD-clear_day", store.fileFor("krakow", "city", BackgroundScene.SAMPLE, false).readText())
    }

    @Test
    fun `sample followed by basic pack skips already generated clear_day`() = runTest {
        val generatedFiles = mutableListOf<String>()
        val generator = CityBackgroundGenerator(
            store = store,
            generateSceneFile = { _, _, model, portrait, wide ->
                generatedFiles += portrait.name
                portrait.parentFile?.mkdirs()
                portrait.writeBytes(ByteArray(24) { 1 })
                wide.writeBytes(ByteArray(12) { 1 })
                KieAiGenerationResult("t-${generatedFiles.size}", 6.0, model)
            },
        )
        val sample = generator.run("key", krakow, "city", CityBackgroundPack.BASIC_6, GenerationMode.SAMPLE)
        assertEquals(GenerationRunResult.Completed(generated = 1, skipped = 0, total = 1), sample)

        val rest = generator.run("key", krakow, "city", CityBackgroundPack.BASIC_6, GenerationMode.PACK)
        assertEquals(GenerationRunResult.Completed(generated = 5, skipped = 1, total = 6), rest)
        assertEquals(6, generatedFiles.size)
    }
}
