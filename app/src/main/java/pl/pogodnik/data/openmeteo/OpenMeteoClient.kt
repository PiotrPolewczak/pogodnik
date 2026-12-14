package pl.pogodnik.data.openmeteo

import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.WeatherModelId

/**
 * Klient Open-Meteo (dane niekomercyjne, CC BY 4.0). Adresy bazowe są wstrzykiwane,
 * aby testy mogły kierować ruch na `MockWebServer`.
 */
class OpenMeteoClient(
    private val http: HttpJsonClient,
    private val forecastBase: HttpUrl = "https://api.open-meteo.com/".toHttpUrl(),
    private val airQualityBase: HttpUrl = "https://air-quality-api.open-meteo.com/".toHttpUrl(),
    private val geocodingBase: HttpUrl = "https://geocoding-api.open-meteo.com/".toHttpUrl(),
) {

    /**
     * Zbiorcze zapytanie dla wielu punktów trasy (zad. 8.1): jedno żądanie `latitude=a,b,c&longitude=x,y,z`,
     * model „best match”, 8 dni (wyjazd do 7 dni naprzód). Wynik w kolejności punktów.
     */
    suspend fun forecastMany(points: List<GeoPoint>): List<List<pl.pogodnik.domain.model.HourlyForecast>> {
        val url = forecastBase.newBuilder().addPathSegments("v1/forecast")
            .addQueryParameter("latitude", points.joinToString(",") { "%.4f".format(java.util.Locale.ROOT, it.latitude) })
            .addQueryParameter("longitude", points.joinToString(",") { "%.4f".format(java.util.Locale.ROOT, it.longitude) })
            .addQueryParameter("hourly", "temperature_2m,precipitation,weather_code,wind_speed_10m,wind_gusts_10m,is_day")
            .addQueryParameter("forecast_days", "8")
            .addQueryParameter("timezone", "GMT")
            .addQueryParameter("timeformat", "unixtime")
            .build()
        val root = http.get(url)
        val items = (root as? kotlinx.serialization.json.JsonArray)?.map { it.jsonObject } ?: listOf(root.jsonObject)
        return items.map(OpenMeteoParser::parseHourlyBestMatch)
    }

    suspend fun forecast(point: GeoPoint, models: List<WeatherModelId> = OPEN_METEO_MODELS): OpenMeteoForecast {
        val keys = models.mapNotNull { it.openMeteoKey }
        require(keys.isNotEmpty()) { "Brak modeli Open-Meteo do pobrania" }
        val url = forecastBase.newBuilder()
            .addPathSegments("v1/forecast")
            .coordinates(point)
            .addQueryParameter("current", CURRENT_VARS)
            .addQueryParameter("hourly", HOURLY_VARS)
            .addQueryParameter("daily", DAILY_VARS)
            .addQueryParameter("models", keys.joinToString(","))
            .addQueryParameter("timezone", "Europe/Warsaw")
            .addQueryParameter("timeformat", "unixtime")
            .addQueryParameter("forecast_days", "7")
            .addQueryParameter("wind_speed_unit", "kmh")
            .build()
        val root = http.get(url) as? JsonObject ?: error("Nieoczekiwana odpowiedź Open-Meteo")
        return OpenMeteoParser.parseForecast(root, models.filter { it.openMeteoKey != null })
    }

    suspend fun airQuality(point: GeoPoint): OpenMeteoAirQuality {
        val url = airQualityBase.newBuilder()
            .addPathSegments("v1/air-quality")
            .coordinates(point)
            .addQueryParameter("current", "pm10,pm2_5,european_aqi")
            .addQueryParameter("hourly", "pm10,pm2_5,european_aqi")
            .addQueryParameter("timezone", "Europe/Warsaw")
            .addQueryParameter("timeformat", "unixtime")
            .addQueryParameter("forecast_days", "2")
            .build()
        val root = http.get(url) as? JsonObject ?: error("Nieoczekiwana odpowiedź Open-Meteo AQ")
        return OpenMeteoParser.parseAirQuality(root)
    }

    /** Wyszukiwanie po nazwie; Open-Meteo nie dopasowuje polskich kodów pocztowych (pusta lista). */
    suspend fun search(query: String, count: Int = 10): List<PlaceSearchResult> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()
        val url = geocodingBase.newBuilder()
            .addPathSegments("v1/search")
            .addQueryParameter("name", trimmed)
            .addQueryParameter("count", count.toString())
            .addQueryParameter("language", "pl")
            .addQueryParameter("format", "json")
            .build()
        val root = http.get(url) as? JsonObject ?: return emptyList()
        return OpenMeteoParser.parseSearch(root)
    }

    private fun HttpUrl.Builder.coordinates(point: GeoPoint): HttpUrl.Builder =
        addQueryParameter("latitude", "%.4f".format(Locale.ROOT, point.latitude))
            .addQueryParameter("longitude", "%.4f".format(Locale.ROOT, point.longitude))

    private companion object {
        const val CURRENT_VARS = "temperature_2m,apparent_temperature,relative_humidity_2m,is_day,precipitation," +
            "weather_code,pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m"
        const val HOURLY_VARS = "temperature_2m,apparent_temperature,relative_humidity_2m,precipitation," +
            "precipitation_probability,weather_code,pressure_msl,wind_speed_10m,wind_gusts_10m,uv_index," +
            "soil_temperature_0cm,cape,is_day"
        const val DAILY_VARS = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum," +
            "precipitation_probability_max,wind_speed_10m_max,uv_index_max,sunrise,sunset"
    }
}
