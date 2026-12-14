package pl.pogodnik.ui.route

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import pl.pogodnik.data.route.RoutePlanResult
import pl.pogodnik.data.route.RouteSample
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.format.WeatherFormat
import pl.pogodnik.ui.home.WeatherCard
import pl.pogodnik.ui.icons.WeatherIcon

private val PL = Locale.forLanguageTag("pl")
private val DAY = DateTimeFormatter.ofPattern("EEE d.MM", PL)

/** Ekran „Pogoda na trasie” (zad. 8.2): link z Google Maps, wyjazd, przerwy i prognoza dla punktów co ≤ 1 h. */
@Composable
fun RouteScreen(
    state: RouteUiState,
    vm: RouteViewModel,
    onBack: () -> Unit,
    nowEpochMillis: Long = System.currentTimeMillis(),
    /** Atrybucja wymagana przez dostawcę tras (OpenRouteService); `null` dla własnego OSRM. */
    routingAttribution: String? = null,
    onConfigureRouting: () -> Unit = {},
) {
    ScreenScaffold(title = "Pogoda na trasie", onBack = onBack) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val twoPane = maxWidth >= 600.dp
            if (twoPane) {
                Row(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.weight(0.42f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        inputs(state, vm, nowEpochMillis)
                    }
                    LazyColumn(Modifier.weight(0.58f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        results(state, vm, routingAttribution, onConfigureRouting)
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    inputs(state, vm, nowEpochMillis)
                    results(state, vm, routingAttribution, onConfigureRouting)
                }
            }
        }
    }
    (state.result as? RoutePlanResult.Ambiguous)?.let { a ->
        AlertDialog(
            onDismissRequest = vm::dismissAmbiguity,
            title = { Text("Którą miejscowość „${a.query}”?") },
            text = {
                Column {
                    a.candidates.forEach { c ->
                        Text(
                            listOfNotNull(c.name, c.region).joinToString(", "),
                            Modifier.fillMaxWidth().clickable { vm.choose(a.stopIndex, c) }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::dismissAmbiguity) { Text("Anuluj") } },
        )
    }
}

private fun LazyListScope.inputs(state: RouteUiState, vm: RouteViewModel, nowEpochMillis: Long) {
    item(key = "link") {
        WeatherCard("Trasa") {
            OutlinedTextField(
                value = state.input,
                onValueChange = vm::setInput,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Link trasy z Google Maps") },
                minLines = 2,
            )
            Text(
                "W Google Maps wyznacz trasę i wybierz „Udostępnij” → Pogodnik, albo wklej link tutaj.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    item(key = "departure") {
        WeatherCard("Wyjazd") {
            val d = state.departure
            val today = Instant.ofEpochMilli(nowEpochMillis).atZone(WeatherFormat.ZONE).toLocalDate()
            Chips {
                FilterChip(d.now, { vm.setDeparture(d.copy(now = true)) }, { Text("Teraz") })
                (0..6).forEach { off ->
                    val label = when (off) {
                        0 -> "Dziś"
                        1 -> "Jutro"
                        else -> DAY.format(today.plusDays(off.toLong()))
                    }
                    FilterChip(!d.now && d.dayOffset == off, { vm.setDeparture(d.copy(now = false, dayOffset = off)) }, { Text(label) })
                }
            }
            if (!d.now) {
                Chips {
                    (4..23).forEach { h -> FilterChip(d.hour == h, { vm.setDeparture(d.copy(hour = h)) }, { Text("$h:00") }) }
                }
                Chips {
                    listOf(0, 15, 30, 45).forEach { m -> FilterChip(d.minute == m, { vm.setDeparture(d.copy(minute = m)) }, { Text(":%02d".format(m)) }) }
                }
            }
        }
    }
    item(key = "breaks") {
        WeatherCard("Przerwy") {
            state.breaks.forEach { b ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Po ${b.afterDrivingMinutes / 60} h jazdy: ${b.durationMinutes} min", Modifier.weight(1f))
                    TextButton(onClick = { vm.removeBreak(b) }) { Text("Usuń") }
                }
            }
            var after by rememberSaveable { mutableIntStateOf(2) }
            var length by rememberSaveable { mutableIntStateOf(30) }
            Chips { (1..6).forEach { h -> FilterChip(after == h, { after = h }, { Text("po $h h") }) } }
            Chips { listOf(15, 30, 45, 60).forEach { m -> FilterChip(length == m, { length = m }, { Text("$m min") }) } }
            TextButton(onClick = { vm.addBreak(after, length) }) { Text("Dodaj przerwę") }
        }
    }
    item(key = "go") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::plan, enabled = state.input.isNotBlank() && !state.loading, modifier = Modifier.fillMaxWidth()) {
                Text("Sprawdź pogodę na trasie")
            }
            Text(
                "Czasy przejazdu są orientacyjne (bez korków na żywo); prognoza dla godziny dotarcia do punktu.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun LazyListScope.results(state: RouteUiState, vm: RouteViewModel, attribution: String?, onConfigureRouting: () -> Unit) {
    if (state.loading) {
        item(key = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        return
    }
    when (val r = state.result) {
        is RoutePlanResult.Failure -> item(key = "error") {
            WeatherCard(null) {
                Text(r.reason.message, color = MaterialTheme.colorScheme.error)
                if (r.reason == RoutePlanResult.Reason.ROUTING_UNAVAILABLE || r.reason == RoutePlanResult.Reason.WEATHER_UNAVAILABLE) {
                    TextButton(onClick = vm::plan) { Text("Spróbuj ponownie") }
                }
                if (r.reason == RoutePlanResult.Reason.ROUTING_NOT_CONFIGURED || r.reason == RoutePlanResult.Reason.ROUTING_KEY_REJECTED) {
                    TextButton(onClick = onConfigureRouting) { Text("Skonfiguruj dostawcę tras") }
                }
            }
        }
        is RoutePlanResult.Success -> {
            item(key = "summary") {
                val arrival = r.samples.last().etaEpochSeconds
                WeatherCard(r.stopNames.joinToString(" → ")) {
                    Text(
                        "%.0f km · %s jazdy · przyjazd %s".format(PL, r.distanceKm, duration(r.drivingSeconds), dayTime(arrival)),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    hazards(r.samples).takeIf { it.isNotEmpty() }?.let {
                        Text("Uwaga: ${it.joinToString(", ")}", color = MaterialTheme.colorScheme.error)
                    }
                    attribution?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(r.samples, key = { it.drivingSeconds }) { SampleRow(it) }
        }
        else -> Unit
    }
}

@Composable
private fun SampleRow(s: RouteSample) {
    val w = s.weather
    val label = "${dayTime(s.etaEpochSeconds)} ${s.placeName.orEmpty()}: " +
        (w?.let { "${WeatherFormat.temperature(it.temperatureC)}, ${it.weatherCode.polishDescription}, opad ${WeatherFormat.precipitation(it.precipitationMm)}" } ?: "brak prognozy")
    WeatherCard(null, Modifier.semantics { contentDescription = label }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(72.dp)) {
                Text(WeatherFormat.hour(s.etaEpochSeconds), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (s.drivingSeconds == 0L) "start" else "+${duration(s.drivingSeconds)}", style = MaterialTheme.typography.labelSmall)
            }
            if (w != null) WeatherIcon(w.weatherCode.category, w.isDay, contentDescription = null, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(s.placeName ?: "—", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                if (w != null) {
                    Text(
                        listOfNotNull(
                            w.weatherCode.polishDescription,
                            w.precipitationMm.takeIf { it >= 0.1 }?.let { "${WeatherFormat.precipitation(it)}/h" },
                            w.windGustKmh?.takeIf { it >= 40 }?.let { "porywy ${it.toInt()} km/h" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(w?.let { WeatherFormat.temperature(it.temperatureC) } ?: "—", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

/** Zjawiska wymagające uwagi kierowcy na trasie. */
internal fun hazards(samples: List<RouteSample>): List<String> = buildList {
    val w = samples.mapNotNull { it.weather }
    if (w.any { it.weatherCode.code in 95..99 }) add("burze")
    if (w.any { it.weatherCode.code in setOf(56, 57, 66, 67) || (it.temperatureC <= 0.5 && it.precipitationMm >= 0.1) }) add("ryzyko gołoledzi")
    if (w.any { it.weatherCode.code in 71..86 && it.weatherCode.code !in 80..82 }) add("śnieg")
    if (w.any { (it.windGustKmh ?: 0.0) >= 60 }) add("silny wiatr")
    if (w.any { it.weatherCode.code in 45..48 }) add("mgła")
}

private fun duration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return when {
        h > 0 && m == 0L -> "$h h"
        h > 0 -> "$h h ${"%02d".format(m)} min"
        else -> "$m min"
    }
}

private fun dayTime(epochSeconds: Long): String {
    val z = Instant.ofEpochSecond(epochSeconds).atZone(WeatherFormat.ZONE)
    return "${DAY.format(z)} ${WeatherFormat.hour(epochSeconds)}"
}

@Composable
private fun Chips(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
