package pl.pogodnik.ui.background

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.pogodnik.R
import pl.pogodnik.data.backgrounds.BackgroundResolver
import pl.pogodnik.data.backgrounds.ResolvedBackground
import pl.pogodnik.domain.model.WeatherIconCategory

/**
 * Tła pogodowe (zad. 3.5): ilustracje wygenerowane w czasie budowania przez `tools/backgrounds/generate.py`
 * i dołączone jako `res/drawable-nodpi/bg_<kategoria>_<day|night>.webp` — aplikacja nie łączy się z kie.ai.
 */
object WeatherBackgrounds {
    /** Nazwa zasobu dla kategorii pogody i pory dnia (`UNKNOWN` → zachmurzenie). */
    fun resourceName(category: WeatherIconCategory, isDay: Boolean): String {
        val cat = if (category == WeatherIconCategory.UNKNOWN) WeatherIconCategory.OVERCAST else category
        return "bg_${cat.name.lowercase()}_${if (isDay) "day" else "night"}"
    }

    @DrawableRes
    fun resource(category: WeatherIconCategory, isDay: Boolean): Int = when (resourceName(category, isDay)) {
        "bg_clear_day" -> R.drawable.bg_clear_day
        "bg_clear_night" -> R.drawable.bg_clear_night
        "bg_partly_cloudy_day" -> R.drawable.bg_partly_cloudy_day
        "bg_partly_cloudy_night" -> R.drawable.bg_partly_cloudy_night
        "bg_overcast_day" -> R.drawable.bg_overcast_day
        "bg_overcast_night" -> R.drawable.bg_overcast_night
        "bg_fog_day" -> R.drawable.bg_fog_day
        "bg_fog_night" -> R.drawable.bg_fog_night
        "bg_drizzle_day" -> R.drawable.bg_drizzle_day
        "bg_drizzle_night" -> R.drawable.bg_drizzle_night
        "bg_rain_day" -> R.drawable.bg_rain_day
        "bg_rain_night" -> R.drawable.bg_rain_night
        "bg_freezing_precip_day" -> R.drawable.bg_freezing_precip_day
        "bg_freezing_precip_night" -> R.drawable.bg_freezing_precip_night
        "bg_snow_day" -> R.drawable.bg_snow_day
        "bg_snow_night" -> R.drawable.bg_snow_night
        "bg_thunderstorm_day" -> R.drawable.bg_thunderstorm_day
        else -> R.drawable.bg_thunderstorm_night
    }
}

/**
 * Zestawy stylów (zad. 3.7). Styl „painterly” to zasoby `bg_<kategoria>_<pora>`, pozostałe — `bg_<styl>_<kategoria>_<pora>`.
 * Styl pojawia się w ustawieniach dopiero, gdy ma komplet obrazów; brakujący obraz zastępuje odpowiednik malarski.
 */
object BackgroundStyles {
    const val DEFAULT = "painterly"
    val LABELS: Map<String, String> = linkedMapOf(
        "painterly" to "Malarski krajobraz",
        "photo" to "Fotograficzny",
        "minimal" to "Minimalistyczny",
        "city" to "Miasto",
    )

    fun resourceName(style: String, category: WeatherIconCategory, isDay: Boolean): String {
        val base = WeatherBackgrounds.resourceName(category, isDay)
        return if (style == DEFAULT) base else base.replaceFirst("bg_", "bg_${style}_")
    }

    // Zasoby stylów dochodzą z generatora (tools/backgrounds) bez zmian w kodzie — stąd wyszukiwanie po nazwie.
    @android.annotation.SuppressLint("DiscouragedApi")
    @DrawableRes
    fun resource(context: android.content.Context, style: String, category: WeatherIconCategory, isDay: Boolean, wide: Boolean = false): Int {
        if (wide) {
            // Kadr poziomy z dolnej części obrazu (horyzont, sylwetka miasta) — dla szerokich widżetów.
            val id = context.resources.getIdentifier(resourceName(style, category, isDay) + "_w", "drawable", context.packageName)
            if (id != 0) return id
        }
        if (style != DEFAULT) {
            val id = context.resources.getIdentifier(resourceName(style, category, isDay), "drawable", context.packageName)
            if (id != 0) return id
        }
        return WeatherBackgrounds.resource(category, isDay)
    }

    /** Style z kompletem 18 obrazów (9 kategorii × dzień/noc). */
    @android.annotation.SuppressLint("DiscouragedApi")
    fun available(context: android.content.Context): List<String> = LABELS.keys.filter { style ->
        style == DEFAULT || WeatherIconCategory.entries.filter { it != WeatherIconCategory.UNKNOWN }.all { cat ->
            listOf(true, false).all { day ->
                context.resources.getIdentifier(resourceName(style, cat, day), "drawable", context.packageName) != 0
            }
        }
    }
}

