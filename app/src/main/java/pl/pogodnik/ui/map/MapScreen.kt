package pl.pogodnik.ui.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import pl.pogodnik.R
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.home.WeatherCard

enum class MapLayer(val label: String, val description: String) {
    RADAR("Radar", "Opady i burze na żywo z radarów"),
    RAIN("Opad", "Prognoza opadu deszczu i śniegu"),
    CLOUDS("Chmury", "Prognoza zachmurzenia"),
    WIND("Wiatr", "Prognoza prędkości i kierunku wiatru"),
    TEMPERATURE("Temperatura", "Prognoza temperatury przy gruncie"),
    AIR("Smog (Airly)", "Jakość powietrza z czujników Airly"),
}

object MapUrls {
    /**
     * Pełna strona serwisu (Windy: `?<warstwa>,<lat>,<lon>,<zoom>`, Airly: `#<lat>,<lon>,<zoom>`) wycentrowana na
     * aktywnej lokalizacji — otwierana w systemowej karcie przeglądarki, z interfejsem i oznaczeniami serwisu.
     */
    fun forLayer(layer: MapLayer, point: GeoPoint, zoom: Int = 8): String {
        val lat = "%.4f".format(Locale.ROOT, point.latitude)
        val lon = "%.4f".format(Locale.ROOT, point.longitude)
        if (layer == MapLayer.AIR) return "https://airly.org/map/pl/#$lat,$lon,${zoom + 3}"
        val overlay = when (layer) {
            MapLayer.RADAR -> "radar"
            MapLayer.RAIN -> "rain"
            MapLayer.CLOUDS -> "clouds"
            MapLayer.WIND -> "wind"
            else -> "temp"
        }
        return "https://www.windy.com/?$overlay,$lat,$lon,$zoom"
    }
}

/**
 * Mapy pogodowe (spec `foldable-weather-ui`): wybór warstwy otwiera Windy / Airly w Custom Tabs (kolor paska z motywu),
 * a gdy przeglądarka nie obsługuje Custom Tabs — zwykłe `ACTION_VIEW`. Bez osadzania stron w `WebView`.
 */
@Composable
fun MapScreen(point: GeoPoint, cityName: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val toolbarColor = MaterialTheme.colorScheme.surface.toArgb()
    var error by remember { mutableStateOf(false) }

    ScreenScaffold(title = stringResource(R.string.ui_map_title, cityName), onBack = onBack) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(stringResource(R.string.ui_map_hint), style = MaterialTheme.typography.bodyMedium)
            }
            items(MapLayer.entries) { layer ->
                WeatherCard(
                    title = layer.label,
                    modifier = Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.ui_map_open)) {
                        error = !openMap(context, MapUrls.forLayer(layer, point), toolbarColor)
                    },
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(layer.description, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                stringResource(if (layer == MapLayer.AIR) R.string.ui_map_credit_airly else R.string.ui_map_credit_windy),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("↗", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
            if (error) {
                item { Text(stringResource(R.string.ui_map_no_browser), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Custom Tabs → zwykła przeglądarka → `false` (brak aplikacji do otwarcia adresu). */
private fun openMap(context: Context, url: String, toolbarColor: Int): Boolean {
    val uri = Uri.parse(url)
    val tab = CustomTabsIntent.Builder()
        .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(toolbarColor).build())
        .setShowTitle(true)
        .build()
    return runCatching { tab.launchUrl(context, uri) }.recoverCatching {
        if (it !is ActivityNotFoundException) throw it
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
