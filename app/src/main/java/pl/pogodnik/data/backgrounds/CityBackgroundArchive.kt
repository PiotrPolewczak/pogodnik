package pl.pogodnik.data.backgrounds

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.pogodnik.data.net.AppJson

sealed interface CityBackgroundImportResult {
    data class Imported(val scenesCount: Int, val generatedWideCount: Int) : CityBackgroundImportResult
    data class Rejected(val reason: String) : CityBackgroundImportResult
}

/**
 * Bezpieczny eksport i import paczek `.zip` z tłami konkretnego miasta (zad. 4.3).
 *
 * Zabezpieczenia przy imporcie:
 * - odrzucenie ścieżek względnych (`..`, `/`, `\`) oraz kontrola `canonicalPath` (ochrona przed *Zip Slip*),
 * - limit liczby wpisów (≤ 40) i całkowitego rozmiaru po rozpakowaniu (≤ 15 MB — ochrona przed *zip bomb*),
 * - akceptacja wyłącznie `manifest.json` oraz plików `bg_<kategoria>_<day|night>[_w].webp`,
 * - każdy obraz pionowy jest dekodowany z limitem wymiarów i **przekodowany** ([CityImageProcessor.process]:
 *   wys. ≤ 1440 px, WebP q=80) razem z nowym kadrem `*_w.webp` — bajty z archiwum nigdy nie trafiają
 *   bezpośrednio do ekranu głównego ani do launchera (ochrona przed OOM przy ogromnych wymiarach),
 * - podmiana dopiero po pomyślnej walidacji całej paczki (w razie błędu nic nie jest zapisywane);
 *   sceny spoza importowanej paczki są usuwane, by nie mieszać starego i nowego zestawu.
 */
