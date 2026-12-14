package pl.pogodnik.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import pl.pogodnik.domain.notify.NotificationChannelId
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pl.pogodnik.R
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.RefreshDiagnostics
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.ChartStyle
import pl.pogodnik.domain.model.HomeCard
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WindUnit
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.format.WeatherFormat
import pl.pogodnik.ui.home.WeatherCard

private val THEME_LABELS = mapOf(
    AppTheme.LIGHT to "Jasny", AppTheme.DARK to "Ciemny", AppTheme.OLED to "OLED (czarny)",
    AppTheme.BLUE to "Niebieski", AppTheme.MONO to "Mono",
)
private val ICON_LABELS = mapOf(IconPackStyle.FILLED to "Wypełnione", IconPackStyle.LINE to "Kreskowe", IconPackStyle.MONOCHROME to "Mono")
private val CARD_LABELS = pl.pogodnik.ui.home.HOME_CARD_LABELS

/** Modele do wyboru w ustawieniach: tryb scalony, modele Open-Meteo i — tylko w wariancie `direct` — MET Norway. */
private val BASE_MODELS = listOfNotNull(
    WeatherModelId.MERGED, WeatherModelId.ICON_SEAMLESS, WeatherModelId.ECMWF_IFS, WeatherModelId.GFS_SEAMLESS,
    WeatherModelId.MET_NORWAY.takeIf { pl.pogodnik.BuildConfig.MET_NORWAY_ENABLED },
)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    diagnostics: RefreshDiagnostics = RefreshDiagnostics(),
    cities: List<pl.pogodnik.domain.model.SavedCity> = emptyList(),
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenStudio: () -> Unit = {},
    onOpenCityBackgrounds: () -> Unit = {},
    settingsArchive: pl.pogodnik.data.settings.SettingsArchive? = null,
    secretStore: pl.pogodnik.data.secrets.SecretStore? = null,
    onSettingsImported: suspend (Context) -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    ScreenScaffold(title = stringResource(R.string.ui_nav_settings), onBack = onBack) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                WeatherCard(stringResource(R.string.ui_settings_appearance)) {
                    Choice(THEME_LABELS.keys.toList(), settings.theme, { THEME_LABELS.getValue(it) }) { v -> onUpdate { it.copy(theme = v) } }
                    Choice(ICON_LABELS.keys.toList(), settings.iconPackStyle, { ICON_LABELS.getValue(it) }) { v -> onUpdate { it.copy(iconPackStyle = v) } }
                    Toggle(stringResource(R.string.ui_settings_weather_background), settings.weatherBackground) { v -> onUpdate { it.copy(weatherBackground = v) } }
                    if (settings.weatherBackground) {
                        val styles = remember { pl.pogodnik.ui.background.BackgroundStyles.available(context) }
                        if (styles.size > 1) {
                            Choice(styles, settings.backgroundStyle.takeIf { it in styles } ?: styles.first(), {
                                pl.pogodnik.ui.background.BackgroundStyles.LABELS[it] ?: it
                            }) { v -> onUpdate { it.copy(backgroundStyle = v) } }
                        }
                    }
                    OutlinedButton(onClick = onOpenCityBackgrounds, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.ui_city_backgrounds_title))
                    }
                    Toggle(stringResource(R.string.ui_settings_gray_charts), settings.grayscaleCharts) { v -> onUpdate { it.copy(grayscaleCharts = v) } }
                    Toggle(stringResource(R.string.ui_settings_readable), settings.readableMode) { v ->
                        // Tryb czytelności przełącza też wykres na okna 3 h (spec: „zagregowane okna 3h”).
                        onUpdate { it.copy(readableMode = v, chartStepHours = if (v) 3 else it.chartStepHours) }
                    }
                }
            }
            item {
                WeatherCard(stringResource(R.string.ui_settings_charts)) {
                    Choice(listOf(ChartStyle.LINE, ChartStyle.BAR), settings.chartStyle, { if (it == ChartStyle.LINE) "Liniowy" else "Słupkowy" }) { v ->
                        onUpdate { it.copy(chartStyle = v) }
                    }
                    Choice(listOf(1, 3), settings.chartStepHours, { "Krok $it h" }) { v -> onUpdate { it.copy(chartStepHours = v) } }
                    Choice(listOf(WindUnit.KMH, WindUnit.MS), settings.windUnit, { if (it == WindUnit.KMH) "km/h" else "m/s" }) { v ->
                        onUpdate { it.copy(windUnit = v) }
                    }
                }
            }
            item {
                WeatherCard(stringResource(R.string.ui_settings_source)) {
                    val selected = settings.preferredModel.takeIf { it in BASE_MODELS } ?: WeatherModelId.ICON_SEAMLESS
                    Choice(BASE_MODELS, selected, { it.displayName }) { v -> onUpdate { it.copy(preferredModel = v) } }
                    Text(stringResource(R.string.ui_settings_source_hint), style = MaterialTheme.typography.bodySmall)
                    Choice(listOf(30, 60, 120, 180), settings.refreshIntervalMinutes, { if (it < 60) "$it min" else "${it / 60} h" }) { v ->
                        onUpdate { it.copy(refreshIntervalMinutes = v) }
                    }
                }
            }
            item {
                WeatherCard(stringResource(R.string.ui_settings_cards)) {
                    val order = WeatherFormat.visibleCards(settings.cardOrder, emptySet())
                    order.forEachIndexed { index, card ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = card !in settings.hiddenCards,
                                onCheckedChange = { on ->
                                    onUpdate { s -> s.copy(hiddenCards = if (on) s.hiddenCards - card else s.hiddenCards + card) }
                                },
                            )
                            Text(CARD_LABELS.getValue(card), Modifier.weight(1f).padding(start = 8.dp))
                            TextButton(enabled = index > 0, onClick = { onUpdate { it.copy(cardOrder = order.moved(index, -1)) } }) { Text("↑") }
                            TextButton(enabled = index < order.lastIndex, onClick = { onUpdate { it.copy(cardOrder = order.moved(index, +1)) } }) { Text("↓") }
                        }
                    }
                }
            }
            item { AlertSettingsCard(settings, cities, onUpdate) }
            item { LockScreenCardSettings(settings, onUpdate) }
            item {
                WeatherCard(stringResource(R.string.ui_settings_diagnostics)) {
                    BackgroundDiagnostics(diagnostics, settings.refreshIntervalMinutes)
                    val ignoring = isIgnoringBatteryOptimizations(context)
                    Text(
                        stringResource(if (ignoring) R.string.ui_battery_unrestricted else R.string.ui_battery_restricted),
                        color = if (ignoring) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                        )
                    }) { Text(stringResource(R.string.ui_open_app_settings)) }
                }
            }
            item(key = "routing") { RoutingSettingsCard(settings, onUpdate, secretStore) }
            item { AdvancedSettingsCard(settings, onUpdate) }
            if (settingsArchive != null) item { SettingsBackupCard(settingsArchive, onSettingsImported) }
            item {
                OutlinedButton(onClick = onOpenStudio, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ui_studio_title)) }
            }
            item {
                OutlinedButton(onClick = onOpenAbout, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ui_about_title)) }
            }
        }
    }
}

