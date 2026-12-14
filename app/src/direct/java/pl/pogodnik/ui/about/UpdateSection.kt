package pl.pogodnik.ui.about

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import pl.pogodnik.BuildConfig
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.ui.home.WeatherCard
import pl.pogodnik.update.ApkInstaller
import pl.pogodnik.update.DownloadResult
import pl.pogodnik.update.UpdateCheck
import pl.pogodnik.update.UpdateRepository
import pl.pogodnik.update.UpdateValidation

/** Wersja, aktualizacje OTA i historia zmian (zad. 9.1). */
@Composable
fun UpdateSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, updates: UpdateRepository?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var urlText by remember(settings.updateManifestUrl) { mutableStateOf(settings.updateManifestUrl) }
    var check by remember { mutableStateOf<UpdateCheck?>(null) }
    var busy by remember { mutableStateOf(false) }
    var installMessage by remember { mutableStateOf<String?>(null) }
    val effectiveUrl = settings.updateManifestUrl.ifBlank { BuildConfig.OTA_MANIFEST_URL }

    WeatherCard("Aktualizacje") {
        OutlinedTextField(
            value = urlText,
            onValueChange = { urlText = it },
            label = { Text("Adres update.json (HTTPS)") },
            placeholder = { Text(BuildConfig.OTA_MANIFEST_URL.ifBlank { "https://raw.githubusercontent.com/…/update.json" }) },
            singleLine = true,
            isError = urlText.isNotBlank() && UpdateValidation.manifestUrlError(urlText) != null,
            supportingText = { urlText.takeIf { it.isNotBlank() }?.let(UpdateValidation::manifestUrlError)?.let { Text(it) } },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            enabled = urlText.isBlank() || UpdateValidation.manifestUrlError(urlText) == null,
            onClick = { onUpdate { it.copy(updateManifestUrl = urlText.trim()) } },
        ) { Text("Zapisz adres") }

        Button(enabled = updates != null && !busy, onClick = {
            scope.launch {
                busy = true
                installMessage = null
                check = updates?.check(effectiveUrl)
                busy = false
            }
        }) { Text(if (busy) "Sprawdzam…" else "Sprawdź aktualizacje") }

        when (val c = check) {
            UpdateCheck.NotConfigured -> Text("Nie ustawiono adresu repozytorium z aktualizacjami.", style = MaterialTheme.typography.bodySmall)
            is UpdateCheck.InvalidUrl -> Text(c.message, color = MaterialTheme.colorScheme.error)
            is UpdateCheck.Error -> Text(c.message, color = MaterialTheme.colorScheme.error)
            is UpdateCheck.UpToDate -> Text("Masz najnowszą wersję (${BuildConfig.VERSION_NAME}).")
            is UpdateCheck.Available -> {
                Text("Dostępna wersja ${c.manifest.versionName}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (c.manifest.notes.isNotBlank()) Text(c.manifest.notes)
                Button(enabled = !busy, onClick = {
                    if (!ApkInstaller.canInstall(context)) {
                        // Android: zgoda „Instalowanie nieznanych aplikacji” dla Pogodnika.
                        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
                        return@Button
                    }
                    scope.launch {
                        busy = true
                        installMessage = "Pobieram i sprawdzam podpis…"
                        installMessage = when (val r = updates?.download(c.manifest)) {
                            is DownloadResult.Ready -> runCatching { ApkInstaller.install(context, r.apk); "Zatwierdź instalację w oknie systemu." }
                                .getOrElse { "Nie udało się uruchomić instalatora (${it.message})." }
                            is DownloadResult.Rejected -> r.reason.message
                            null -> null
                        }
                        busy = false
                    }
                }) { Text("Pobierz i zainstaluj") }
            }
            null -> Unit
        }
        installMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    val upcoming = (check as? UpdateCheck.Available)?.manifest
    ChangelogCard(upcoming?.versionName, upcoming?.notes.orEmpty())
}