/** Przezroczystość kafelków nad tłem (1 = nieprzezroczyste, gdy tło wyłączone). */
val LocalCardAlpha = staticCompositionLocalOf { 1f }

/** Mała pamięć podręczna zdekodowanych teł miejskich z dysku (klucz zawiera `lastModified` i rewizję). */
private object LocalBackgroundCache {
    private val cache = LruCache<String, ImageBitmap>(4)

    fun load(file: File, revision: Long): ImageBitmap? {
        if (!file.isFile || file.length() == 0L) return null
        val key = "${file.absolutePath}:${file.lastModified()}:$revision"
        synchronized(cache) { cache.get(key) }?.let { return it }
        val decoded = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (!pl.pogodnik.data.backgrounds.CityImageCrop.isAcceptable(bounds.outWidth, bounds.outHeight)) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = pl.pogodnik.data.backgrounds.CityImageCrop.sampleSize(bounds.outHeight, sourceWidth = bounds.outWidth)
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
        }.getOrNull() ?: return null
        synchronized(cache) { cache.put(key, decoded) }
        return decoded
    }
}

/**
 * Tło ekranu: ilustracja (płynne przejście przy zmianie pogody lub miasta — 3-poziomowa kaskada z [BackgroundResolver])
 * i warstwa w kolorze tła motywu (ciemna w motywach ciemnych, jasna w jasnym), utrzymująca kontrast tekstu.
 */
@Composable
fun WeatherBackdrop(
    category: WeatherIconCategory?,
    isDay: Boolean,
    modifier: Modifier = Modifier,
    style: String = BackgroundStyles.DEFAULT,
    cityId: String? = null,
    resolver: BackgroundResolver? = null,
    revision: Long = 0L,
    /** Wysokość dolnego paska — ilustracja kończy się nad nim, żeby horyzont (np. sylwetka miasta) nie był zasłonięty. */
    bottomReserved: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val base = MaterialTheme.colorScheme.background
    // W ciemnych motywach obrazy (zwłaszcza nocne) są już ciemne — słabsza warstwa, by ilustracja była widoczna.
    val dark = base.luminance() < 0.5f
    Box(modifier.fillMaxSize().background(base)) {
        if (category != null) {
            val fallbackRes = remember(style, category, isDay) {
                BackgroundStyles.resource(context, style, category, isDay)
            }
            val resolved = remember(cityId, style, category, isDay, revision, resolver, fallbackRes) {
                resolver?.resolve(cityId, style, category, isDay, wide = false)
                    ?: ResolvedBackground.Resource(fallbackRes)
            }
            Crossfade(resolved to revision, animationSpec = tween(700), label = "weather-bg") { (target, rev) ->
                val navBar = androidx.compose.foundation.layout.WindowInsets.navigationBars
                    .asPaddingValues().calculateBottomPadding()
                val imgModifier = Modifier.fillMaxSize().padding(bottom = bottomReserved + navBar)
                when (target) {
                    is ResolvedBackground.Resource -> Image(
                        painterResource(target.id),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        // Kadrowanie od dołu: przy przycinaniu zostaje horyzont, a nie środek nieba.
                        alignment = androidx.compose.ui.Alignment.BottomCenter,
                        modifier = imgModifier,
                    )
                    is ResolvedBackground.LocalFile -> {
                        val bitmap by produceState<ImageBitmap?>(initialValue = null, target.file.absolutePath, rev) {
                            value = withContext(Dispatchers.IO) { LocalBackgroundCache.load(target.file, rev) }
                        }
                        val loaded = bitmap
                        if (loaded != null) {
                            Image(
                                bitmap = loaded,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alignment = androidx.compose.ui.Alignment.BottomCenter,
                                modifier = imgModifier,
                            )
                        } else {
                            Image(
                                painterResource(fallbackRes),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                alignment = androidx.compose.ui.Alignment.BottomCenter,
                                modifier = imgModifier,
                            )
                        }
                    }
                }
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to base.copy(alpha = if (dark) 0.5f else 0.72f),
                        // Dzienne obrazy są jaśniejsze — w ciemnym motywie mocniej przyciemniamy środek.
                        0.25f to base.copy(alpha = if (dark) (if (isDay) 0.3f else 0.12f) else 0.35f),
                        0.75f to base.copy(alpha = if (dark) (if (isDay) 0.3f else 0.12f) else 0.35f),
                        1f to base.copy(alpha = if (dark) 0.4f else 0.7f),
                    ),
                ),
            )
        }
    }
}
