package pl.pogodnik.domain.model

import kotlinx.serialization.Serializable

/** Modele prognozy. Wycofane wartości (np. dawny `ICM_UM`) czyta tolerancyjnie [WeatherModelIdSerializer]. */
@Serializable(with = WeatherModelIdSerializer::class)
enum class WeatherModelId(val displayName: String) {
    MERGED("Scalony"),
    ICON_SEAMLESS("ICON (seamless)"),
    ECMWF_IFS("ECMWF IFS"),
    GFS_SEAMLESS("GFS"),
    MET_NORWAY("MET Norway"),
}

@Serializable
enum class WeatherIconCategory {
    CLEAR,
    PARTLY_CLOUDY,
    OVERCAST,
    FOG,
    DRIZZLE,
    RAIN,
    FREEZING_PRECIP,
    SNOW,
    THUNDERSTORM,
    UNKNOWN,
}

@Serializable
@JvmInline
value class WmoWeatherCode(val code: Int) {
    val isThunderstorm: Boolean
        get() = code in 95..99

    val isFreezingPrecipitation: Boolean
        get() = code == 56 || code == 57 || code == 66 || code == 67

    val category: WeatherIconCategory
        get() = when (code) {
            0 -> WeatherIconCategory.CLEAR
            1, 2 -> WeatherIconCategory.PARTLY_CLOUDY
            3 -> WeatherIconCategory.OVERCAST
            45, 48 -> WeatherIconCategory.FOG
            51, 53, 55 -> WeatherIconCategory.DRIZZLE
            56, 57, 66, 67 -> WeatherIconCategory.FREEZING_PRECIP
            61, 63, 65, 80, 81, 82 -> WeatherIconCategory.RAIN
            71, 73, 75, 77, 85, 86 -> WeatherIconCategory.SNOW
            95, 96, 99 -> WeatherIconCategory.THUNDERSTORM
            else -> WeatherIconCategory.UNKNOWN
        }

    val polishDescription: String
        get() = when (code) {
            0 -> "Bezchmurnie"
            1 -> "Przeważnie bezchmurnie" // WMO „mainly clear” — poprawne także w nocy
            2 -> "Częściowo pochmurno"
            3 -> "Pochmurno"
            45, 48 -> "Mgła"
            51, 53, 55 -> "Mżawka"
            56, 57 -> "Marznąca mżawka"
            61, 63 -> "Deszcz"
            65 -> "Silny deszcz"
            66, 67 -> "Marznący deszcz"
            71, 73 -> "Śnieg"
            75 -> "Intensywny śnieg"
            77 -> "Ziarna śnieżne"
            80, 81, 82 -> "Przelotny deszcz"
            85, 86 -> "Przelotny śnieg"
            95 -> "Burza"
            96, 99 -> "Burza z gradem"
            else -> "Nieznane warunki"
        }
}

@Serializable
data class CurrentWeather(
    val temperatureC: Double,
    val apparentTemperatureC: Double? = null,
    val humidityPercent: Int? = null,
    val windSpeedKmh: Double? = null,
    val windGustKmh: Double? = null,
    val windDirectionDeg: Int? = null,
    val pressureHpa: Double? = null,
    val uvIndex: Double? = null,
    val precipitationMm: Double? = null,
    val weatherCode: WmoWeatherCode = WmoWeatherCode(0),
    val isDay: Boolean = true,
)

@Serializable
data class HourlyForecast(
    val epochSeconds: Long,
    val temperatureC: Double,
    val apparentTemperatureC: Double? = null,
    val precipitationMm: Double = 0.0,
    val precipitationProbabilityPercent: Int? = null,
    val windSpeedKmh: Double? = null,
    val windGustKmh: Double? = null,
    val pressureHpa: Double? = null,
    val uvIndex: Double? = null,
    val humidityPercent: Int? = null,
    val soilTemperature0cmC: Double? = null,
    val capeJKg: Double? = null,
    val weatherCode: WmoWeatherCode = WmoWeatherCode(0),
    val isDay: Boolean = true,
)

@Serializable
data class DailyForecast(
    val dateIso: String,
    val minTempC: Double,
    val maxTempC: Double,
    val precipitationSumMm: Double = 0.0,
    val precipitationProbabilityMaxPercent: Int? = null,
    val windSpeedMaxKmh: Double? = null,
    val uvIndexMax: Double? = null,
    val sunriseEpochSeconds: Long? = null,
    val sunsetEpochSeconds: Long? = null,
    val weatherCode: WmoWeatherCode = WmoWeatherCode(0),
)

@Serializable
data class ModelHourlySeries(
    val model: WeatherModelId,
    val hours: List<HourlyForecast>,
)

@Serializable
enum class WarningSeverity(val level: Int) {
    LEVEL_1(1),
    LEVEL_2(2),
    LEVEL_3(3),
}

@Serializable
data class ImgwWarning(
    val id: String,
    val eventName: String,
    val severity: WarningSeverity,
    val description: String,
    val validFromEpochSeconds: Long,
    val validToEpochSeconds: Long,
    val terytPowiaty: List<String> = emptyList(),
    val probabilityPercent: Int? = null,
)

@Serializable
enum class AirQualityIndex(val polishLabel: String) {
    VERY_GOOD("Bardzo dobry"),
    GOOD("Dobry"),
    MODERATE("Umiarkowany"),
    SUFFICIENT("Dostateczny"),
    BAD("Zły"),
    VERY_BAD("Bardzo zły"),
    UNKNOWN("Brak danych"),
}

@Serializable
data class AirQualitySnapshot(
    val pm25: Double? = null,
    val pm10: Double? = null,
    val index: AirQualityIndex = AirQualityIndex.UNKNOWN,
    val stationName: String? = null,
    val stationDistanceKm: Double? = null,
    val sourceLabel: String,
    val isForecastFallback: Boolean = false,
    val hourlyForecast: List<AirQualityHour> = emptyList(),
)

@Serializable
data class AirQualityHour(
    val epochSeconds: Long,
    val pm25: Double? = null,
    val pm10: Double? = null,
    val europeanAqi: Int? = null,
)

/** Pomiar ze stacji synoptycznej IMGW-PIB (dopasowanej po nazwie miejscowości). */
@Serializable
data class StationObservation(
    val stationId: String,
    val stationName: String,
    val measuredAtEpochSeconds: Long,
    val temperatureC: Double? = null,
    val windSpeedMs: Double? = null,
    val windDirectionDeg: Int? = null,
    val humidityPercent: Double? = null,
    val precipitationSumMm: Double? = null,
    val pressureHpa: Double? = null,
)

@Serializable
data class WeatherSnapshot(
    val cityId: String,
    val cityName: String,
    val fetchedAtEpochMillis: Long,
    val activeModel: WeatherModelId,
    val sourceLabel: String,
    val isFallbackSource: Boolean = false,
    val current: CurrentWeather,
    val hourly: List<HourlyForecast>,
    val daily: List<DailyForecast>,
    val warnings: List<ImgwWarning> = emptyList(),
    val airQuality: AirQualitySnapshot? = null,
    @Serializable(with = KnownModelSeriesListSerializer::class)
    val modelSeries: List<ModelHourlySeries> = emptyList(),
    val stationObservation: StationObservation? = null,
) {
    fun isFresh(nowEpochMillis: Long, ttlMillis: Long = DEFAULT_TTL_MILLIS): Boolean =
        (nowEpochMillis - fetchedAtEpochMillis) in 0..ttlMillis

    companion object {
        const val DEFAULT_TTL_MILLIS: Long = 30L * 60L * 1000L
    }
}
