package pl.pogodnik.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.domain.model.AddCityResult.Companion.MAX_SAVED_CITIES
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.WeatherModelIdSerializer

/** Wynik importu pliku ustawień — [skipped] to czytelne opisy pominiętych lub zastąpionych elementów. */
sealed interface SettingsImportResult {
    data class Imported(val cities: Int, val studioConfigs: Int, val skipped: List<String>) : SettingsImportResult
    data class Rejected(val reason: String) : SettingsImportResult
}

/**
 * Eksport/import ustawień, miast i Widget Studio do jednego pliku JSON (przeniesienie danych przy zmianie
 * podpisu APK, np. `debug` → wydanie, kiedy Android wymaga odinstalowania aplikacji).
 *
 * Plik nie zawiera diagnostyki ani kluczy API (te żyją poza DataStore). Powiązania `appWidgetId → konfiguracja`
 * Studio nie są eksportowane — identyfikatory widżetów nie przetrwają reinstalacji; przy imporcie zachowujemy
 * tylko istniejące powiązania z konfiguracjami obecnymi w pliku.
 */
class SettingsArchive(
    private val settingsStore: DataStore<Preferences>,
    private val citiesStore: DataStore<Preferences>,
    private val studioStore: DataStore<Preferences>,
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    suspend fun export(): String {
        val settings = settingsStore.data.first()[SETTINGS_KEY]?.decodeOrNull(AppSettings.serializer()) ?: AppSettings()
        val cities = citiesStore.data.first()[CITIES_KEY]?.decodeOrNull(CitiesState.serializer()) ?: CitiesState()
        val studio = studioStore.data.first()[STUDIO_KEY]?.decodeOrNull(StudioState.serializer()) ?: StudioState()
        val root = buildJsonObject {
            put("format", FORMAT)
            put("formatVersion", FORMAT_VERSION)
            put("appVersion", appVersion)
            put("exportedAtEpochMillis", clock())
            put("settings", AppJson.encodeToJsonElement(AppSettings.serializer(), settings))
            put("cities", AppJson.encodeToJsonElement(CitiesState.serializer(), cities))
            put("studio", AppJson.encodeToJsonElement(StudioState.serializer(), studio.copy(bindings = emptyMap())))
        }
        return PrettyJson.encodeToString(JsonObject.serializer(), root)
    }

    suspend fun import(text: String): SettingsImportResult {
        val root = runCatching { AppJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: return SettingsImportResult.Rejected("To nie jest plik ustawień Pogodnika (niepoprawny JSON).")
        if (root["format"]?.jsonPrimitive?.contentOrNull !in setOf(FORMAT, LEGACY_FORMAT)) {
            return SettingsImportResult.Rejected("To nie jest plik ustawień Pogodnika.")
        }
        val version = root["formatVersion"]?.jsonPrimitive?.intOrNull
            ?: return SettingsImportResult.Rejected("Brak wersji formatu pliku.")
        if (version > FORMAT_VERSION) {
            return SettingsImportResult.Rejected("Plik pochodzi z nowszej wersji aplikacji (format $version) — zaktualizuj aplikację.")
        }
        if (version < 1) return SettingsImportResult.Rejected("Nieobsługiwana wersja formatu pliku ($version).")

        val skipped = mutableListOf<String>()
        val settings = root.section("settings", "ustawienia", AppSettings.serializer(), skipped)
        // Serializator modelu cicho zamienia wycofaną nazwę na ICON — tu zgłaszamy to użytkownikowi wprost.
        val rawModel = (root["settings"] as? JsonObject)?.get("preferredModel")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        if (settings != null && rawModel != null && WeatherModelIdSerializer.byName(rawModel) == null) {
            skipped += "ustawienia: model „$rawModel” nie jest już dostępny — ustawiono ${settings.preferredModel.name}"
        }
        val cities = root.section("cities", "miasta", CitiesState.serializer(), skipped)
        val studio = root.section("studio", "Widget Studio", StudioState.serializer(), skipped)
        if (settings == null && cities == null && studio == null) {
            return SettingsImportResult.Rejected("Plik nie zawiera żadnych danych do odtworzenia.")
        }

        settings?.let { s -> settingsStore.edit { it[SETTINGS_KEY] = AppJson.encodeToString(AppSettings.serializer(), s) } }
        cities?.let { raw ->
            // Ręcznie edytowany plik: bez duplikatów i nie więcej niż limit zapisanych miast.
            val saved = raw.saved.distinctBy { it.id }
            if (saved.size > MAX_SAVED_CITIES) skipped += "miasta: zaimportowano pierwsze $MAX_SAVED_CITIES z ${saved.size}"
            val c = raw.copy(saved = saved.take(MAX_SAVED_CITIES))
            val valid = c.copy(activeCityId = c.activeCityId?.takeIf { id -> id == c.currentLocation?.id || c.saved.any { it.id == id } })
            citiesStore.edit { it[CITIES_KEY] = AppJson.encodeToString(CitiesState.serializer(), valid) }
        }
        studio?.let { imported ->
            studioStore.edit { prefs ->
                val current = prefs[STUDIO_KEY]?.decodeOrNull(StudioState.serializer()) ?: StudioState()
                val ids = imported.configs.map { it.id }.toSet()
                val merged = StudioState(configs = imported.configs, bindings = current.bindings.filterValues { it in ids })
                prefs[STUDIO_KEY] = AppJson.encodeToString(StudioState.serializer(), merged)
            }
        }
        return SettingsImportResult.Imported(
            cities = cities?.let { minOf(it.saved.distinctBy { c -> c.id }.size, MAX_SAVED_CITIES) + (if (it.currentLocation != null) 1 else 0) } ?: 0,
            studioConfigs = studio?.configs?.size ?: 0,
            skipped = skipped,
        )
    }

    /**
     * Sekcja pliku: brak lub błąd → `null` i wpis w [skipped]; wartości nieznane tej wersji (np. wycofany model
     * pogody, nowe pola) są tolerancyjnie zastępowane domyślnymi, co też odnotowujemy.
     */
    private fun <T> JsonObject.section(key: String, label: String, serializer: KSerializer<T>, skipped: MutableList<String>): T? {
        val element: JsonElement = this[key] ?: return null.also { skipped += "$label: brak w pliku" }
        val value = runCatching { AppJson.decodeFromJsonElement(serializer, element) }.getOrNull()
            ?: return null.also { skipped += "$label: uszkodzone dane — pominięto" }
        if (runCatching { StrictJson.decodeFromJsonElement(serializer, element) }.isFailure) {
            skipped += "$label: część wartości nieobsługiwana w tej wersji — zastąpiono domyślnymi"
        }
        return value
    }

    private fun <T> String.decodeOrNull(serializer: KSerializer<T>): T? = runCatching { AppJson.decodeFromString(serializer, this) }.getOrNull()

    companion object {
        const val FORMAT = "pogodnik-settings"
        /** Znacznik plików eksportowanych przed zmianą nazwy aplikacji (Pogoda Fold → Pogodnik). */
        const val LEGACY_FORMAT = "pogoda-fold-settings"
        const val FORMAT_VERSION = 1
        const val MIME_TYPE = "application/json"

        /** Te same klucze co w repozytoriach DataStore (`DataStoreSettingsRepository`, `DataStoreCityRepository`, `DataStoreStudioRepository`). */
        internal val SETTINGS_KEY = stringPreferencesKey("app_settings_json")
        internal val CITIES_KEY = stringPreferencesKey("cities_json")
        internal val STUDIO_KEY = stringPreferencesKey("studio_state_json")

        private val PrettyJson = Json(AppJson) { prettyPrint = true }
        private val StrictJson = Json { ignoreUnknownKeys = false; coerceInputValues = false; explicitNulls = false }

        fun suggestedFileName(dateIso: String) = "pogodnik-ustawienia-$dateIso.json"
    }
}