class CityBackgroundArchive(
    private val store: CityBackgroundStore,
    private val normalize: (source: File, portrait: File, wide: File) -> Unit = CityImageProcessor::process,
) {
    /** Pakuje wszystkie zapisane tła (i `manifest.json`) pary `(cityId, style)` do strumienia ZIP. */
    suspend fun exportZip(cityId: String, style: String, output: OutputStream): Int = withContext(Dispatchers.IO) {
        val dir = store.dirFor(cityId, style)
        val files = dir.listFiles()?.filter { it.isFile && isAllowedName(it.name) }?.sortedBy { it.name }.orEmpty()
        require(files.any { PORTRAIT_REGEX.matches(it.name) }) { "Brak zapisanych teł do wyeksportowania." }
        ZipOutputStream(output).use { zip ->
            files.forEach { file ->
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        files.count { PORTRAIT_REGEX.matches(it.name) }
    }

    suspend fun importZip(
        cityId: String,
        cityName: String,
        style: String,
        input: InputStream,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): CityBackgroundImportResult = withContext(Dispatchers.IO) {
        store.rootDir.mkdirs()
        val staging = File(store.rootDir, ".import-${System.nanoTime()}")
        staging.mkdirs()
        try {
            val stagingCanonical = staging.canonicalPath + File.separator
            var fileCount = 0
            var totalBytes = 0L
            val buffer = ByteArray(16 * 1024)

            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val rawName = entry.name
                    if (entry.isDirectory) {
                        return@withContext CityBackgroundImportResult.Rejected("Paczka nie może zawierać podkatalogów ($rawName).")
                    }
                    if (".." in rawName || "/" in rawName || "\\" in rawName) {
                        return@withContext CityBackgroundImportResult.Rejected("Niebezpieczna ścieżka w archiwum ($rawName) — import zablokowany.")
                    }
                    if (!isAllowedName(rawName)) {
                        return@withContext CityBackgroundImportResult.Rejected("Niedozwolony plik w archiwum: $rawName.")
                    }
                    fileCount++
                    if (fileCount > MAX_FILES) {
                        return@withContext CityBackgroundImportResult.Rejected("Archiwum zawiera za dużo plików (limit $MAX_FILES).")
                    }
                    val dest = File(staging, rawName)
                    if (!dest.canonicalPath.startsWith(stagingCanonical)) {
                        return@withContext CityBackgroundImportResult.Rejected("Niebezpieczna ścieżka docelowa ($rawName).")
                    }
                    dest.outputStream().use { out ->
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            totalBytes += read
                            if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                return@withContext CityBackgroundImportResult.Rejected("Rozpakowana paczka przekracza limit 15 MB.")
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    if (dest.length() == 0L) {
                        return@withContext CityBackgroundImportResult.Rejected("Plik $rawName w archiwum jest pusty.")
                    }
                    zip.closeEntry()
                }
            }

            val portraitFiles = staging.listFiles()?.filter { it.isFile && PORTRAIT_REGEX.matches(it.name) }.orEmpty()
            if (portraitFiles.isEmpty()) {
                return@withContext CityBackgroundImportResult.Rejected("Archiwum nie zawiera żadnych obrazów teł WebP.")
            }

            // Przekodowanie każdej sceny (z limitem wymiarów) i nowy kadr `*_w.webp` z przekodowanego portretu.
            val normalized = File(staging, "normalized").apply { mkdirs() }
            var generatedWide = 0
            for (portrait in portraitFiles) {
                val wideName = portrait.name.removeSuffix(".webp") + "_w.webp"
                if (!File(staging, wideName).isFile) generatedWide++
                runCatching { normalize(portrait, File(normalized, portrait.name), File(normalized, wideName)) }.onFailure {
                    return@withContext CityBackgroundImportResult.Rejected("Uszkodzony lub zbyt duży obraz ${portrait.name}: ${it.message}")
                }
            }

            // Odczyt opcjonalnego manifestu z paczki i przypisanie go do docelowego miasta i stylu.
            val importedManifest = File(staging, CityBackgroundStore.MANIFEST_FILE).takeIf { it.isFile }?.let { mf ->
                runCatching { AppJson.decodeFromString(CityBackgroundManifest.serializer(), mf.readText()) }.getOrNull()
            }
            val importedScenes = portraitFiles.mapNotNull { file ->
                val key = file.name.removePrefix("bg_").removeSuffix(".webp")
                BackgroundScene.fromKey(key)?.let { scene ->
                    scene.key to (importedManifest?.scenes?.get(scene.key) ?: CitySceneMeta(model = "imported"))
                }
            }.toMap()
            val pack = if (importedScenes.size > 6) CityBackgroundPack.FULL_18 else CityBackgroundPack.BASIC_6
            val finalManifest = CityBackgroundManifest(
                cityId = cityId,
                cityName = cityName,
                style = style,
                pack = pack,
                updatedAtEpochMillis = nowEpochMillis,
                scenes = importedScenes,
            )

            val targetDir = store.dirFor(cityId, style)
            targetDir.mkdirs()
            // Zestaw z paczki zastępuje poprzedni w całości (np. 6 scen po wcześniejszych 18).
            // Razem z zapisami wznawianych zadań kie.ai, żeby nie odebrać obrazu sprzed importu.
            targetDir.listFiles()?.filter {
                it.isFile && (ALLOWED_WEBP_REGEX.matches(it.name) || it.name.endsWith(CityBackgroundStore.PENDING_TASK_SUFFIX))
            }?.forEach { it.delete() }
            normalized.listFiles()?.filter { it.isFile && ALLOWED_WEBP_REGEX.matches(it.name) }?.forEach { file ->
                val target = File(targetDir, file.name)
                try {
                    Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
            store.writeManifest(finalManifest)
            CityBackgroundImportResult.Imported(scenesCount = importedScenes.size, generatedWideCount = generatedWide)
        } catch (e: Exception) {
            CityBackgroundImportResult.Rejected("Nie udało się odczytać archiwum ZIP: ${e.message}")
        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        const val MAX_FILES = 40
        const val MAX_UNCOMPRESSED_BYTES = 15L * 1024 * 1024
        const val ZIP_MIME_TYPE = "application/zip"

        private val CATEGORY_PATTERN =
            BackgroundScene.CATEGORIES.joinToString("|") { it.name.lowercase() }
        private val PORTRAIT_REGEX = Regex("^bg_($CATEGORY_PATTERN)_(day|night)\\.webp$")
        private val ALLOWED_WEBP_REGEX = Regex("^bg_($CATEGORY_PATTERN)_(day|night)(_w)?\\.webp$")

        fun isAllowedName(name: String): Boolean =
            name == CityBackgroundStore.MANIFEST_FILE || ALLOWED_WEBP_REGEX.matches(name)

        fun suggestedZipName(cityName: String, style: String): String =
            "pogodnik-tla-${CityBackgroundStore.safeSegment(cityName.lowercase())}-${CityBackgroundStore.safeSegment(style)}.zip"
    }
}
