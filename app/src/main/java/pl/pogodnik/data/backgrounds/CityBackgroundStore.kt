package pl.pogodnik.data.backgrounds

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherIconCategory

/** Pojedyncza scena tła (kategoria pogody × pora dnia). */
data class BackgroundScene(
    val category: WeatherIconCategory,
    val isDay: Boolean,
) {
    init {
        require(category != WeatherIconCategory.UNKNOWN) { "Kategoria UNKNOWN nie ma własnej sceny" }
    }

    val key: String get() = "${category.name.lowercase()}_${if (isDay) "day" else "night"}"
    val fileName: String get() = "bg_${key}.webp"
    val wideFileName: String get() = "bg_${key}_w.webp"

    companion object {
        val CATEGORIES: List<WeatherIconCategory> =
            WeatherIconCategory.entries.filter { it != WeatherIconCategory.UNKNOWN }

        val ALL: List<BackgroundScene> =
            CATEGORIES.flatMap { cat -> listOf(BackgroundScene(cat, true), BackgroundScene(cat, false)) }

        val SAMPLE: BackgroundScene = BackgroundScene(WeatherIconCategory.CLEAR, isDay = true)

        val BASIC_6: List<BackgroundScene> = listOf(
            BackgroundScene(WeatherIconCategory.CLEAR, true),
            BackgroundScene(WeatherIconCategory.CLEAR, false),
            BackgroundScene(WeatherIconCategory.OVERCAST, true),
            BackgroundScene(WeatherIconCategory.OVERCAST, false),
            BackgroundScene(WeatherIconCategory.RAIN, true),
            BackgroundScene(WeatherIconCategory.SNOW, true),
        )

        fun fromKey(key: String): BackgroundScene? {
            val isDay = when {
                key.endsWith("_day") -> true
                key.endsWith("_night") -> false
                else -> return null
            }
            val catName = key.removeSuffix(if (isDay) "_day" else "_night").uppercase()
            val cat = CATEGORIES.firstOrNull { it.name == catName } ?: return null
            return BackgroundScene(cat, isDay)
        }
    }
}

/** Pakiet scen generowanych dla miasta (spec `city-custom-backgrounds`). */
@Serializable
enum class CityBackgroundPack(val label: String) {
    BASIC_6("Podstawowy (6 scen)"),
    FULL_18("Pełny (18 scen)");

    val scenes: List<BackgroundScene>
        get() = when (this) {
            BASIC_6 -> BackgroundScene.BASIC_6
            FULL_18 -> BackgroundScene.ALL
        }
}

@Serializable
data class CitySceneMeta(
    val model: String = "z-image",
    val prompt: String = "",
    val taskId: String = "",
    val dateIso: String = "",
    val credits: Double? = null,
)

@Serializable
data class CityBackgroundManifest(
    val cityId: String,
    val cityName: String,
    val style: String,
    val pack: CityBackgroundPack = CityBackgroundPack.BASIC_6,
    val updatedAtEpochMillis: Long = 0L,
    val scenes: Map<String, CitySceneMeta> = emptyMap(),
)

/** Podsumowanie lokalnie zapisanego zestawu teł dla pary (miasto, styl). */
data class CityBackgroundSummary(
    val cityId: String,
    val cityName: String,
    val style: String,
    val pack: CityBackgroundPack,
    val availableScenes: Set<BackgroundScene>,
    val sizeBytes: Long,
    val updatedAtEpochMillis: Long,
) {
    val expectedCount: Int get() = pack.scenes.size
    val isComplete: Boolean get() = pack.scenes.all { it in availableScenes }
}

/**
 * Lokalny magazyn teł miejskich w `filesDir/city-backgrounds/<safeCityId>/<style>/`.
 * Katalog `city-backgrounds/` jest poza białą listą kopii zapasowej Androida (duże binaria, eksport ZIP).
 */
class CityBackgroundStore(val rootDir: File) {
    private val mutex = Mutex()
    private val _revision = MutableStateFlow(0L)

