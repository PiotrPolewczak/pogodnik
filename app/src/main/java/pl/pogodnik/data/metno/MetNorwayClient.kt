package pl.pogodnik.data.metno

import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.arr
import pl.pogodnik.data.net.double
import pl.pogodnik.data.net.obj
import pl.pogodnik.data.net.rounded
import pl.pogodnik.data.net.stringOrNull
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.WmoWeatherCode

/**
 * MET Norway `locationforecast/2.0/compact` (zad. 6.1), zgodnie z warunkami API:
 * współrzędne zaokrąglone do 4 miejsc, identyfikujący `User-Agent` (ustawiany w kliencie HTTP),
 * brak zapytań przed `Expires` i zapytania warunkowe `If-Modified-Since` (304 → dane z pamięci).
 */
class MetNorwayClient(
    private val http: HttpJsonClient,
    private val baseUrl: HttpUrl = "https://api.met.no/weatherapi/locationforecast/2.0/".toHttpUrl(),
    private val load: suspend (String) -> MetNorwayCacheEntry? = { null },
    private val save: suspend (String, MetNorwayCacheEntry) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val memory = mutableMapOf<String, MetNorwayCacheEntry>()

    /** Godziny prognozy dla punktu (z pamięci, jeśli serwer jeszcze ich nie odświeżył). */
    suspend fun forecast(point: GeoPoint): List<HourlyForecast> = mutex.withLock {
        val p = point.rounded(4)
        val key = "%.4f,%.4f".format(java.util.Locale.ROOT, p.latitude, p.longitude)
        val cached = memory[key] ?: load(key)?.also { memory[key] = it }
        if (cached != null && cached.expiresEpochMillis > now()) return@withLock cached.hours

        val url = baseUrl.newBuilder().addPathSegment("compact")
            .addQueryParameter("lat", "%.4f".format(java.util.Locale.ROOT, p.latitude))
            .addQueryParameter("lon", "%.4f".format(java.util.Locale.ROOT, p.longitude))
            .build()
        val response = http.getConditional(url, cached?.lastModified)
        val hours = response.body?.let(MetNorwayParser::parse) ?: cached?.hours.orEmpty()
        val entry = MetNorwayCacheEntry(
            // Bez Expires przyjmujemy 30 min, by nie odpytywać serwera częściej niż on aktualizuje dane.
            expiresEpochMillis = response.expiresEpochMillis ?: (now() + 30 * 60_000L),
            lastModified = response.lastModified,
            hours = hours,
        )
        memory[key] = entry
        save(key, entry)
        hours
    }
}

@Serializable
data class MetNorwayCacheEntry(val expiresEpochMillis: Long, val lastModified: String?, val hours: List<HourlyForecast>)

object MetNorwayParser {
    fun parse(root: JsonElement): List<HourlyForecast> {
        val series = root.jsonObject.obj("properties")?.arr("timeseries") ?: return emptyList()
        return series.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val time = o["time"].stringOrNull()?.let { Instant.parse(it).epochSecond } ?: return@mapNotNull null
            val data = o.obj("data") ?: return@mapNotNull null
            val instant = data.obj("instant")?.obj("details") ?: return@mapNotNull null
            val temperature = instant.double("air_temperature") ?: return@mapNotNull null
            // Kolejne godziny mają next_1_hours; dalsze punkty (co 6 h) tylko next_6_hours — opad jako średnia mm/h,
            // bez interpolacji między punktami (6.2: brak interpolacji po skokach 6 h).
            val (period, hours) = when {
                data.obj("next_1_hours") != null -> data.obj("next_1_hours") to 1
                data.obj("next_6_hours") != null -> data.obj("next_6_hours") to 6
                else -> data.obj("next_12_hours") to 12
            }
            val symbol = period?.obj("summary")?.get("symbol_code").stringOrNull()
            val precipitation = period?.obj("details")?.double("precipitation_amount")?.div(hours) ?: 0.0
            HourlyForecast(
                epochSeconds = time,
                temperatureC = temperature,
                precipitationMm = precipitation,
                precipitationProbabilityPercent = period?.obj("details")?.double("probability_of_precipitation")?.toInt(),
                windSpeedKmh = instant.double("wind_speed")?.times(3.6),
                windGustKmh = instant.double("wind_speed_of_gust")?.times(3.6),
                pressureHpa = instant.double("air_pressure_at_sea_level"),
                humidityPercent = instant.double("relative_humidity")?.toInt(),
                weatherCode = WmoWeatherCode(symbolToWmo(symbol)),
                isDay = symbol?.endsWith("_night") != true,
            )
        }
    }

    /**
     * Symbol MET Norway (bez przyrostka `_day`/`_night`/`_polartwilight`) → kod WMO używany w aplikacji.
     * Deszcz ze śniegiem (sleet) mapujemy na śnieg, nie na marznący opad, żeby nie wywoływać fałszywych alertów gołoledzi.
     */
    fun symbolToWmo(symbol: String?): Int {
        val s = symbol?.substringBefore('_') ?: return 3
        return when {
            "thunder" in s -> if (s.startsWith("heavy")) 99 else 95
            s == "clearsky" -> 0
            s == "fair" -> 1
            s == "partlycloudy" -> 2
            s == "cloudy" -> 3
            s == "fog" -> 45
            s == "lightrainshowers" -> 80
            s == "rainshowers" -> 81
            s == "heavyrainshowers" -> 82
            s == "lightrain" -> 61
            s == "rain" -> 63
            s == "heavyrain" -> 65
            s.endsWith("snowshowers") || s.endsWith("sleetshowers") -> if (s.startsWith("heavy")) 86 else 85
            s == "lightsnow" || s == "lightsleet" -> 71
            s == "snow" || s == "sleet" -> 73
            s == "heavysnow" || s == "heavysleet" -> 75
            else -> 3
        }
    }
}
