package pl.pogodnik.data.backgrounds

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import pl.pogodnik.domain.model.SavedCity

enum class GenerationMode {
    /** Krok 1: pojedyncza próbka `clear_day` do oceny przed generowaniem serii. */
    SAMPLE,
    /** Generowanie lub wznawianie wybranego pakietu (6 lub 18 scen) — pomija sceny już zapisane na dysku. */
    PACK,
    /** Ponowne wygenerowanie jednej wybranej sceny (nadpisuje wyłącznie ją). */
    SINGLE,
}

sealed interface GenerationRunResult {
    data class Completed(val generated: Int, val skipped: Int, val total: Int) : GenerationRunResult
    data class Failed(val reason: KieAiErrorReason, val detail: String, val done: Int, val total: Int) : GenerationRunResult
}

/**
 * Czysta logika kolejki generowania teł miasta (zad. 5.1 — testowana jednostkowo bez WorkManagera):
 * - dla [GenerationMode.PACK] pomija już zapisane sceny (wznawianie bez straty kredytów),
 * - dla [GenerationMode.SAMPLE] generuje i zapisuje `clear_day`,
 * - dla [GenerationMode.SINGLE] nadpisuje wyłącznie wybraną scenę,
 * - po każdej scenie atomowo aktualizuje `manifest.json` i zgłasza postęp `done / total`.
 */
class CityBackgroundGenerator(
    private val store: CityBackgroundStore,
    private val generateSceneFile: suspend (apiKey: String, prompt: String, model: String, portraitDest: File, wideDest: File) -> KieAiGenerationResult,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(
        apiKey: String,
        city: SavedCity,
        style: String,
        pack: CityBackgroundPack,
        mode: GenerationMode,
        singleScene: BackgroundScene? = null,
        model: String = CityPromptBuilder.DEFAULT_MODEL,
        onProgress: suspend (done: Int, total: Int, current: BackgroundScene) -> Unit = { _, _, _ -> },
    ): GenerationRunResult {
        val cityKey = CityBackgroundStore.storageKey(city)
        val allTargets: List<BackgroundScene> = when (mode) {
            GenerationMode.SAMPLE -> listOf(BackgroundScene.SAMPLE)
            GenerationMode.SINGLE -> listOf(requireNotNull(singleScene) { "Tryb SINGLE wymaga wskazania sceny" })
            GenerationMode.PACK -> pack.scenes
        }
        val alreadySaved: Set<BackgroundScene> = if (mode == GenerationMode.PACK) {
            store.existingScenes(cityKey, style)
        } else {
            emptySet()
        }
        val toGenerate = allTargets.filter { it !in alreadySaved }
        val total = allTargets.size
        var done = total - toGenerate.size
        var generated = 0

        if (toGenerate.isEmpty()) {
            return GenerationRunResult.Completed(generated = 0, skipped = done, total = total)
        }

        val effectivePack = when (mode) {
            GenerationMode.PACK -> pack
            else -> store.readManifest(cityKey, style)?.pack ?: pack
        }

        for (scene in toGenerate) {
            currentCoroutineContext().ensureActive()
            onProgress(done, total, scene)
            val prompt = CityPromptBuilder.build(city, style, scene, model)
            val portraitDest = store.fileFor(cityKey, style, scene, wide = false)
            val wideDest = store.fileFor(cityKey, style, scene, wide = true)
            val result = try {
                generateSceneFile(apiKey, prompt, model, portraitDest, wideDest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KieAiException) {
                return GenerationRunResult.Failed(e.reason, e.detail ?: e.reason.userMessage, done, total)
            } catch (e: Exception) {
                return GenerationRunResult.Failed(KieAiErrorReason.NETWORK_ERROR, e.message ?: "Błąd generowania", done, total)
            }

            val now = clock()
            val dateIso = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate().toString()
            store.recordScene(
                cityId = cityKey,
                cityName = city.name,
                style = style,
                pack = effectivePack,
                scene = scene,
                meta = CitySceneMeta(
                    model = result.model,
                    prompt = prompt,
                    taskId = result.taskId,
                    dateIso = dateIso,
                    credits = result.creditsConsumed,
                ),
                nowEpochMillis = now,
            )
            generated++
            done++
            onProgress(done, total, scene)
        }
        return GenerationRunResult.Completed(generated = generated, skipped = total - generated, total = total)
    }
}