    /** Licznik zmian — UI i widżety obserwują go po wygenerowaniu, imporcie lub usunięciu tła. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyChanged() {
        _revision.update { it + 1 }
    }

    fun dirFor(cityId: String, style: String): File =
        File(File(rootDir, safeSegment(cityId)), safeSegment(style))

    fun manifestFileFor(cityId: String, style: String): File = File(dirFor(cityId, style), MANIFEST_FILE)

    fun fileFor(cityId: String, style: String, scene: BackgroundScene, wide: Boolean = false): File =
        File(dirFor(cityId, style), if (wide) scene.wideFileName else scene.fileName)

    /** Zwraca plik, jeśli istnieje i jest niepusty (szybki odczyt bez I/O JSON na potrzeby kaskady tła). */
    fun existingFile(cityId: String, style: String, scene: BackgroundScene, wide: Boolean = false): File? {
        val primary = fileFor(cityId, style, scene, wide)
        if (primary.isFile && primary.length() > 0L) return primary
        if (wide) {
            val portrait = fileFor(cityId, style, scene, wide = false)
            if (portrait.isFile && portrait.length() > 0L) return portrait
        }
        return null
    }

    fun existingScenes(cityId: String, style: String): Set<BackgroundScene> {
        val dir = dirFor(cityId, style)
        if (!dir.isDirectory) return emptySet()
        return BackgroundScene.ALL.filter { s ->
            val f = File(dir, s.fileName)
            f.isFile && f.length() > 0L
        }.toSet()
    }

    suspend fun readManifest(cityId: String, style: String): CityBackgroundManifest? = withContext(Dispatchers.IO) {
        val file = manifestFileFor(cityId, style)
        if (!file.isFile) return@withContext null
        runCatching { AppJson.decodeFromString(CityBackgroundManifest.serializer(), file.readText()) }.getOrNull()
    }

