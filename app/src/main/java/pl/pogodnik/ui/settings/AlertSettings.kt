package pl.pogodnik.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import pl.pogodnik.R
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.ui.format.WeatherFormat
import pl.pogodnik.ui.home.WeatherCard
import pl.pogodnik.work.MorningBriefScheduler

private fun hasNotificationPermission(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/**
 * Alerty i poranny skrót (zad. 5.2). Włączenie dowolnej opcji prosi o zgodę na powiadomienia; przy odmowie
 * pokazujemy informację i przycisk do ustawień powiadomień aplikacji (spec: ścieżka odmowy `POST_NOTIFICATIONS`).
 */
@Composable
fun AlertSettingsCard(settings: AppSettings, cities: List<SavedCity>, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    val context = LocalContext.current
    var denied by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<((AppSettings) -> AppSettings)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        val change = pending
        pending = null
        if (granted && change != null) onUpdate(change)
    }
    /** Włączenie wymaga zgody; wyłączenie i zmiana progów — nie. */
    fun enable(on: Boolean, change: (AppSettings) -> AppSettings) {
        if (on && !hasNotificationPermission(context)) {
            pending = change
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onUpdate(change)
        }
    }

    WeatherCard(stringResource(R.string.ui_alerts_title)) {
        val anyOn = settings.imgwWarningAlertEnabled || settings.rainAlertEnabled || settings.stormAlertEnabled ||
            settings.iceAlertEnabled || settings.morningBriefEnabled
        if (denied || (anyOn && !hasNotificationPermission(context))) {
            Text(stringResource(R.string.ui_alerts_no_permission), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(stringResource(R.string.ui_alerts_open_notification_settings)) }
        }

        Text(stringResource(R.string.ui_alerts_city), style = MaterialTheme.typography.labelLarge)
        val activeLabel = stringResource(R.string.ui_alerts_city_active)
        Chips(listOf<SavedCity?>(null) + cities, cities.firstOrNull { it.id == settings.alertCityId }, { it?.name ?: activeLabel }) { c ->
            onUpdate { it.copy(alertCityId = c?.id) }
        }

        Switch(stringResource(R.string.ui_alerts_imgw), settings.imgwWarningAlertEnabled) { on -> enable(on) { it.copy(imgwWarningAlertEnabled = on) } }

        Switch(stringResource(R.string.ui_alerts_rain), settings.rainAlertEnabled) { on -> enable(on) { it.copy(rainAlertEnabled = on) } }
        if (settings.rainAlertEnabled) {
            Chips(listOf(0.2, 0.5, 1.0, 2.0), settings.rainAlertThresholdMm, { "od ${WeatherFormat.precipitation(it)}/h" }) { v -> onUpdate { it.copy(rainAlertThresholdMm = v) } }
            Chips(listOf(30, 60, 120), settings.rainAlertLeadMinutes, { if (it < 60) "$it min wcześniej" else "${it / 60} h wcześniej" }) { v ->
                onUpdate { it.copy(rainAlertLeadMinutes = v) }
            }
        }

        Switch(stringResource(R.string.ui_alerts_storm), settings.stormAlertEnabled) { on -> enable(on) { it.copy(stormAlertEnabled = on) } }
        if (settings.stormAlertEnabled) {
            Chips(listOf(500.0, 800.0, 1500.0), settings.stormAlertCapeThreshold, { "CAPE ≥ ${it.toInt()}" }) { v -> onUpdate { it.copy(stormAlertCapeThreshold = v) } }
        }

        Switch(stringResource(R.string.ui_alerts_ice), settings.iceAlertEnabled) { on -> enable(on) { it.copy(iceAlertEnabled = on) } }
        if (settings.iceAlertEnabled) {
            Chips(listOf(0.0, 1.0, 2.0), settings.iceAlertTempThresholdC, { "opad przy ≤ ${it.toInt()}°C" }) { v -> onUpdate { it.copy(iceAlertTempThresholdC = v) } }
        }

        Switch(stringResource(R.string.ui_alerts_quiet), settings.quietHoursEnabled) { on -> onUpdate { it.copy(quietHoursEnabled = on) } }
        if (settings.quietHoursEnabled) {
            Chips(listOf(20, 21, 22, 23), settings.quietHoursStartHour, { "od $it:00" }) { v -> onUpdate { it.copy(quietHoursStartHour = v) } }
            Chips(listOf(5, 6, 7, 8, 9), settings.quietHoursEndHour, { "do $it:00" }) { v -> onUpdate { it.copy(quietHoursEndHour = v) } }
            Text(stringResource(R.string.ui_alerts_quiet_hint), style = MaterialTheme.typography.bodySmall)
        }

        Switch(stringResource(R.string.ui_alerts_morning), settings.morningBriefEnabled) { on -> enable(on) { it.copy(morningBriefEnabled = on) } }
        if (settings.morningBriefEnabled) {
            Chips(listOf(5, 6, 7, 8, 9), settings.morningBriefHour, { "$it:" + "%02d".format(settings.morningBriefMinute) }) { v -> onUpdate { it.copy(morningBriefHour = v) } }
            Chips(listOf(0, 15, 30, 45), settings.morningBriefMinute, { ":%02d".format(it) }) { v -> onUpdate { it.copy(morningBriefMinute = v) } }
            if (pl.pogodnik.BuildConfig.EXACT_ALARMS_SUPPORTED) {
                Switch(stringResource(R.string.ui_alerts_exact), settings.morningBriefExactAlarm) { on ->
                    if (on && !MorningBriefScheduler.canUseExactAlarm(context)) {
                        // Android 14+: zgoda na dokładne alarmy w ustawieniach systemu; po powrocie przełącz ponownie.
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri()))
                        }
                    } else {
                        onUpdate { it.copy(morningBriefExactAlarm = on) }
                    }
                }
            }
            Text(stringResource(R.string.ui_alerts_morning_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Switch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> Chips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}
