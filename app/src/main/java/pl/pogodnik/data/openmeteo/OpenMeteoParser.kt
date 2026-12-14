package pl.pogodnik.data.openmeteo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import pl.pogodnik.data.net.doubleOrNull
import pl.pogodnik.data.net.intOrNull
import pl.pogodnik.data.net.longOrNull
import pl.pogodnik.data.net.obj
import pl.pogodnik.data.net.objects
import pl.pogodnik.data.net.string
import pl.pogodnik.domain.model.AirQualityHour
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.DailyForecast
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WmoWeatherCode

/** Identyfikatory modeli w parametrze `models=` Open-Meteo. */
val WeatherModelId.openMeteoKey: String?
    get() = when (this) {
        WeatherModelId.ICON_SEAMLESS -> "icon_seamless"
        WeatherModelId.ECMWF_IFS -> "ecmwf_ifs025"
        WeatherModelId.GFS_SEAMLESS -> "gfs_seamless"
        else -> null
    }

/** Modele pobierane z Open-Meteo w jednym zapytaniu (kolejność = priorytet fallbacku w MVP). */
val OPEN_METEO_MODELS: List<WeatherModelId> = listOf(
    WeatherModelId.ICON_SEAMLESS,
    WeatherModelId.ECMWF_IFS,
    WeatherModelId.GFS_SEAMLESS,
)

data class OpenMeteoForecast(
    val current: CurrentWeather?,
    val hourly: Map<WeatherModelId, List<HourlyForecast>>,
    val daily: Map<WeatherModelId, List<DailyForecast>>,
    val utcOffsetSeconds: Int,
)

data class OpenMeteoAirQuality(
    val pm25: Double?,
    val pm10: Double?,
    val europeanAqi: Int?,
    val hourly: List<AirQualityHour>,
)

/**
 * Parser odpowiedzi Open-Meteo odporny na brak kolumn: przy wielu modelach zmienne mają sufiks `_<model>`,
 * przy jednym modelu sufiksu brak, a niektóre modele w ogóle nie zwracają części zmiennych
 * (np. `icon_d2` poza domeną albo `uv_index` dla ECMWF). Model bez temperatury jest pomijany.
 */
object OpenMeteoParser {

    fun parseForecast(root: JsonObject, models: List<WeatherModelId>): OpenMeteoForecast {
        val hourlyBlock = root.obj("hourly")
        val dailyBlock = root.obj("daily")
        val single = models.size == 1
        val offset = root["utc_offset_seconds"].intOrNull() ?: 0
        val hourly = models.mapNotNull { model ->
            val rows = hourlyBlock?.let { parseHourly(it, model, single) }.orEmpty()
            if (rows.isEmpty()) null else model to rows
        }.toMap()
        val daily = models.mapNotNull { model ->
            val rows = dailyBlock?.let { parseDaily(it, model, single, offset) }.orEmpty()
            if (rows.isEmpty()) null else model to rows
        }.toMap()
        return OpenMeteoForecast(
            current = root.obj("current")?.let(::parseCurrent),
            hourly = hourly,
            daily = daily,
            utcOffsetSeconds = offset,
        )
    }

    fun parseAirQuality(root: JsonObject): OpenMeteoAirQuality {
        val current = root.obj("current")
        val hourly = root.obj("hourly")
        val times = hourly?.get("time") as? JsonArray
        val hours = times?.mapIndexedNotNull { i, t ->
            val epoch = t.longOrNull() ?: return@mapIndexedNotNull null
            AirQualityHour(
                epochSeconds = epoch,
                pm25 = hourly.column("pm2_5")?.getOrNull(i).doubleOrNull(),
                pm10 = hourly.column("pm10")?.getOrNull(i).doubleOrNull(),
                europeanAqi = hourly.column("european_aqi")?.getOrNull(i).intOrNull(),
            )
        }.orEmpty()
        return OpenMeteoAirQuality(
            pm25 = current?.get("pm2_5").doubleOrNull(),
            pm10 = current?.get("pm10").doubleOrNull(),
            europeanAqi = current?.get("european_aqi").intOrNull(),
            hourly = hours,
        )
    }

    fun parseSearch(root: JsonObject): List<PlaceSearchResult> =
        root.objects("results").mapNotNull { r ->
            val lat = r["latitude"].doubleOrNull() ?: return@mapNotNull null
            val lon = r["longitude"].doubleOrNull() ?: return@mapNotNull null
            val name = r.string("name") ?: return@mapNotNull null
            PlaceSearchResult(
                name = name,
                region = r.string("admin1"),
                countryCode = r.string("country_code"),
                location = GeoPoint(lat, lon),
                source = "Open-Meteo",
                sourceId = r.string("id"),
            )
        }

    private fun parseCurrent(c: JsonObject): CurrentWeather? {
        val temp = c["temperature_2m"].doubleOrNull() ?: return null
        return CurrentWeather(
            temperatureC = temp,
            apparentTemperatureC = c["apparent_temperature"].doubleOrNull(),
            humidityPercent = c["relative_humidity_2m"].intOrNull(),
            windSpeedKmh = c["wind_speed_10m"].doubleOrNull(),
            windGustKmh = c["wind_gusts_10m"].doubleOrNull(),
            windDirectionDeg = c["wind_direction_10m"].intOrNull(),
            pressureHpa = c["pressure_msl"].doubleOrNull(),
            precipitationMm = c["precipitation"].doubleOrNull(),
            weatherCode = WmoWeatherCode(c["weather_code"].intOrNull() ?: 0),
            isDay = (c["is_day"].intOrNull() ?: 1) == 1,
        )
    }

