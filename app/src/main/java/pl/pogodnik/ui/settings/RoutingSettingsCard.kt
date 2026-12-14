package pl.pogodnik.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pl.pogodnik.data.net.HttpsEndpoint
import pl.pogodnik.data.secrets.SecretName
import pl.pogodnik.data.secrets.SecretStore
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.RoutingProviderId
import pl.pogodnik.ui.home.WeatherCard

/** Dostawca tras dla „Pogody na trasie”: OpenRouteService (klucz w [SecretStore]) albo własny OSRM (HTTPS). */
@Composable
internal fun RoutingSettingsCard(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    secrets: SecretStore?,
) {
    val scope = rememberCoroutineScope()
    var hasKey by remember { mutableStateOf(false) }
    val keyState = rememberTextFieldState()
    var osrmText by remember(settings.osrmBaseUrl) { mutableStateOf(settings.osrmBaseUrl) }
    var message by remember { mutableStateOf<String?>(null) }
    // Edycja klucza czyści poprzedni komunikat („Zapisano klucz.” zostaje, bo zapis opróżnia pole).
    LaunchedEffect(keyState.text) { if (keyState.text.isNotEmpty()) message = null }
    LaunchedEffect(secrets) { hasKey = secrets?.contains(SecretName.OPENROUTESERVICE_API_KEY) == true }

    WeatherCard("Trasy (Pogoda na trasie)") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(RoutingProviderId.NONE to "Brak", RoutingProviderId.OPENROUTESERVICE to "OpenRouteService", RoutingProviderId.OSRM to "Własny OSRM")
                .forEach { (id, label) ->
                    FilterChip(selected = settings.routingProvider == id, onClick = { onUpdate { it.copy(routingProvider = id) } }, label = { Text(label) })
                }
        }
        when (settings.routingProvider) {
            RoutingProviderId.NONE -> Text(
                "Do wyznaczania tras potrzebny jest dostawca: darmowy klucz OpenRouteService (account.heigit.org) albo własny serwer OSRM.",
                style = MaterialTheme.typography.bodySmall,
            )
            RoutingProviderId.OPENROUTESERVICE -> {
                Text(
                    when {
                        hasKey -> "Klucz zapisany na tym urządzeniu (zaszyfrowany, poza kopią zapasową i eksportem)."
                        pl.pogodnik.BuildConfig.DEV_ORS_API_KEY.isNotBlank() -> "Build deweloperski: używany klucz z pliku .ors_api_key. Możesz zapisać własny."
                        else -> "Wklej darmowy klucz z account.heigit.org (limit 2000 tras dziennie)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedSecureTextField(
                    state = keyState,
                    label = { Text(if (hasKey) "Nowy klucz OpenRouteService" else "Klucz OpenRouteService") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = secrets != null && keyState.text.isNotBlank(), onClick = {
                        scope.launch {
                            secrets?.set(SecretName.OPENROUTESERVICE_API_KEY, keyState.text.toString())
                            keyState.clearText()
                            hasKey = true
                            message = "Zapisano klucz."
                        }
                    }) { Text("Zapisz klucz") }
                    if (hasKey) {
                        TextButton(onClick = {
                            scope.launch {
                                secrets?.remove(SecretName.OPENROUTESERVICE_API_KEY)
                                hasKey = false
                                message = "Usunięto klucz."
                            }
                        }) { Text("Usuń klucz") }
                    }
                }
                Text("© openrouteservice by HeiGIT | Data from OpenStreetMap", style = MaterialTheme.typography.labelSmall)
            }
            RoutingProviderId.OSRM -> {
                val error = HttpsEndpoint.error(osrmText)
                OutlinedTextField(
                    value = osrmText,
                    onValueChange = { osrmText = it },
                    label = { Text("Adres serwera OSRM (HTTPS)") },
                    placeholder = { Text("https://osrm.example.org/") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = { error?.let { Text(it) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    enabled = error == null && osrmText.isNotBlank() && osrmText.trim() != settings.osrmBaseUrl,
                    onClick = { onUpdate { it.copy(osrmBaseUrl = osrmText.trim()) } },
                ) { Text("Zapisz adres") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
