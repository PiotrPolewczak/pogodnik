package pl.pogodnik.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import pl.pogodnik.PogodnikApplication
import pl.pogodnik.data.backgrounds.BackgroundScene
import pl.pogodnik.data.backgrounds.CityBackgroundGenerator
import pl.pogodnik.data.backgrounds.CityBackgroundPack
import pl.pogodnik.data.backgrounds.CityBackgroundStore
import pl.pogodnik.data.backgrounds.CityImageProcessor
import pl.pogodnik.data.backgrounds.GenerationMode
import pl.pogodnik.data.backgrounds.GenerationRunResult
import pl.pogodnik.data.backgrounds.KieAiErrorReason
import pl.pogodnik.data.secrets.SecretName
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.domain.notify.WeatherNotification

/** Stan aktywnego lub zakończonego zadania generowania teł dla konkretnego miasta i stylu. */
data class CityGenerationProgress(
    val running: Boolean,
    val done: Int,
    val total: Int,
    val currentSceneKey: String? = null,
    val error: String? = null,
    val finished: Boolean = false,
)

/**
 * Harmonogram i obserwacja generowania teł miasta w tle (zad. 5.1):
 * - unikalna praca per `(cityId, style)` z warunkiem sieci,
 * - postęp `X/Y` przez `WorkManager` Data oraz ciche powiadomienie (bez dodatkowych uprawnień FGS pod Google Play),
 * - odporność na przerwanie i anulowanie — wznowienie pomija sceny już zapisane na dysku.
 */
object CityBackgroundScheduler {
    fun workName(cityId: String, style: String): String =
        "city-bg-${CityBackgroundStore.safeSegment(cityId)}-${CityBackgroundStore.safeSegment(style)}"

    fun enqueue(
        context: Context,
        city: SavedCity,
        style: String,
        pack: CityBackgroundPack,
        mode: GenerationMode,
        singleScene: BackgroundScene? = null,
        model: String = pl.pogodnik.data.backgrounds.CityPromptBuilder.DEFAULT_MODEL,
    ) {
        val cityKey = CityBackgroundStore.storageKey(city)
        val data = workDataOf(
            CityBackgroundWorker.KEY_CITY_ID to city.id,
            CityBackgroundWorker.KEY_CITY_NAME to city.name,
            CityBackgroundWorker.KEY_REGION to city.region,
            CityBackgroundWorker.KEY_COUNTRY to city.countryCode,
            CityBackgroundWorker.KEY_IS_CURRENT to city.isCurrentLocation,
            CityBackgroundWorker.KEY_STYLE to style,
            CityBackgroundWorker.KEY_PACK to pack.name,
            CityBackgroundWorker.KEY_MODE to mode.name,
            CityBackgroundWorker.KEY_SINGLE_SCENE to singleScene?.key,
            CityBackgroundWorker.KEY_MODEL to model,
        )
        val request = OneTimeWorkRequestBuilder<CityBackgroundWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(data)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(cityKey, style),
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    fun cancel(context: Context, cityId: String, style: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(cityId, style))
    }

    fun observe(context: Context, cityId: String, style: String): Flow<CityGenerationProgress?> =
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkFlow(workName(cityId, style))
            .map { infos -> infos.firstOrNull()?.toProgress() }

    private fun WorkInfo.toProgress(): CityGenerationProgress {
        val running = state == WorkInfo.State.RUNNING || state == WorkInfo.State.ENQUEUED || state == WorkInfo.State.BLOCKED
        val src: Data = if (running) progress else outputData
        val done = src.getInt(CityBackgroundWorker.OUT_DONE, 0)
        val total = src.getInt(CityBackgroundWorker.OUT_TOTAL, 0)
        val scene = src.getString(CityBackgroundWorker.OUT_SCENE)
        val err = outputData.getString(CityBackgroundWorker.OUT_ERROR)
        return CityGenerationProgress(
            running = running,
            done = done,
            total = total,
            currentSceneKey = scene,
            error = if (state == WorkInfo.State.FAILED) (err ?: "Generowanie przerwane") else null,
            finished = state == WorkInfo.State.SUCCEEDED,
        )
    }
}

class CityBackgroundWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as? PogodnikApplication)?.container ?: return Result.failure()
        val cityId = inputData.getString(KEY_CITY_ID) ?: return Result.failure()
        val cityName = inputData.getString(KEY_CITY_NAME) ?: cityId
        val region = inputData.getString(KEY_REGION)
        val country = inputData.getString(KEY_COUNTRY)
        val isCurrent = inputData.getBoolean(KEY_IS_CURRENT, false)
        val style = inputData.getString(KEY_STYLE) ?: "city"
        val model = inputData.getString(KEY_MODEL) ?: pl.pogodnik.data.backgrounds.CityPromptBuilder.DEFAULT_MODEL
        val pack = runCatching { CityBackgroundPack.valueOf(inputData.getString(KEY_PACK).orEmpty()) }
            .getOrDefault(CityBackgroundPack.BASIC_6)
        val mode = runCatching { GenerationMode.valueOf(inputData.getString(KEY_MODE).orEmpty()) }
            .getOrDefault(GenerationMode.PACK)
        val singleScene = inputData.getString(KEY_SINGLE_SCENE)?.let(BackgroundScene::fromKey)

        val apiKey = container.secretStore.get(SecretName.KIE_AI_API_KEY)
        if (apiKey.isNullOrBlank()) {
            return Result.failure(workDataOf(OUT_ERROR to KieAiErrorReason.INVALID_KEY.userMessage))
        }

        val city = SavedCity(
            id = cityId,
            name = cityName,
            region = region,
            countryCode = country ?: "PL",
            location = GeoPoint(0.0, 0.0),
            isCurrentLocation = isCurrent,
        )
        val notifId = NOTIF_BASE_ID + (CityBackgroundStore.storageKey(city).hashCode() and 0x0FFF)
        val rawTmpDir = File(applicationContext.cacheDir, "city-bg-raw").apply { mkdirs() }
        val generator = CityBackgroundGenerator(
            store = container.cityBackgroundStore,
            generateSceneFile = { key, prompt, chosenModel, portraitDest, wideDest ->
                val raw = File(rawTmpDir, "${System.nanoTime()}.img")
                // Zlecone (opłacone) zadanie kie.ai przeżywa przerwanie pracy przez system (limit ~10 min):
                // po wznowieniu najpierw odbieramy jego wynik zamiast płacić za nowe.
                val taskFile = File(portraitDest.parentFile, "${portraitDest.name}${CityBackgroundStore.PENDING_TASK_SUFFIX}")
                val pending = taskFile.takeIf { it.isFile }?.readText()?.split('|')
                    ?.takeIf { it.size == 2 && it[0] == chosenModel }?.get(1)
                try {
                    val res = container.kieAiClient.generateImage(
                        key, prompt, raw, model = chosenModel, resumeTaskId = pending,
                        onTaskCreated = { id ->
                            taskFile.parentFile?.mkdirs()
                            taskFile.writeText("$chosenModel|$id")
                        },
                    )
                    CityImageProcessor.process(raw, portraitDest, wideDest)
                    taskFile.delete()
                    res
                } catch (e: pl.pogodnik.data.backgrounds.KieAiException) {
                    // Błąd sieci / limit czasu: zadanie mogło się udać — zostawiamy je do wznowienia.
                    if (e.reason != KieAiErrorReason.NETWORK_ERROR && e.reason != KieAiErrorReason.TIMEOUT) taskFile.delete()
                    throw e
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // Przerwanie przez system: zadanie zostaje do wznowienia.
                    throw e
                } catch (e: Exception) {
                    // Np. uszkodzony obraz z kie.ai, którego nie da się przetworzyć — ponowienie zleci nowe zadanie.
                    taskFile.delete()
                    throw e
                } finally {
                    raw.delete()
                }
            },
        )

        var anyGenerated = false
        try {
            val outcome = generator.run(
                apiKey = apiKey,
                city = city,
                style = style,
                pack = pack,
                mode = mode,
                singleScene = singleScene,
                model = model,
                onProgress = { done, total, current ->
                    setProgress(workDataOf(OUT_DONE to done, OUT_TOTAL to total, OUT_SCENE to current.key))
                    if (done > 0) anyGenerated = true
                    container.notificationPublisher.publish(
                        WeatherNotification(
                            id = notifId,
                            channel = NotificationChannelId.CITY_BACKGROUNDS,
                            title = "Tła pogody: $cityName",
                            body = "Wygenerowano $done z $total scen…",
                            silent = true,
                            onlyAlertOnce = true,
                            ongoing = true,
                        ),
                    )
                },
            )
            return when (outcome) {
                is GenerationRunResult.Completed -> {
                    if (outcome.generated > 0) anyGenerated = true
                    Result.success(workDataOf(OUT_DONE to outcome.total, OUT_TOTAL to outcome.total))
                }
                is GenerationRunResult.Failed -> {
                    if (outcome.done > 0) anyGenerated = true
                    Result.failure(
                        workDataOf(
                            OUT_DONE to outcome.done,
                            OUT_TOTAL to outcome.total,
                            OUT_ERROR to outcome.reason.userMessage,
                        ),
                    )
                }
            }
        } finally {
            container.notificationPublisher.cancel(notifId)
            if (anyGenerated) {
                runCatching { container.widgetUpdater.updateAllWidgets() }
            }
        }
    }

    companion object {
        const val KEY_CITY_ID = "city_id"
        const val KEY_CITY_NAME = "city_name"
        const val KEY_REGION = "region"
        const val KEY_COUNTRY = "country"
        const val KEY_IS_CURRENT = "is_current"
        const val KEY_STYLE = "style"
        const val KEY_MODEL = "model"
        const val KEY_PACK = "pack"
        const val KEY_MODE = "mode"
        const val KEY_SINGLE_SCENE = "single_scene"

        const val OUT_DONE = "done"
        const val OUT_TOTAL = "total"
        const val OUT_SCENE = "scene"
        const val OUT_ERROR = "error"
        private const val NOTIF_BASE_ID = 52_000
    }
}
