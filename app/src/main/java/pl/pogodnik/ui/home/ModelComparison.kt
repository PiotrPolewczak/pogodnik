package pl.pogodnik.ui.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.ui.format.WeatherFormat

/** Dane tabeli porównania modeli (czyste — testowane jednostkowo). */
object ModelComparison {
    val OFFSETS_H = listOf(0, 3, 6, 12, 24, 48)

    data class Row(val model: WeatherModelId, val temperatures: List<Double?>, val precipitation24hMm: Double?, val active: Boolean)

    fun rows(snapshot: WeatherSnapshot, nowEpochSeconds: Long): List<Row> {
        val hourStart = nowEpochSeconds - nowEpochSeconds % 3600
        val sources = snapshot.modelSeries.sortedBy { it.model.ordinal }.map { it.model to it.hours } +
            listOfNotNull((WeatherModelId.MERGED to snapshot.hourly).takeIf { snapshot.activeModel == WeatherModelId.MERGED })
        return sources.map { (model, hours) ->
            val byTime = hours.associateBy { it.epochSeconds }
            Row(
                model = model,
                // Bez interpolacji: brak punktu modelu w tej godzinie → „—”.
                temperatures = OFFSETS_H.map { byTime[hourStart + it * 3600L]?.temperatureC },
                precipitation24hMm = precipitationSum(hours, hourStart, hourStart + 24 * 3600L),
                active = model == snapshot.activeModel,
            )
        }
    }

    /** Opad w oknie z wagą odstępu do następnego punktu (punkty co 6 h niosą średnią mm/h). */
    fun precipitationSum(hours: List<HourlyForecast>, from: Long, until: Long): Double? {
        val sorted = hours.sortedBy { it.epochSeconds }
        val inside = sorted.indices.filter { sorted[it].epochSeconds in from until until }
        if (inside.isEmpty()) return null
        return inside.sumOf { i ->
            val next = sorted.getOrNull(i + 1)?.epochSeconds?.coerceAtMost(until) ?: (sorted[i].epochSeconds + 3600)
            sorted[i].precipitationMm * ((next - sorted[i].epochSeconds) / 3600.0).coerceIn(0.0, 6.0)
        }
    }

    /** Rozrzut (max − min) temperatur modeli w każdej kolumnie — miara niepewności prognozy. */
    fun spread(rows: List<Row>): List<Double?> = OFFSETS_H.indices.map { col ->
        val values = rows.filter { it.model != WeatherModelId.MERGED }.mapNotNull { it.temperatures[col] }
        if (values.size < 2) null else values.max() - values.min()
    }
}

@Composable
fun ModelComparisonCard(snapshot: WeatherSnapshot, nowEpochSeconds: Long, modifier: Modifier = Modifier) {
    val rows = ModelComparison.rows(snapshot, nowEpochSeconds)
    WeatherCard(title = "Porównanie modeli", modifier = modifier) {
        if (rows.size < 2) {
            Text("Dostępny tylko jeden model — porównanie pojawi się po pobraniu kolejnych.", style = MaterialTheme.typography.bodyMedium)
            return@WeatherCard
        }
        val spread = ModelComparison.spread(rows)
        Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Cell("", NAME_WIDTH, header = true)
                ModelComparison.OFFSETS_H.forEach { Cell(if (it == 0) "Teraz" else "+$it h", COL_WIDTH, header = true) }
                Cell("Opad 24 h", RAIN_WIDTH, header = true)
            }
            rows.forEach { r ->
                Row(
                    Modifier.semantics {
                        contentDescription = "${r.model.displayName}: teraz ${r.temperatures[0]?.let(WeatherFormat::temperature) ?: "brak"}, " +
                            "opad 24 h ${r.precipitation24hMm?.let(WeatherFormat::precipitation) ?: "brak"}" + if (r.active) ", model aktywny" else ""
                    },
                ) {
                    Cell((if (r.active) "● " else "") + r.model.displayName, NAME_WIDTH, bold = r.active)
                    r.temperatures.forEach { Cell(it?.let(WeatherFormat::temperature) ?: "—", COL_WIDTH, bold = r.active) }
                    Cell(r.precipitation24hMm?.let(WeatherFormat::precipitation) ?: "—", RAIN_WIDTH, bold = r.active)
                }
            }
            Row {
                Cell("Rozrzut", NAME_WIDTH, muted = true)
                spread.forEach { Cell(it?.let { s -> "±%.1f°".format(java.util.Locale.forLanguageTag("pl"), s / 2) } ?: "—", COL_WIDTH, muted = true) }
            }
        }
        Text(
            "Duży rozrzut = modele się nie zgadzają, prognoza jest mniej pewna. „Scalony” to mediana temperatur i maksimum opadu.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val NAME_WIDTH = 132.dp
private val COL_WIDTH = 52.dp
private val RAIN_WIDTH = 76.dp

@Composable
private fun Cell(text: String, width: androidx.compose.ui.unit.Dp, header: Boolean = false, bold: Boolean = false, muted: Boolean = false) {
    Text(
        text,
        modifier = Modifier.width(width).padding(end = 4.dp),
        style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        color = when {
            header || muted -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        },
        textAlign = if (width == NAME_WIDTH) TextAlign.Start else TextAlign.End,
        maxLines = 1,
    )
}
