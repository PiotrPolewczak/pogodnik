package pl.pogodnik.ui.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.ui.theme.LocalWeatherVisuals
import pl.pogodnik.ui.theme.WeatherPalette

/**
 * Autorskie ikony pogody rysowane wektorowo na siatce 24×24 (skalowane do dowolnego rozmiaru).
 * Ten sam renderer ([drawWeatherIcon]) posłuży w Etapie 2 do bitmap widżetów.
 * Styl: FILLED (kolorowe wypełnienia), LINE (kontury), MONOCHROME (jednolity kolor pod AOD / wysoki kontrast).
 */
@Composable
fun WeatherIcon(
    category: WeatherIconCategory,
    isDay: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    style: IconPackStyle = LocalWeatherVisuals.current.iconStyle,
    monochromeColor: Color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
) {
    val palette = LocalWeatherVisuals.current.palette
    val semantics = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Canvas(modifier = modifier.size(size).then(semantics)) {
        drawWeatherIcon(category, isDay, style, palette, monochromeColor)
    }
}

fun DrawScope.drawWeatherIcon(
    category: WeatherIconCategory,
    isDay: Boolean,
    style: IconPackStyle,
    palette: WeatherPalette,
    monochromeColor: Color = Color.Unspecified,
) {
    val u = size.minDimension / 24f // jednostka siatki
    val mono = if (monochromeColor != Color.Unspecified) monochromeColor else palette.cloud
    val ink = IconInk(style, palette, mono, u)
    when (category) {
        WeatherIconCategory.CLEAR -> if (isDay) sun(ink, Offset(12f, 12f), 5f) else moon(ink, Offset(12f, 12f), 7f)
        WeatherIconCategory.PARTLY_CLOUDY -> {
            if (isDay) sun(ink, Offset(8.5f, 8.5f), 3.6f) else moon(ink, Offset(8.5f, 8.5f), 5f)
            cloud(ink, Offset(13.5f, 15f), 1f)
        }
        WeatherIconCategory.OVERCAST -> {
            cloud(ink, Offset(9f, 10f), 0.75f, shade = true)
            cloud(ink, Offset(13f, 14f), 1f)
        }
        WeatherIconCategory.FOG -> {
            cloud(ink, Offset(12f, 9f), 0.9f)
            listOf(15.5f, 18.5f, 21.5f).forEachIndexed { i, y ->
                line(ink, ink.cloudShade, Offset(4f + i, y), Offset(20f - i, y), 1.6f)
            }
        }
        WeatherIconCategory.DRIZZLE -> {
            cloud(ink, Offset(12f, 9.5f), 1f)
            listOf(8f, 12f, 16f).forEach { x -> drop(ink, Offset(x, 18.5f), 0.7f) }
        }
        WeatherIconCategory.RAIN -> {
            cloud(ink, Offset(12f, 9.5f), 1f)
            listOf(7.5f, 12f, 16.5f).forEach { x -> line(ink, ink.rain, Offset(x + 1f, 16f), Offset(x - 1f, 21.5f), 1.8f) }
        }
        WeatherIconCategory.FREEZING_PRECIP -> {
            cloud(ink, Offset(12f, 9.5f), 1f)
            line(ink, ink.rain, Offset(9f, 16f), Offset(7.5f, 21f), 1.8f)
            snowflake(ink, Offset(15.5f, 19f), 2.6f)
        }
        WeatherIconCategory.SNOW -> {
            cloud(ink, Offset(12f, 9.5f), 1f)
            snowflake(ink, Offset(8f, 19f), 2.4f)
            snowflake(ink, Offset(16f, 19f), 2.4f)
        }
        WeatherIconCategory.THUNDERSTORM -> {
            cloud(ink, Offset(12f, 9f), 1f, shade = true)
            bolt(ink)
        }
        WeatherIconCategory.UNKNOWN -> cloud(ink, Offset(12f, 12f), 0.9f, shade = true)
    }
}

private class IconInk(val style: IconPackStyle, palette: WeatherPalette, mono: Color, val u: Float) {
    private val isMono = style == IconPackStyle.MONOCHROME
    val sun = if (isMono) mono else palette.sun
    val moon = if (isMono) mono else palette.snow.copy(alpha = 0.95f)
    val cloud = if (isMono) mono else palette.cloud
    val cloudShade = if (isMono) mono.copy(alpha = 0.6f) else palette.cloudShade
    val rain = if (isMono) mono else palette.rain
    val snow = if (isMono) mono else palette.snow
    val lightning = if (isMono) mono else palette.lightning
    val filled = style != IconPackStyle.LINE
    fun stroke(width: Float) = Stroke(width = width * u, cap = StrokeCap.Round)
}

