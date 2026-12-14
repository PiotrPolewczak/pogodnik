package pl.pogodnik.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import pl.pogodnik.R
import pl.pogodnik.domain.model.AirQualityIndex
import pl.pogodnik.domain.model.AirQualitySnapshot
import pl.pogodnik.domain.model.ChartStyle
import pl.pogodnik.domain.model.DailyForecast
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.ImgwWarning
import pl.pogodnik.domain.model.WarningSeverity
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.model.WindUnit
import pl.pogodnik.ui.format.ChartData
import pl.pogodnik.ui.format.ChartPoint
import pl.pogodnik.ui.format.WeatherFormat
import pl.pogodnik.ui.icons.WeatherIcon
import pl.pogodnik.ui.theme.LocalWeatherVisuals

@Composable
fun WeatherCard(title: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = pl.pogodnik.ui.background.LocalCardAlpha.current),
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
            }
            content()
        }
    }
}

@Composable
fun WarningsBanner(warnings: List<ImgwWarning>, modifier: Modifier = Modifier) {
    if (warnings.isEmpty()) return
    val visuals = LocalWeatherVisuals.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        warnings.forEach { w ->
            val color = when (w.severity) {
                WarningSeverity.LEVEL_1 -> Color(0xFFFFC233)
                WarningSeverity.LEVEL_2 -> visuals.palette.warning
                WarningSeverity.LEVEL_3 -> Color(0xFFE53935)
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = color.copy(alpha = 0.18f)
                        .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
                        .copy(alpha = pl.pogodnik.ui.background.LocalCardAlpha.current),
                ),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.ui_warning_title, w.severity.level, w.eventName),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(
                            R.string.ui_warning_validity,
                            WeatherFormat.hour(w.validFromEpochSeconds),
                            WeatherFormat.hour(w.validToEpochSeconds),
                        ) + (w.probabilityPercent?.let { " · ${it}%" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (w.description.isNotBlank()) {
                        Text(w.description, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Text(stringResource(R.string.ui_attribution_imgw_short), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CurrentConditionsCard(snapshot: WeatherSnapshot, today: LocalDate, modifier: Modifier = Modifier, compact: Boolean = false) {
    val c = snapshot.current
    val day = snapshot.daily.firstOrNull { it.dateIso == today.toString() } ?: snapshot.daily.firstOrNull()
    val description = WeatherFormat.currentDescription(snapshot.cityName, c, day)
    WeatherCard(title = null, modifier = modifier.clearAndSetSemantics { contentDescription = description }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            WeatherIcon(c.weatherCode.category, c.isDay, contentDescription = null, size = 88.dp)
            Spacer(Modifier.width(16.dp))
            Column {
                Text(
                    WeatherFormat.temperature(c.temperatureC),
                    style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Light),
                    maxLines = 1,
                )
                Text(c.weatherCode.polishDescription, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            }
        }
        Text(
            stringResource(R.string.ui_feels_like, WeatherFormat.temperature(c.apparentTemperatureC)) +
                (day?.let { "  ·  ↓ ${WeatherFormat.temperature(it.minTempC)}  ↑ ${WeatherFormat.temperature(it.maxTempC)}" } ?: ""),
            style = MaterialTheme.typography.bodyLarge,
        )
        if (compact) return@WeatherCard
        if (day?.sunriseEpochSeconds != null && day.sunsetEpochSeconds != null) {
            Text(
                stringResource(R.string.ui_sun_times, WeatherFormat.hour(day.sunriseEpochSeconds!!), WeatherFormat.hour(day.sunsetEpochSeconds!!)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        snapshot.stationObservation?.temperatureC?.let { t ->
            Text(
                stringResource(R.string.ui_station_observation, snapshot.stationObservation!!.stationName, WeatherFormat.temperature(t)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ChartCard(
    hourly: List<HourlyForecast>,
    nowEpochSeconds: Long,
    stepHours: Int,
    style: ChartStyle,
    modifier: Modifier = Modifier,
    chartHeight: androidx.compose.ui.unit.Dp = 170.dp,
) {
    val points = ChartData.points(hourly, nowEpochSeconds, stepHours, windows = if (stepHours == 1) 24 else 16)
    val title = stringResource(if (stepHours == 1) R.string.ui_chart_title_1h else R.string.ui_chart_title_3h)
    WeatherCard(title = title, modifier = modifier) {
        if (points.isEmpty()) {
            Text(stringResource(R.string.ui_no_data))
            return@WeatherCard
        }
        val summary = points.take(6).joinToString { "${WeatherFormat.hour(it.epochSeconds)} ${WeatherFormat.temperature(it.temperatureC)}" }
        Box(Modifier.horizontalScroll(rememberScrollState()).semantics { contentDescription = summary }) {
            TemperatureChart(points, style, Modifier.width((points.size * 52).dp).height(chartHeight))
        }
    }
}

@Composable
private fun TemperatureChart(points: List<ChartPoint>, style: ChartStyle, modifier: Modifier) {
    val palette = LocalWeatherVisuals.current.palette
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val textStyle = MaterialTheme.typography.labelSmall
    Column(modifier) {
        Row {
            points.forEach { p ->
                Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(WeatherFormat.temperature(p.temperatureC), style = MaterialTheme.typography.labelLarge)
                    WeatherIcon(p.weatherCode.category, isDay = p.isDay, contentDescription = null, size = 24.dp)
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            val slot = size.width / points.size
            val tempTop = 6f
            val tempBottom = size.height * 0.62f
            val min = points.minOf { it.temperatureC }
            val max = points.maxOf { it.temperatureC }
            val span = (max - min).takeIf { it > 0.5 } ?: 1.0
            fun y(t: Double) = (tempBottom - (t - min) / span * (tempBottom - tempTop)).toFloat()
            // Opad: słupki przy dolnej krawędzi, skala do 5 mm na okno.
            points.forEachIndexed { i, p ->
                if (p.precipitationMm > 0) {
                    val h = (p.precipitationMm.coerceAtMost(5.0) / 5.0 * size.height * 0.36f).toFloat().coerceAtLeast(3f)
                    drawRect(palette.precipitation.copy(alpha = 0.75f), Offset(i * slot + slot * 0.25f, size.height - h), Size(slot * 0.5f, h))
                }
            }
            if (style == ChartStyle.BAR) {
                points.forEachIndexed { i, p ->
                    val top = y(p.temperatureC)
                    drawRect(palette.temperature.copy(alpha = 0.85f), Offset(i * slot + slot * 0.3f, top), Size(slot * 0.4f, tempBottom - top + 4f))
                }
            } else {
                val path = Path()
                points.forEachIndexed { i, p ->
                    val x = i * slot + slot / 2
                    if (i == 0) path.moveTo(x, y(p.temperatureC)) else path.lineTo(x, y(p.temperatureC))
                }
                drawPath(path, palette.temperature, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                points.forEachIndexed { i, p -> drawCircle(palette.temperature, 3.5.dp.toPx(), Offset(i * slot + slot / 2, y(p.temperatureC))) }
            }
            drawLine(palette.grid, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f))
        }
        Row {
            points.forEach { p ->
                Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (p.precipitationMm > 0) WeatherFormat.precipitation(p.precipitationMm) else (p.precipitationProbabilityPercent?.let { "$it%" } ?: ""),
                        style = textStyle.copy(fontSize = 10.sp), color = palette.precipitation, maxLines = 1,
                    )
                    Text(WeatherFormat.hour(p.epochSeconds), style = textStyle, color = labelColor)
                }
            }
        }
    }
}

@Composable
fun WindCard(snapshot: WeatherSnapshot, unit: WindUnit, modifier: Modifier = Modifier) {
    val c = snapshot.current
    val maxGust = snapshot.hourly.take(24).mapNotNull { it.windGustKmh }.maxOrNull()
    WeatherCard(stringResource(R.string.ui_card_wind), modifier) {
        Text(
            "${WeatherFormat.wind(c.windSpeedKmh, unit)} ${WeatherFormat.windDirection(c.windDirectionDeg)}",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(stringResource(R.string.ui_wind_gusts, WeatherFormat.wind(c.windGustKmh, unit)), style = MaterialTheme.typography.bodyMedium)
        if (maxGust != null) {
            Text(stringResource(R.string.ui_wind_max_gust_24h, WeatherFormat.wind(maxGust, unit)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun PressureUvCard(snapshot: WeatherSnapshot, nowEpochSeconds: Long, modifier: Modifier = Modifier) {
    val hour = snapshot.hourly.lastOrNull { it.epochSeconds <= nowEpochSeconds } ?: snapshot.hourly.firstOrNull()
    val uv = snapshot.current.uvIndex ?: hour?.uvIndex ?: snapshot.daily.firstOrNull()?.uvIndexMax
    WeatherCard(stringResource(R.string.ui_card_pressure_uv), modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(stringResource(R.string.ui_pressure), style = MaterialTheme.typography.labelMedium)
                Text(WeatherFormat.pressure(snapshot.current.pressureHpa), style = MaterialTheme.typography.titleLarge)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.ui_uv), style = MaterialTheme.typography.labelMedium)
                Text("${WeatherFormat.uv(uv)} ${WeatherFormat.uvLevel(uv)}".trim(), style = MaterialTheme.typography.titleLarge)
            }
        }
        Text(stringResource(R.string.ui_humidity, WeatherFormat.percent(snapshot.current.humidityPercent)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AirQualityCard(aq: AirQualitySnapshot?, modifier: Modifier = Modifier) {
    WeatherCard(stringResource(R.string.ui_card_air), modifier) {
        if (aq == null) {
            Text(stringResource(R.string.ui_no_data))
            return@WeatherCard
        }
        Text(aq.index.polishLabel, style = MaterialTheme.typography.headlineSmall, color = aqColor(aq.index))
        Text("PM2.5: ${aq.pm25?.let { "%.0f µg/m³".format(it) } ?: "–"}   PM10: ${aq.pm10?.let { "%.0f µg/m³".format(it) } ?: "–"}",
            style = MaterialTheme.typography.bodyLarge)
        val source = buildString {
            append(aq.sourceLabel)
            aq.stationName?.let { append(" · $it") }
            aq.stationDistanceKm?.let { append(" · %.1f km".format(it)) }
        }
        Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun aqColor(index: AirQualityIndex): Color = when (index) {
    AirQualityIndex.VERY_GOOD -> Color(0xFF3FBF5F)
    AirQualityIndex.GOOD -> Color(0xFF9ACD32)
    AirQualityIndex.MODERATE -> Color(0xFFFFC233)
    AirQualityIndex.SUFFICIENT -> Color(0xFFFF8A3D)
    AirQualityIndex.BAD -> Color(0xFFE53935)
    AirQualityIndex.VERY_BAD -> Color(0xFF9C27B0)
    AirQualityIndex.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun DailyCard(
    daily: List<DailyForecast>,
    hourly: List<HourlyForecast>,
    expanded: Set<String>,
    today: LocalDate,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    currentTemperatureC: Double? = null,
    maxDays: Int = Int.MAX_VALUE,
) {
    // Wspólna skala pasków dla wszystkich dni (styl karty Home Assistant), z bieżącą temperaturą jako znacznikiem.
    val low = minOf(daily.minOfOrNull { it.minTempC } ?: 0.0, currentTemperatureC ?: Double.MAX_VALUE)
    val high = maxOf(daily.maxOfOrNull { it.maxTempC } ?: 0.0, currentTemperatureC ?: -Double.MAX_VALUE)
    val span = (high - low).takeIf { it > 0.1 } ?: 1.0
    fun frac(t: Double) = ((t - low) / span).toFloat().coerceIn(0f, 1f)
    WeatherCard(stringResource(R.string.ui_card_daily), modifier) {
        daily.take(maxDays).forEach { d ->
            val isOpen = d.dateIso in expanded
            val label = WeatherFormat.dayLabel(d.dateIso, today)
            Column(Modifier.animateContentSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onToggle(d.dateIso) }
                        .padding(vertical = 6.dp)
                        .semantics {
                            stateDescription = if (isOpen) "rozwinięte" else "zwinięte"
                            contentDescription = "$label: ${d.weatherCode.polishDescription}, od ${WeatherFormat.temperature(d.minTempC)} do ${WeatherFormat.temperature(d.maxTempC)}, opad ${WeatherFormat.precipitation(d.precipitationSumMm)}"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label.substringBefore(' '), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.widthIn(min = 52.dp))
                    WeatherIcon(d.weatherCode.category, isDay = true, contentDescription = null, size = 26.dp)
                    Text(WeatherFormat.temperature(d.minTempC), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 44.dp))
                    RangeBar(
                        start = frac(d.minTempC),
                        end = frac(d.maxTempC),
                        marker = if (d.dateIso == today.toString()) currentTemperatureC?.let(::frac) else null,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(14.dp),
                    )
                    Text(WeatherFormat.temperature(d.maxTempC), style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 36.dp))
                }
                if (isOpen) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp)) {
                        WeatherFormat.hoursOfDay(hourly, d.dateIso).filterIndexed { i, _ -> i % 2 == 0 }.forEach { h ->
                            Column(Modifier.width(54.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(WeatherFormat.hour(h.epochSeconds), style = MaterialTheme.typography.labelSmall)
                                WeatherIcon(h.weatherCode.category, h.isDay, contentDescription = null, size = 24.dp)
                                Text(WeatherFormat.temperature(h.temperatureC), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Pasek zakresu min–max na wspólnej skali dni, z pierścieniem bieżącej temperatury (dla „Dziś”). */
@Composable
private fun RangeBar(start: Float, end: Float, marker: Float?, modifier: Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val track = if (dark) Color(0xFF2C2C2E) else Color(0xFFDDE3EA)
    val ring = MaterialTheme.colorScheme.onSurface
    Canvas(modifier) {
        // Pasek 8 dp wyśrodkowany w wysokości komponentu; pierścień ma średnicę równą wysokości (jak w widżecie).
        val d = size.height
        val h = 8.dp.toPx().coerceAtMost(d)
        val top = (d - h) / 2
        val r = androidx.compose.ui.geometry.CornerRadius(h / 2)
        drawRoundRect(track, topLeft = Offset(0f, top), size = Size(size.width, h), cornerRadius = r)
        val x0 = start * (size.width - h)
        val x1 = end * (size.width - h) + h
        drawRoundRect(
            brush = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF7FA6C9), Color(0xFFB4D2E6)), startX = x0, endX = x1),
            topLeft = Offset(x0, top),
            size = Size((x1 - x0).coerceAtLeast(h), h),
            cornerRadius = r,
        )
        marker?.let { m ->
            val stroke = 2.dp.toPx()
            drawCircle(ring, radius = d / 2 - stroke / 2, center = Offset(d / 2 + m * (size.width - d), d / 2), style = Stroke(width = stroke))
        }
    }
}