    /** Godziny z odpowiedzi bez parametru `models` (kolumny bez przyrostka modelu). */
    fun parseHourlyBestMatch(root: JsonObject): List<HourlyForecast> =
        (root["hourly"] as? JsonObject)?.let { parseHourly(it, WeatherModelId.ICON_SEAMLESS, single = true) }.orEmpty()

    private fun parseHourly(block: JsonObject, model: WeatherModelId, single: Boolean): List<HourlyForecast> {
        val times = block["time"] as? JsonArray ?: return emptyList()
        fun col(name: String) = block.column(name, model, single)
        val temp = col("temperature_2m") ?: return emptyList()
        val apparent = col("apparent_temperature")
        val precip = col("precipitation")
        val precipProb = col("precipitation_probability")
        val wind = col("wind_speed_10m")
        val gust = col("wind_gusts_10m")
        val pressure = col("pressure_msl")
        val uv = col("uv_index")
        val humidity = col("relative_humidity_2m")
        val soil = col("soil_temperature_0cm")
        val cape = col("cape")
        val code = col("weather_code")
        val isDay = col("is_day")
        return times.mapIndexedNotNull { i, t ->
            val epoch = t.longOrNull() ?: return@mapIndexedNotNull null
            // Koniec horyzontu modelu = brak temperatury; takie godziny pomijamy zamiast wstawiać zera.
            val temperature = temp.getOrNull(i).doubleOrNull() ?: return@mapIndexedNotNull null
            HourlyForecast(
                epochSeconds = epoch,
                temperatureC = temperature,
                apparentTemperatureC = apparent?.getOrNull(i).doubleOrNull(),
                precipitationMm = precip?.getOrNull(i).doubleOrNull() ?: 0.0,
                precipitationProbabilityPercent = precipProb?.getOrNull(i).intOrNull(),
                windSpeedKmh = wind?.getOrNull(i).doubleOrNull(),
                windGustKmh = gust?.getOrNull(i).doubleOrNull(),
                pressureHpa = pressure?.getOrNull(i).doubleOrNull(),
                uvIndex = uv?.getOrNull(i).doubleOrNull(),
                humidityPercent = humidity?.getOrNull(i).intOrNull(),
                soilTemperature0cmC = soil?.getOrNull(i).doubleOrNull(),
                capeJKg = cape?.getOrNull(i).doubleOrNull(),
                weatherCode = WmoWeatherCode(code?.getOrNull(i).intOrNull() ?: 0),
                isDay = (isDay?.getOrNull(i).intOrNull() ?: 1) == 1,
            )
        }
    }

    private fun parseDaily(
        block: JsonObject,
        model: WeatherModelId,
        single: Boolean,
        utcOffsetSeconds: Int,
    ): List<DailyForecast> {
        val times = block["time"] as? JsonArray ?: return emptyList()
        fun col(name: String) = block.column(name, model, single)
        val max = col("temperature_2m_max") ?: return emptyList()
        val min = col("temperature_2m_min") ?: return emptyList()
        val precipSum = col("precipitation_sum")
        val precipProb = col("precipitation_probability_max")
        val wind = col("wind_speed_10m_max")
        val uv = col("uv_index_max")
        val sunrise = col("sunrise")
        val sunset = col("sunset")
        val code = col("weather_code")
        return times.mapIndexedNotNull { i, t ->
            val maxT = max.getOrNull(i).doubleOrNull() ?: return@mapIndexedNotNull null
            val minT = min.getOrNull(i).doubleOrNull() ?: return@mapIndexedNotNull null
            DailyForecast(
                dateIso = t.longOrNull()?.let { epochDayIso(it, utcOffsetSeconds) } ?: return@mapIndexedNotNull null,
                minTempC = minT,
                maxTempC = maxT,
                precipitationSumMm = precipSum?.getOrNull(i).doubleOrNull() ?: 0.0,
                precipitationProbabilityMaxPercent = precipProb?.getOrNull(i).intOrNull(),
                windSpeedMaxKmh = wind?.getOrNull(i).doubleOrNull(),
                uvIndexMax = uv?.getOrNull(i).doubleOrNull(),
                sunriseEpochSeconds = sunrise?.getOrNull(i).longOrNull(),
                sunsetEpochSeconds = sunset?.getOrNull(i).longOrNull(),
                weatherCode = WmoWeatherCode(code?.getOrNull(i).intOrNull() ?: 0),
            )
        }
    }

    // Przy timeformat=unixtime dzień to północ czasu lokalnego zapisana jako epoch; data ISO liczona w strefie odpowiedzi.
    private fun epochDayIso(epochSeconds: Long, utcOffsetSeconds: Int): String =
        java.time.Instant.ofEpochSecond(epochSeconds)
            .atOffset(java.time.ZoneOffset.ofTotalSeconds(utcOffsetSeconds))
            .toLocalDate()
            .toString()
}

private fun JsonObject.column(name: String, model: WeatherModelId? = null, single: Boolean = true): JsonArray? {
    val key = model?.openMeteoKey
    val suffixed = key?.let { this["${name}_$it"] as? JsonArray }
    val plain = if (single || key == null) this[name] as? JsonArray else null
    val column = suffixed ?: plain ?: return null
    return column.takeIf { values -> values.any { it.doubleOrNull() != null } }
}

private fun JsonArray.getOrNull(index: Int): JsonElement? = if (index in indices) this[index] else null
