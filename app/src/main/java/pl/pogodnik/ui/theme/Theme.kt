package pl.pogodnik.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.IconPackStyle

/** Kolory wykresów i ikon niezależne od palety Material (przełącznik kolorowe/szare). */
@Immutable
data class WeatherPalette(
    val temperature: Color,
    val precipitation: Color,
    val sun: Color,
    val cloud: Color,
    val cloudShade: Color,
    val rain: Color,
    val snow: Color,
    val lightning: Color,
    val warning: Color,
    val grid: Color,
)

@Immutable
data class WeatherVisuals(
    val palette: WeatherPalette,
    val iconStyle: IconPackStyle,
    val readable: Boolean,
)

val LocalWeatherVisuals = staticCompositionLocalOf {
    WeatherVisuals(colorPalette(dark = true), IconPackStyle.FILLED, readable = false)
}

fun isDarkTheme(theme: AppTheme): Boolean = theme != AppTheme.LIGHT && theme != AppTheme.BLUE

/** Paleta ikon i wykresów poza Compose (np. bitmapy widżetów). */
fun weatherPalette(dark: Boolean, gray: Boolean): WeatherPalette = if (gray) grayPalette(dark) else colorPalette(dark)

private fun colorPalette(dark: Boolean) = WeatherPalette(
    temperature = if (dark) Color(0xFFFFB45C) else Color(0xFFD9670B),
    precipitation = if (dark) Color(0xFF5CB8FF) else Color(0xFF1F78C8),
    sun = Color(0xFFFFC233),
    // Jasny motyw: ciemniejsze chmury — #B9C3D1 ginęło na białym tle i na rozjaśnionych tłach pogodowych.
    cloud = if (dark) Color(0xFFE3E7EE) else Color(0xFF8E9BAD),
    cloudShade = if (dark) Color(0xFF9AA5B5) else Color(0xFF5F6C7E),
    rain = Color(0xFF3D9BFF),
    snow = if (dark) Color(0xFFFFFFFF) else Color(0xFF5E93D1),
    lightning = Color(0xFFFFD84A),
    warning = Color(0xFFFF8A3D),
    grid = if (dark) Color(0x33FFFFFF) else Color(0x22000000),
)

private fun grayPalette(dark: Boolean): WeatherPalette {
    val strong = if (dark) Color(0xFFE6E6E6) else Color(0xFF3A3A3A)
    val medium = if (dark) Color(0xFFA8A8A8) else Color(0xFF6E6E6E)
    return WeatherPalette(strong, medium, strong, strong, medium, medium, strong, strong, strong,
        if (dark) Color(0x33FFFFFF) else Color(0x22000000))
}

private fun scheme(theme: AppTheme): ColorScheme = when (theme) {
    AppTheme.LIGHT -> lightColorScheme(
        primary = Color(0xFF1F6FC0),
        secondary = Color(0xFFD9670B),
        background = Color(0xFFF6F8FB),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFE9EEF5),
        surfaceContainer = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD6E6F8),
        onSecondaryContainer = Color(0xFF0A2A4A),
    )
    AppTheme.BLUE -> lightColorScheme(
        primary = Color(0xFF0B4F9C),
        onPrimary = Color.White,
        secondary = Color(0xFFFFB45C),
        background = Color(0xFFDCEBFB),
        surface = Color(0xFFF2F8FF),
        surfaceVariant = Color(0xFFC9DDF5),
        surfaceContainer = Color(0xFFF2F8FF),
        secondaryContainer = Color(0xFFB7D3F3),
        onSecondaryContainer = Color(0xFF0A1F38),
        onBackground = Color(0xFF0A1F38),
        onSurface = Color(0xFF0A1F38),
    )
    AppTheme.DARK -> darkColorScheme(
        primary = Color(0xFF8CC4FF),
        secondary = Color(0xFFFFB45C),
        background = Color(0xFF12161C),
        surface = Color(0xFF1B2129),
        surfaceVariant = Color(0xFF26303B),
        surfaceContainer = Color(0xFF1B2129),
        secondaryContainer = Color(0xFF2B3A4C),
        onSecondaryContainer = Color(0xFFDCE9F7),
    )
    AppTheme.OLED -> darkColorScheme(
        primary = Color(0xFF8CC4FF),
        secondary = Color(0xFFFFB45C),
        background = Color.Black,
        surface = Color.Black,
        surfaceVariant = Color(0xFF111418),
        surfaceContainer = Color(0xFF0B0D10),
        surfaceContainerHigh = Color(0xFF111418),
        surfaceContainerLow = Color(0xFF07080A),
        secondaryContainer = Color(0xFF1C2A3A),
        onSecondaryContainer = Color(0xFFDCE9F7),
    )
    AppTheme.MONO -> darkColorScheme(
        primary = Color(0xFFDDDDDD),
        onPrimary = Color.Black,
        secondary = Color(0xFFBBBBBB),
        background = Color(0xFF151515),
        surface = Color(0xFF1E1E1E),
        surfaceVariant = Color(0xFF2A2A2A),
        surfaceContainer = Color(0xFF1E1E1E),
        secondaryContainer = Color(0xFF3A3A3A),
        onSecondaryContainer = Color(0xFFEEEEEE),
    )
}

private fun TextStyle.scaled(factor: Float): TextStyle = copy(
    fontSize = fontSize * factor,
    lineHeight = if (lineHeight == TextUnit.Unspecified) lineHeight else lineHeight * factor,
)

/** Tryb wysokiej czytelności: większa typografia (×1,2) i wyższe kontrasty tekstu pomocniczego. */
private fun typography(readable: Boolean): Typography {
    val base = Typography()
    if (!readable) return base
    val f = 1.2f
    return Typography(
        displayLarge = base.displayLarge.scaled(f), displayMedium = base.displayMedium.scaled(f),
        displaySmall = base.displaySmall.scaled(f), headlineLarge = base.headlineLarge.scaled(f),
        headlineMedium = base.headlineMedium.scaled(f), headlineSmall = base.headlineSmall.scaled(f),
        titleLarge = base.titleLarge.scaled(f), titleMedium = base.titleMedium.scaled(f),
        titleSmall = base.titleSmall.scaled(f), bodyLarge = base.bodyLarge.scaled(f),
        bodyMedium = base.bodyMedium.scaled(f), bodySmall = base.bodySmall.scaled(f),
        labelLarge = base.labelLarge.scaled(f), labelMedium = base.labelMedium.scaled(f),
        labelSmall = base.labelSmall.copy(fontSize = 13.sp),
    )
}

@Composable
fun PogodaTheme(
    theme: AppTheme,
    iconStyle: IconPackStyle = IconPackStyle.FILLED,
    grayscaleCharts: Boolean = false,
    readable: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = isDarkTheme(theme)
    val palette = if (grayscaleCharts || theme == AppTheme.MONO) grayPalette(dark) else colorPalette(dark)
    var colors = scheme(theme)
    if (readable) colors = colors.copy(onSurfaceVariant = colors.onSurface)
    CompositionLocalProvider(LocalWeatherVisuals provides WeatherVisuals(palette, iconStyle, readable)) {
        MaterialTheme(colorScheme = colors, typography = typography(readable), content = content)
    }
}