private fun DrawScope.p(ink: IconInk, o: Offset) = Offset(o.x * ink.u, o.y * ink.u)

private fun DrawScope.line(ink: IconInk, color: Color, a: Offset, b: Offset, width: Float) =
    drawLine(color, p(ink, a), p(ink, b), strokeWidth = width * ink.u, cap = StrokeCap.Round)

private fun DrawScope.sun(ink: IconInk, c: Offset, r: Float) {
    val center = p(ink, c)
    if (ink.filled) drawCircle(ink.sun, r * ink.u, center) else drawCircle(ink.sun, r * ink.u, center, style = ink.stroke(1.6f))
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val inner = r + 1.6f
        val outer = r + 3.4f
        line(
            ink, ink.sun,
            Offset(c.x + inner * cos(a).toFloat(), c.y + inner * sin(a).toFloat()),
            Offset(c.x + outer * cos(a).toFloat(), c.y + outer * sin(a).toFloat()),
            1.6f,
        )
    }
}

private fun DrawScope.moon(ink: IconInk, c: Offset, r: Float) {
    val u = ink.u
    // Sierp: koło minus przesunięte koło (rysowane jako ścieżka wypukła).
    val path = Path().apply {
        addOval(androidx.compose.ui.geometry.Rect(p(ink, c), r * u))
        val cut = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(Offset((c.x + r * 0.55f) * u, (c.y - r * 0.35f) * u), r * 0.85f * u))
        }
        op(this, cut, androidx.compose.ui.graphics.PathOperation.Difference)
    }
    drawPath(path, ink.moon, style = if (ink.filled) Fill else ink.stroke(1.5f))
}

/** Chmura z trzech „kłębów” i płaskiej podstawy; [scale] względem bazowej szerokości ~16 jednostek. */
private fun DrawScope.cloud(ink: IconInk, c: Offset, scale: Float, shade: Boolean = false) {
    val u = ink.u * scale
    val color = if (shade) ink.cloudShade else ink.cloud
    val cx = c.x * ink.u
    val cy = c.y * ink.u
    val path = Path().apply {
        addRoundRect(
            androidx.compose.ui.geometry.RoundRect(
                left = cx - 8f * u, top = cy - 1f * u, right = cx + 8f * u, bottom = cy + 4.5f * u,
                cornerRadius = CornerRadius(2.8f * u),
            ),
        )
        addOval(androidx.compose.ui.geometry.Rect(Offset(cx - 3.8f * u, cy - 0.6f * u), 3.6f * u))
        addOval(androidx.compose.ui.geometry.Rect(Offset(cx + 1.2f * u, cy - 2.2f * u), 4.6f * u))
        addOval(androidx.compose.ui.geometry.Rect(Offset(cx + 5.2f * u, cy + 0.8f * u), 2.9f * u))
    }
    if (ink.filled) {
        drawPath(path, color)
    } else {
        // Kontur zewnętrzny: suma kształtów, potem obrys.
        val union = Path()
        union.op(path, Path(), androidx.compose.ui.graphics.PathOperation.Union)
        drawPath(union, color, style = ink.stroke(1.5f))
    }
}

private fun DrawScope.drop(ink: IconInk, c: Offset, scale: Float) {
    val u = ink.u * scale
    val x = c.x * ink.u
    val y = c.y * ink.u
    val path = Path().apply {
        moveTo(x, y - 3f * u)
        quadraticTo(x + 2.4f * u, y + 0.2f * u, x, y + 1.8f * u)
        quadraticTo(x - 2.4f * u, y + 0.2f * u, x, y - 3f * u)
        close()
    }
    drawPath(path, ink.rain, style = if (ink.filled) Fill else ink.stroke(1.2f))
}

private fun DrawScope.snowflake(ink: IconInk, c: Offset, r: Float) {
    for (i in 0 until 3) {
        val a = Math.toRadians(i * 60.0 + 90)
        line(
            ink, ink.snow,
            Offset(c.x - r * cos(a).toFloat(), c.y - r * sin(a).toFloat()),
            Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat()),
            1.3f,
        )
    }
}

private fun DrawScope.bolt(ink: IconInk) {
    val u = ink.u
    val path = Path().apply {
        moveTo(13f * u, 13f * u)
        lineTo(9f * u, 18.5f * u)
        lineTo(12f * u, 18.5f * u)
        lineTo(10.5f * u, 23f * u)
        lineTo(15.5f * u, 16.5f * u)
        lineTo(12.5f * u, 16.5f * u)
        lineTo(14f * u, 13f * u)
        close()
    }
    drawPath(path, ink.lightning, style = if (ink.filled) Fill else ink.stroke(1.2f))
}