    suspend fun writeManifest(manifest: CityBackgroundManifest) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val target = manifestFileFor(manifest.cityId, manifest.style)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(AppJson.encodeToString(CityBackgroundManifest.serializer(), manifest))
            atomicMove(tmp, target)
        }
        notifyChanged()
    }

    /** Atomowo dopisuje ukończoną scenę do manifestu miasta (wznawianie po przerwaniu nie powtarza zapisanych scen). */
    suspend fun recordScene(
        cityId: String,
        cityName: String,
        style: String,
        pack: CityBackgroundPack,
        scene: BackgroundScene,
        meta: CitySceneMeta,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): CityBackgroundManifest = mutex.withLock {
        val updated = withContext(Dispatchers.IO) {
            val target = manifestFileFor(cityId, style)
            target.parentFile?.mkdirs()
            val current = if (target.isFile) {
                runCatching { AppJson.decodeFromString(CityBackgroundManifest.serializer(), target.readText()) }.getOrNull()
            } else {
                null
            }
            val next = (current ?: CityBackgroundManifest(cityId, cityName, style, pack)).copy(
                cityName = cityName,
                pack = pack,
                updatedAtEpochMillis = nowEpochMillis,
                scenes = (current?.scenes.orEmpty()) + (scene.key to meta),
            )
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(AppJson.encodeToString(CityBackgroundManifest.serializer(), next))
            atomicMove(tmp, target)
            next
        }
        notifyChanged()
        updated
    }

    suspend fun listSaved(): List<CityBackgroundSummary> = withContext(Dispatchers.IO) {
        if (!rootDir.isDirectory) return@withContext emptyList()
        val result = mutableListOf<CityBackgroundSummary>()
        rootDir.listFiles()?.filter { it.isDirectory }?.forEach { cityDir ->
            cityDir.listFiles()?.filter { it.isDirectory }?.forEach { styleDir ->
                val manifest = File(styleDir, MANIFEST_FILE).takeIf { it.isFile }?.let {
                    runCatching { AppJson.decodeFromString(CityBackgroundManifest.serializer(), it.readText()) }.getOrNull()
                }
                val scenes = BackgroundScene.ALL.filter { s ->
                    val f = File(styleDir, s.fileName)
                    f.isFile && f.length() > 0L
                }.toSet()
                if (scenes.isNotEmpty() || manifest != null) {
                    val bytes = styleDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    result += CityBackgroundSummary(
                        cityId = manifest?.cityId ?: cityDir.name,
                        cityName = manifest?.cityName ?: cityDir.name,
                        style = manifest?.style ?: styleDir.name,
                        pack = manifest?.pack ?: if (scenes.size > 6) CityBackgroundPack.FULL_18 else CityBackgroundPack.BASIC_6,
                        availableScenes = scenes,
                        sizeBytes = bytes,
                        updatedAtEpochMillis = manifest?.updatedAtEpochMillis ?: styleDir.lastModified(),
                    )
                }
            }
        }
        result.sortedWith(compareBy({ it.cityName.lowercase() }, { it.style }))
    }

    suspend fun delete(cityId: String, style: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            dirFor(cityId, style).deleteRecursively()
            // Usuń pusty katalog miasta, jeśli nie ma już żadnych stylów.
            val cityDir = File(rootDir, safeSegment(cityId))
            if (cityDir.isDirectory && cityDir.listFiles().isNullOrEmpty()) cityDir.delete()
        }
        notifyChanged()
    }

    /** Usuwa jedną scenę (portret + kadr widżetu) i jej wpis w manifeście — np. po zgłoszeniu obrazu AI. */
    suspend fun deleteScene(cityId: String, style: String, scene: BackgroundScene) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val portrait = fileFor(cityId, style, scene, wide = false)
            portrait.delete()
            fileFor(cityId, style, scene, wide = true).delete()
            // Zapis wznawianego zadania kie.ai — inaczej „Wygeneruj ponownie” odebrałby usunięty obraz.
            File(portrait.parentFile, "${portrait.name}$PENDING_TASK_SUFFIX").delete()
            val styleDir = dirFor(cityId, style)
            if (styleDir.listFiles()?.none { it.isFile && it.name.startsWith("bg_") && it.name.endsWith(".webp") } != false) {
                // Ostatnia scena: bez pustego wpisu „0/6” na liście zapisanych.
                styleDir.deleteRecursively()
                val cityDir = File(rootDir, safeSegment(cityId))
                if (cityDir.isDirectory && cityDir.listFiles().isNullOrEmpty()) cityDir.delete()
                return@withContext
            }
            val target = manifestFileFor(cityId, style)
            val current = target.takeIf { it.isFile }?.let {
                runCatching { AppJson.decodeFromString(CityBackgroundManifest.serializer(), it.readText()) }.getOrNull()
            }
            if (current != null) {
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(AppJson.encodeToString(CityBackgroundManifest.serializer(), current.copy(scenes = current.scenes - scene.key)))
                atomicMove(tmp, target)
            }
        }
        notifyChanged()
    }

    suspend fun deleteAllForCity(cityId: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            File(rootDir, safeSegment(cityId)).deleteRecursively()
        }
        notifyChanged()
    }

    private fun atomicMove(tmp: File, target: File) {
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val MANIFEST_FILE = "manifest.json"

        /** `<scena>.webp.task` — model i `taskId` zleconego zadania kie.ai do wznowienia (`CityBackgroundWorker`). */
        const val PENDING_TASK_SUFFIX = ".task"
        private val UNSAFE_CHARS = Regex("[^A-Za-z0-9._-]")

        /** Bezpieczna nazwa podkatalogu (nigdy pusta ani `..`). */
        fun safeSegment(raw: String): String {
            val cleaned = raw.trim().replace(UNSAFE_CHARS, "_").trim('.')
            return cleaned.take(64).ifBlank { "default" }
        }

        /**
         * Stabilny klucz katalogu teł dla miasta:
         * - dla zapisanego miasta: jego `id`,
         * - dla „Mojej lokalizacji” (`isCurrentLocation == true`): klucz oparty o znormalizowaną nazwę i kraj
         *   (np. `place-lodz-pl`), dzięki czemu wyjazd do innego miasta nie wyświetla tła poprzedniej miejscowości.
         */
        fun storageKey(city: SavedCity): String {
            if (!city.isCurrentLocation) return city.id
            val slug = CityPromptBuilder.normalizeKey(city.name).replace(' ', '-').ifBlank { "local" }
            val cc = city.countryCode.trim().lowercase().take(2).ifBlank { "pl" }
            return "place-$slug-$cc"
        }
    }
}
