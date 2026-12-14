package pl.pogodnik.data.gios

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.double
import pl.pogodnik.data.net.int
import pl.pogodnik.data.net.long
import pl.pogodnik.data.net.obj
import pl.pogodnik.data.net.objects
import pl.pogodnik.data.net.string
import pl.pogodnik.domain.model.AirQualityIndex
import pl.pogodnik.domain.model.GeoPoint

@Serializable
data class GiosStation(val id: Long, val name: String, val city: String?, val location: GeoPoint)

data class GiosSensor(val id: Long, val code: String)

/** API GIOŚ PJP v1 (klucze JSON są długimi polskimi etykietami, stąd stałe poniżej). */
class GiosClient(
    private val http: HttpJsonClient,
    private val base: HttpUrl = "https://api.gios.gov.pl/".toHttpUrl(),
) {
    suspend fun stations(): List<GiosStation> {
        val result = mutableListOf<GiosStation>()
        var page = 0
        do {
            val url = base.newBuilder().addPathSegments("pjp-api/v1/rest/station/findAll")
                .addQueryParameter("size", "500")
                .addQueryParameter("page", page.toString())
                .build()
            val root = http.get(url) as? JsonObject ?: break
            result += GiosParser.parseStations(root)
            val totalPages = root.int("totalPages") ?: 1
            page++
        } while (page < totalPages && page < MAX_PAGES)
        return result
    }

    suspend fun sensors(stationId: Long): List<GiosSensor> =
        GiosParser.parseSensors(get("pjp-api/v1/rest/station/sensors/$stationId"))

    /** Najnowsza niepusta wartość pomiaru (API zwraca listę od najnowszej, z `null` dla brakujących godzin). */
    suspend fun latestValue(sensorId: Long): Double? =
        GiosParser.parseLatestValue(get("pjp-api/v1/rest/data/getData/$sensorId", "size" to "24"))

    suspend fun aqIndex(stationId: Long): AirQualityIndex =
        GiosParser.parseIndex(get("pjp-api/v1/rest/aqindex/getIndex/$stationId"))

    private suspend fun get(path: String, vararg query: Pair<String, String>): JsonObject? {
        val url = base.newBuilder().addPathSegments(path).apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        return http.get(url) as? JsonObject
    }

    private companion object {
        const val MAX_PAGES = 10
    }
}

object GiosParser {
    fun parseStations(root: JsonObject): List<GiosStation> =
        root.objects("Lista stacji pomiarowych").mapNotNull { s ->
            GiosStation(
                id = s.long("Identyfikator stacji") ?: return@mapNotNull null,
                name = s.string("Nazwa stacji") ?: return@mapNotNull null,
                city = s.string("Nazwa miasta"),
                location = GeoPoint(
                    latitude = s.double("WGS84 φ N") ?: return@mapNotNull null,
                    longitude = s.double("WGS84 λ E") ?: return@mapNotNull null,
                ),
            )
        }

    fun parseSensors(root: JsonObject?): List<GiosSensor> =
        root?.objects("Lista stanowisk pomiarowych dla podanej stacji").orEmpty().mapNotNull { s ->
            GiosSensor(
                id = s.long("Identyfikator stanowiska") ?: return@mapNotNull null,
                code = s.string("Wskaźnik - kod") ?: return@mapNotNull null,
            )
        }

    fun parseLatestValue(root: JsonObject?): Double? =
        root?.objects("Lista danych pomiarowych").orEmpty().firstNotNullOfOrNull { it.double("Wartość") }

    fun parseIndex(root: JsonObject?): AirQualityIndex {
        val index = root?.obj("AqIndex") ?: return AirQualityIndex.UNKNOWN
        return when (index.string("Nazwa kategorii indeksu")?.lowercase()) {
            "bardzo dobry" -> AirQualityIndex.VERY_GOOD
            "dobry" -> AirQualityIndex.GOOD
            "umiarkowany" -> AirQualityIndex.MODERATE
            "dostateczny" -> AirQualityIndex.SUFFICIENT
            "zły" -> AirQualityIndex.BAD
            "bardzo zły" -> AirQualityIndex.VERY_BAD
            else -> AirQualityIndex.UNKNOWN
        }
    }
}
