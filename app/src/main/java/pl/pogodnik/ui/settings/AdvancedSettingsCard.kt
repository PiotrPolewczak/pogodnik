package pl.pogodnik.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import pl.pogodnik.data.location.NominatimClient
import pl.pogodnik.data.net.HttpsEndpoint
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.ui.home.WeatherCard

/** Ustawienia zaawansowane: adres serwera Nominatim (fallback kodów pocztowych i nazw punktów trasy). */
@Composable
internal fun AdvancedSettingsCard(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    var text by remember(settings.nominatimBaseUrl) { mutableStateOf(settings.nominatimBaseUrl) }
    val error = HttpsEndpoint.error(text)
    WeatherCard("Zaawansowane") {
        Text(
            "Serwer Nominatim (OpenStreetMap) — używany rzadko: kody pocztowe i nazwy miejscowości na trasie. " +
                "Pozostaw puste, aby użyć serwera domyślnego.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Adres serwera Nominatim (HTTPS)") },
            placeholder = { Text(NominatimClient.DEFAULT_BASE.toString()) },
            singleLine = true,
            isError = error != null,
            supportingText = { error?.let { Text(it) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = error == null && text.trim() != settings.nominatimBaseUrl,
                onClick = { onUpdate { it.copy(nominatimBaseUrl = text.trim()) } },
            ) { Text("Zapisz") }
            if (settings.nominatimBaseUrl.isNotEmpty()) {
                TextButton(onClick = { onUpdate { it.copy(nominatimBaseUrl = "") } }) { Text("Przywróć domyślny") }
            }
        }
    }
}