private fun <T> List<T>.moved(index: Int, delta: Int): List<T> {
    val target = (index + delta).coerceIn(0, lastIndex)
    return toMutableList().apply { add(target, removeAt(index)) }
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

/**
 * Karta pogody na ekranie blokady (zad. 4.3). Włączenie prosi o zgodę na powiadomienia (Android 13+);
 * skrót otwiera ustawienia kanału, gdzie One UI pozwala wybrać widoczność na blokadzie.
 */
@Composable
private fun LockScreenCardSettings(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val context = LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) onUpdate { it.copy(lockScreenCardEnabled = true) }
    }
    WeatherCard(stringResource(R.string.ui_settings_lock_screen)) {
        Toggle(stringResource(R.string.ui_settings_lock_card), settings.lockScreenCardEnabled) { on ->
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (on && !granted) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                denied = false
                onUpdate { it.copy(lockScreenCardEnabled = on) }
            }
        }
        Text(stringResource(R.string.ui_settings_lock_card_hint), style = MaterialTheme.typography.bodySmall)
        if (denied) {
            Text(stringResource(R.string.ui_settings_lock_card_denied), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = {
            val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, NotificationChannelId.LOCK_SCREEN_CARD.rawId)
            runCatching { context.startActivity(intent) }.onFailure {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }) { Text(stringResource(R.string.ui_settings_lock_card_open)) }
    }
}

/** Diagnostyka zad. 5.1: kiedy ostatnio udało się odświeżyć w tle i ile cykli One UI pominęło. */
@Composable
private fun BackgroundDiagnostics(d: RefreshDiagnostics, intervalMinutes: Int) {
    val never = stringResource(R.string.ui_diag_never)
    fun time(epoch: Long?) = epoch?.let { WeatherFormat.dateTime(it) } ?: never
    Text(stringResource(R.string.ui_diag_interval, if (intervalMinutes < 60) "$intervalMinutes min" else "${intervalMinutes / 60} h"))
    Text(stringResource(R.string.ui_diag_last_success, time(d.lastSuccessEpochMillis)))
    Text(stringResource(R.string.ui_diag_last_attempt, time(d.lastAttemptEpochMillis)), style = MaterialTheme.typography.bodySmall)
    Text(
        stringResource(R.string.ui_diag_counts, d.missedRuns, d.failedRuns),
        style = MaterialTheme.typography.bodySmall,
        color = if (d.missedRuns > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (d.lastErrorSummary != null) {
        Text(
            stringResource(R.string.ui_diag_last_error, time(d.lastFailureEpochMillis), d.lastErrorSummary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
