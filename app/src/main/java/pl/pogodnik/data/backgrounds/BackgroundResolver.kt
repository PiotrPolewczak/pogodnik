package pl.pogodnik.data.backgrounds

import androidx.annotation.DrawableRes
import java.io.File
import pl.pogodnik.domain.model.WeatherIconCategory

/** Rozwiązane źródło tła: lokalny plik miasta z `filesDir` albo wbudowany zasób aplikacji. */
sealed interface ResolvedBackground {
    data class Resource(@DrawableRes val id: Int) : ResolvedBackground
    data class LocalFile(val file: File) : ResolvedBackground
}

/**
 * Kolejność dopasowania zastępczej sceny dla niepełnego pakietu miasta (np. `BASIC_6`).
 * Zachowujemy porę dnia w pierwszej kolejności, by noc nie pokazywała jasnego dziennego nieba.
 */
object BackgroundFallback {
    fun candidates(category: WeatherIconCategory, isDay: Boolean): List<BackgroundScene> {
        val cat = if (category == WeatherIconCategory.UNKNOWN) WeatherIconCategory.OVERCAST else category
        val samePeriodOrder: List<WeatherIconCategory> = when (cat) {
            WeatherIconCategory.CLEAR -> listOf(
                WeatherIconCategory.CLEAR,
                WeatherIconCategory.PARTLY_CLOUDY,
                WeatherIconCategory.OVERCAST,
            )
            WeatherIconCategory.PARTLY_CLOUDY -> listOf(
                WeatherIconCategory.PARTLY_CLOUDY,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.OVERCAST -> listOf(
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.PARTLY_CLOUDY,
                WeatherIconCategory.FOG,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.FOG -> listOf(
                WeatherIconCategory.FOG,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.DRIZZLE,
                WeatherIconCategory.PARTLY_CLOUDY,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.DRIZZLE -> listOf(
                WeatherIconCategory.DRIZZLE,
                WeatherIconCategory.RAIN,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.FOG,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.RAIN -> listOf(
                WeatherIconCategory.RAIN,
                WeatherIconCategory.DRIZZLE,
                WeatherIconCategory.THUNDERSTORM,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.THUNDERSTORM -> listOf(
                WeatherIconCategory.THUNDERSTORM,
                WeatherIconCategory.RAIN,
                WeatherIconCategory.DRIZZLE,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.FREEZING_PRECIP -> listOf(
                WeatherIconCategory.FREEZING_PRECIP,
                WeatherIconCategory.SNOW,
                WeatherIconCategory.RAIN,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.SNOW -> listOf(
                WeatherIconCategory.SNOW,
                WeatherIconCategory.FREEZING_PRECIP,
                WeatherIconCategory.OVERCAST,
                WeatherIconCategory.RAIN,
                WeatherIconCategory.CLEAR,
            )
            WeatherIconCategory.UNKNOWN -> listOf(WeatherIconCategory.OVERCAST, WeatherIconCategory.CLEAR)
        }
        val samePeriod = samePeriodOrder.map { BackgroundScene(it, isDay) }
        val otherPeriod = samePeriodOrder.map { BackgroundScene(it, !isDay) }
        return (samePeriod + otherPeriod).distinct()
    }
}

/**
 * 3-poziomowa kaskada wyboru tła (spec `city-custom-backgrounds`):
 * 1. Dokładna scena `(miasto, styl, kategoria, pora dnia)` na dysku,
 * 2. Najbliższa dostępna scena tego samego miasta i stylu (np. pakiet 6 scen: `DRIZZLE` → `RAIN`),
 * 3. Wbudowany styl globalny z zasobów aplikacji.
 */
class BackgroundResolver(
    private val store: CityBackgroundStore,
    private val builtIn: (style: String, category: WeatherIconCategory, isDay: Boolean, wide: Boolean) -> Int,
) {
    fun resolve(
        cityId: String?,
        style: String,
        category: WeatherIconCategory,
        isDay: Boolean,
        wide: Boolean = false,
    ): ResolvedBackground {
        if (!cityId.isNullOrBlank()) {
            for (candidate in BackgroundFallback.candidates(category, isDay)) {
                val file = store.existingFile(cityId, style, candidate, wide)
                if (file != null) return ResolvedBackground.LocalFile(file)
            }
        }
        return ResolvedBackground.Resource(builtIn(style, category, isDay, wide))
    }
}
