package pl.pogodnik.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pl.pogodnik.BuildConfig
import pl.pogodnik.R
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.home.WeatherCard

/** Nota źródła danych; [licenseUrl] — tekst licencji lub warunków (otwierany w przeglądarce). */
data class Attribution(val source: String, val notice: String, val license: String, val licenseUrl: String? = null)

data class LibraryLicense(val name: String, val license: String)

/** Wymagane noty źródeł danych (spec: „Atrybucje źródeł danych i licencje”). */
object Attributions {
    val dataSources: List<Attribution> = listOfNotNull(
        Attribution(
            "IMGW-PIB",
            "Źródłem pochodzenia danych jest Instytut Meteorologii i Gospodarki Wodnej – Państwowy Instytut Badawczy. " +
                "Dane Instytutu Meteorologii i Gospodarki Wodnej – Państwowego Instytutu Badawczego zostały przetworzone " +
                "(dopasowanie ostrzeżeń do powiatów, wybór najbliższej stacji synoptycznej).",
            "Dane publiczne IMGW-PIB",
            "https://danepubliczne.imgw.pl/",
        ),
        Attribution("Open-Meteo", "Weather data by Open-Meteo.com (modele ICON, ECMWF IFS, GFS, Air Quality).", "CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/"),
        Attribution("MET Norway", "Dane prognozy: MET Norway (api.met.no) — model do wyboru, w porównaniu modeli i w trybie scalonym.", "CC BY 4.0", "https://creativecommons.org/licenses/by/4.0/")
            .takeIf { BuildConfig.MET_NORWAY_ENABLED },
        Attribution("GIOŚ", "Źródło danych: GIOŚ - EKOINFONET (jakość powietrza z najbliższej stacji pomiarowej, z czasem pomiaru).", "CC BY 4.0 (regulamin GIOŚ)", "https://powietrze.gios.gov.pl/pjp/content/terms_of_service"),
        Attribution("GUGiK — PRG", "Granice powiatów: Państwowy Rejestr Granic, źródło: GUGiK.", "Dane otwarte GUGiK", "https://www.geoportal.gov.pl/"),
        Attribution("OpenStreetMap / Nominatim", "© OpenStreetMap contributors.", "ODbL 1.0", "https://www.openstreetmap.org/copyright"),
        Attribution("Windy / Airly", "Mapy otwierane w karcie przeglądarki na stronach windy.com i airly.org, na warunkach tych serwisów.", "Warunki serwisów"),
        Attribution("OpenRouteService", "Trasy przejazdu (gdy wybrany, własny klucz użytkownika): © openrouteservice by HeiGIT | Data from OpenStreetMap.", "Warunki HeiGIT / ODbL 1.0", "https://openrouteservice.org/"),
        Attribution("OSRM", "Trasy przejazdu (gdy wybrany): własny serwer OSRM użytkownika, dane © OpenStreetMap contributors.", "BSD-2 / ODbL 1.0", "https://www.openstreetmap.org/copyright"),
        Attribution("Tła pogodowe", "Ilustracje wygenerowane modelem Z-Image (Tongyi-MAI, Apache-2.0) przez kie.ai; pochodzenie i prompty w ASSETS-LICENSE.md.", "CC0 1.0", "https://creativecommons.org/publicdomain/zero/1.0/"),
        Attribution("Tła dla miast (kie.ai)", "Opcjonalnie, z własnym kluczem użytkownika: obrazy AI generowane na koncie kie.ai użytkownika (Nano Banana 2 / Z-Image) z zamkniętego opisu sceny i nazwy zapisanego miasta; zostają na telefonie.", "Regulamin kie.ai i warunki modelu", "https://kie.ai/terms-of-use"),
    )

    val libraries: List<LibraryLicense> = listOf(
        LibraryLicense("AndroidX (Compose, Material 3, Lifecycle, DataStore, WorkManager, Window, Browser / Custom Tabs)", "Apache License 2.0"),
        LibraryLicense("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache License 2.0"),
        LibraryLicense("OkHttp", "Apache License 2.0"),
    )
}

const val APACHE_LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"

/** Brak przeglądarki (np. profil ograniczony) nie może wywrócić ekranu. */
private fun UriHandler.openSafely(url: String) {
    runCatching { openUri(url) }
}

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    settings: pl.pogodnik.domain.model.AppSettings = pl.pogodnik.domain.model.AppSettings(),
    onUpdate: ((pl.pogodnik.domain.model.AppSettings) -> pl.pogodnik.domain.model.AppSettings) -> Unit = {},
    distribution: pl.pogodnik.distribution.Distribution? = null,
) {
    ScreenScaffold(title = stringResource(R.string.ui_about_title), onBack = onBack) {
        LazyColumn(
            Modifier.testTag("about_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                WeatherCard(stringResource(R.string.app_name)) {
                    Text(stringResource(R.string.ui_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, BuildConfig.BUILD_DATE))
                    Text(stringResource(R.string.ui_about_privacy), style = MaterialTheme.typography.bodySmall)
                    val uri = LocalUriHandler.current
                    TextButton(onClick = { uri.openSafely(BuildConfig.PRIVACY_URL) }) { Text("Polityka prywatności") }
                    TextButton(onClick = { uri.openSafely(BuildConfig.REPO_URL) }) { Text("Kod źródłowy na GitHubie") }
                    TextButton(onClick = { uri.openSafely(APACHE_LICENSE_URL) }) { Text("Licencja aplikacji: Apache License 2.0") }
                }
            }
            item { distribution?.AboutSection(settings, onUpdate) ?: ChangelogCard() }
            item { Text(stringResource(R.string.ui_about_sources), style = MaterialTheme.typography.titleMedium) }
            items(Attributions.dataSources) { a ->
                WeatherCard(a.source) {
                    Text(a.notice, style = MaterialTheme.typography.bodyMedium)
                    val uri = LocalUriHandler.current
                    if (a.licenseUrl != null) {
                        TextButton(onClick = { uri.openSafely(a.licenseUrl) }) { Text(a.license, style = MaterialTheme.typography.labelMedium) }
                    } else {
                        Text(a.license, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { Text(stringResource(R.string.ui_about_libraries), style = MaterialTheme.typography.titleMedium) }
            items(Attributions.libraries) { l ->
                Text("${l.name} — ${l.license}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
