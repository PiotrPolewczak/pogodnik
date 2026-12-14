package pl.pogodnik.data.imgw

import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.double
import pl.pogodnik.data.net.int
import pl.pogodnik.data.net.string
import pl.pogodnik.data.net.stringOrNull
import pl.pogodnik.domain.model.ImgwWarning
import pl.pogodnik.domain.model.StationObservation
import pl.pogodnik.domain.model.WarningSeverity

/**
 * Oficjalne API IMGW-PIB (`danepubliczne.imgw.pl`). Nieoficjalne `meteo.imgw.pl` (OSMET) pozostaje
 * za flagą `experimentalImgwOsmetEnabled` i nie jest używane w MVP.
 */
class ImgwClient(
    private val http: HttpJsonClient,
    private val base: HttpUrl = "https://danepubliczne.imgw.pl/".toHttpUrl(),
) {
    suspend fun synop(): List<StationObservation> =
        ImgwParser.parseSynop(http.get(base.newBuilder().addPathSegments("api/data/synop").build()) as? JsonArray)

    suspend fun warnings(): List<ImgwWarning> =
        ImgwParser.parseWarnings(http.get(base.newBuilder().addPathSegments("api/data/warningsmeteo").build()) as? JsonArray)
}

object ImgwParser {
    private val WARSAW: ZoneId = ZoneId.of("Europe/Warsaw")
    private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun parseWarnings(array: JsonArray?): List<ImgwWarning> =
        array.orEmpty().mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val severity = when (o.int("stopien")) {
                1 -> WarningSeverity.LEVEL_1
                2 -> WarningSeverity.LEVEL_2
                3 -> WarningSeverity.LEVEL_3
                else -> return@mapNotNull null
            }
            ImgwWarning(
                id = o.string("id") ?: return@mapNotNull null,
                eventName = o.string("nazwa_zdarzenia") ?: return@mapNotNull null,
                severity = severity,
                description = o.string("tresc").orEmpty(),
                validFromEpochSeconds = parseLocal(o.string("obowiazuje_od")) ?: return@mapNotNull null,
                validToEpochSeconds = parseLocal(o.string("obowiazuje_do")) ?: return@mapNotNull null,
                terytPowiaty = (o["teryt"] as? JsonArray)?.mapNotNull { it.stringOrNull() }.orEmpty(),
                probabilityPercent = o.int("prawdopodobienstwo"),
            )
        }

    /**
     * `godzina_pomiaru` traktujemy jako UTC (konwencja depesz SYNOP). Pole `id_stacji` to numer WMO stacji.
     */
    fun parseSynop(array: JsonArray?): List<StationObservation> =
        array.orEmpty().mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val date = o.string("data_pomiaru")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: return@mapNotNull null
            val hour = o.int("godzina_pomiaru") ?: return@mapNotNull null
            StationObservation(
                stationId = o.string("id_stacji") ?: return@mapNotNull null,
                stationName = o.string("stacja") ?: return@mapNotNull null,
                measuredAtEpochSeconds = date.atTime(hour, 0).toEpochSecond(ZoneOffset.UTC),
                temperatureC = o.double("temperatura"),
                windSpeedMs = o.double("predkosc_wiatru"),
                windDirectionDeg = o.int("kierunek_wiatru"),
                humidityPercent = o.double("wilgotnosc_wzgledna"),
                precipitationSumMm = o.double("suma_opadu"),
                pressureHpa = o.double("cisnienie"),
            )
        }

    /** Stacja synoptyczna o tej samej nazwie co miejscowość („Bielsko-Biała” ≙ „Bielsko Biała”). */
    fun matchStation(stations: List<StationObservation>, cityName: String): StationObservation? {
        val key = normalizeName(cityName)
        return stations.firstOrNull { normalizeName(it.stationName) == key }
    }

    fun normalizeName(name: String): String =
        Normalizer.normalize(name.lowercase().replace('ł', 'l'), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    private fun parseLocal(value: String?): Long? = value?.let {
        runCatching { LocalDateTime.parse(it, DATE_TIME).atZone(WARSAW).toEpochSecond() }.getOrNull()
    }
}
