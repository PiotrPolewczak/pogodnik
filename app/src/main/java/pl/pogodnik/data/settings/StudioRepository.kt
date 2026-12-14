package pl.pogodnik.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.domain.widget.StudioConfig
import pl.pogodnik.domain.widget.StudioRepository

/** Stan Widget Studio w jednym wpisie JSON: konfiguracje i mapa `appWidgetId → configId`. */
@Serializable
internal data class StudioState(
    val configs: List<StudioConfig> = emptyList(),
    val bindings: Map<Int, String> = emptyMap(),
)

class DataStoreStudioRepository(private val store: DataStore<Preferences>) : StudioRepository {
    private val state: Flow<StudioState> = store.data.map { prefs ->
        prefs[KEY]?.let { runCatching { AppJson.decodeFromString(StudioState.serializer(), it) }.getOrNull() } ?: StudioState()
    }

    override val configs: Flow<List<StudioConfig>> = state.map { it.configs }.distinctUntilChanged()

    private suspend fun update(transform: (StudioState) -> StudioState) {
        store.edit { prefs ->
            val current = prefs[KEY]?.let { runCatching { AppJson.decodeFromString(StudioState.serializer(), it) }.getOrNull() } ?: StudioState()
            prefs[KEY] = AppJson.encodeToString(StudioState.serializer(), transform(current))
        }
    }

    override suspend fun save(config: StudioConfig) = update { s ->
        val exists = s.configs.any { it.id == config.id }
        s.copy(configs = if (exists) s.configs.map { if (it.id == config.id) config else it } else s.configs + config)
    }

    override suspend fun delete(configId: String) = update { s ->
        s.copy(configs = s.configs.filterNot { it.id == configId }, bindings = s.bindings.filterValues { it != configId })
    }

    override suspend fun bind(appWidgetId: Int, configId: String) = update { it.copy(bindings = it.bindings + (appWidgetId to configId)) }

    override suspend fun unbind(appWidgetId: Int) = update { it.copy(bindings = it.bindings - appWidgetId) }

    override suspend fun configFor(appWidgetId: Int): StudioConfig? {
        val s = state.first()
        val id = s.bindings[appWidgetId] ?: return null
        return s.configs.firstOrNull { it.id == id }
    }

    override suspend fun widgetsUsing(configId: String): List<Int> = state.first().bindings.filterValues { it == configId }.keys.toList()

    private companion object {
        val KEY = SettingsArchive.STUDIO_KEY
    }
}
