package pl.pogodnik.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.pogodnik.data.settings.SettingsArchive
import pl.pogodnik.data.settings.SettingsImportResult
import pl.pogodnik.ui.home.WeatherCard

/** Kopia ustawień: eksport/import JSON przez systemowy wybór pliku (SAF) — bez dodatkowych uprawnień. */
@Composable
internal fun SettingsBackupCard(archive: SettingsArchive, onImported: suspend (Context) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(SettingsArchive.MIME_TYPE)) { uri ->
        if (uri != null) scope.launch { message = exportTo(context, archive, uri) }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            message = importFrom(context, archive, uri, onImported)
        }
    }

    WeatherCard("Kopia ustawień") {
        Text(
            "Ustawienia, miasta i układy Widget Studio w jednym pliku JSON — np. przed reinstalacją aplikacji. " +
                "Plik nie zawiera kluczy API. Po imporcie widżety Studio trzeba dodać ponownie.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                exportLauncher.launch(SettingsArchive.suggestedFileName(java.time.LocalDate.now().toString()))
            }, modifier = Modifier.weight(1f)) { Text("Eksportuj") }
            OutlinedButton(onClick = {
                importLauncher.launch(arrayOf(SettingsArchive.MIME_TYPE, "text/plain", "application/octet-stream"))
            }, modifier = Modifier.weight(1f)) { Text("Importuj") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private suspend fun exportTo(context: Context, archive: SettingsArchive, uri: Uri): String = runCatching {
    val json = archive.export()
    withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            ?: error("Nie można otworzyć pliku do zapisu")
    }
    "Zapisano kopię ustawień."
}.getOrElse { "Nie udało się zapisać kopii: ${it.message}" }

private suspend fun importFrom(context: Context, archive: SettingsArchive, uri: Uri, onImported: suspend (Context) -> Unit): String {
    val text = runCatching {
        withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readNBytes(MAX_FILE_BYTES + 1)
                require(bytes.size <= MAX_FILE_BYTES) { "plik jest za duży" }
                bytes.toString(Charsets.UTF_8)
            } ?: error("Nie można otworzyć pliku")
        }
    }.getOrElse { return "Nie udało się odczytać pliku: ${it.message}" }
    return when (val result = archive.import(text)) {
        is SettingsImportResult.Rejected -> result.reason
        is SettingsImportResult.Imported -> {
            onImported(context)
            buildString {
                append("Zaimportowano: miasta ${result.cities}, układy Studio ${result.studioConfigs}.")
                result.skipped.forEach { append("\n• ").append(it) }
            }
        }
    }
}

/** Prawdziwy plik ma kilka–kilkanaście KB; limit chroni przed wczytaniem przypadkowego dużego pliku. */
private const val MAX_FILE_BYTES = 1_000_000
