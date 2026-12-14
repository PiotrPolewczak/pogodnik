package pl.pogodnik.data.cache

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import pl.pogodnik.data.net.AppJson

/**
 * Prosty magazyn plików JSON z atomowym zapisem (plik tymczasowy + rename).
 * Uszkodzony lub niezgodny plik jest traktowany jak brak danych, nigdy jako błąd aplikacji.
 */
class JsonFileStore<T>(
    private val directory: File,
    private val serializer: KSerializer<T>,
) {
    suspend fun read(key: String): T? = withContext(Dispatchers.IO) {
        val file = fileFor(key)
        if (!file.exists()) return@withContext null
        runCatching { AppJson.decodeFromString(serializer, file.readText()) }.getOrNull()
    }

    suspend fun write(key: String, value: T) = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val target = fileFor(key)
        val tmp = File(directory, target.name + ".tmp")
        tmp.writeText(AppJson.encodeToString(serializer, value))
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "Nie udało się zapisać ${target.name}" }
        }
    }

    suspend fun delete(key: String) = withContext(Dispatchers.IO) { fileFor(key).delete() }

    private fun fileFor(key: String): File =
        File(directory, key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")
}
