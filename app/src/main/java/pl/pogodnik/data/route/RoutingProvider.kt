package pl.pogodnik.data.route

import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.HttpStatusException
import pl.pogodnik.data.net.HttpsEndpoint
import pl.pogodnik.data.net.arr
import pl.pogodnik.data.net.distanceKmTo
import pl.pogodnik.data.net.doubleOrNull
import pl.pogodnik.data.net.obj
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.RoutingProviderId

/** Brak skonfigurowanego dostawcy tras — żadne żądanie trasowania nie zostało wysłane. */
class RoutingNotConfiguredException : IllegalStateException("Nie skonfigurowano dostawcy tras")

/** Dostawca odrzucił klucz (HTTP 401/403). */
class RoutingKeyRejectedException(cause: Throwable) : IllegalStateException("Klucz dostawcy tras odrzucony", cause)

/**
 * Wybór dostawcy tras z ustawień (spec `driver-route-weather`): OpenRouteService z kluczem użytkownika (BYOK, klucz
 * w `SecretStore`) albo własny serwer OSRM (tylko HTTPS). Publiczny serwer demonstracyjny OSRM nie jest używany.
 */
class RoutingProvider(
    private val settings: suspend () -> AppSettings,
    private val orsKey: suspend () -> String?,
    private val openRouteService: suspend (key: String, stops: List<GeoPoint>) -> RouteGeometry,
    private val osrm: suspend (base: HttpUrl, stops: List<GeoPoint>) -> RouteGeometry,
) {
    suspend fun isConfigured(): Boolean = when (settings().routingProvider) {
        RoutingProviderId.NONE -> false
        RoutingProviderId.OPENROUTESERVICE -> !orsKey().isNullOrBlank()
        RoutingProviderId.OSRM -> osrmBase(settings()) != null
    }

    suspend fun route(stops: List<GeoPoint>): RouteGeometry {
        val s = settings()
        return when (s.routingProvider) {
            RoutingProviderId.NONE -> throw RoutingNotConfiguredException()
            RoutingProviderId.OPENROUTESERVICE -> {
                val key = orsKey()?.takeIf { it.isNotBlank() } ?: throw RoutingNotConfiguredException()
                rejectedKeyAware { openRouteService(key, stops) }
            }
            RoutingProviderId.OSRM -> osrm(osrmBase(s) ?: throw RoutingNotConfiguredException(), stops)
        }
    }

    private fun osrmBase(s: AppSettings): HttpUrl? =
        s.osrmBaseUrl.trim().takeIf { it.isNotEmpty() && HttpsEndpoint.error(it) == null }
            ?.let { HttpsEndpoint.parseOr(it, PLACEHOLDER) }

    private suspend fun rejectedKeyAware(block: suspend () -> RouteGeometry): RouteGeometry = try {
        block()
    } catch (e: HttpStatusException) {
        if (e.code == 401 || e.code == 403) throw RoutingKeyRejectedException(e) else throw e
    }

    private companion object {
        val PLACEHOLDER = "https://invalid.invalid/".toHttpUrl()
    }
}

/** OpenRouteService (HeiGIT) — `POST …/v2/directions/driving-car/geojson`, klucz w nagłówku `Authorization`. */
class OpenRouteServiceClient(
    private val http: HttpJsonClient,
    /** `api.openrouteservice.org` zwraca już 410 Gone — aktualny adres to `api.heigit.org/openrouteservice/`. */
    private val baseUrl: HttpUrl = "https://api.heigit.org/openrouteservice/".toHttpUrl(),
) {
    suspend fun route(apiKey: String, stops: List<GeoPoint>): RouteGeometry {
        val url = baseUrl.newBuilder().addPathSegments("v2/directions/driving-car/geojson").build()
        val body = buildJsonObject {
            put("coordinates", buildJsonArray {
                stops.forEach { p ->
                    add(buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive(round5(p.longitude)))
                        add(kotlinx.serialization.json.JsonPrimitive(round5(p.latitude)))
                    })
                }
            })
            put("instructions", true)
            put("language", "pl")
        }
        return OpenRouteServiceParser.parse(
            http.post(url, body, headers = mapOf("Authorization" to apiKey, "Accept" to "application/geo+json, application/json")),
        )
    }

    private fun round5(v: Double) = String.format(Locale.ROOT, "%.5f", v).toDouble()
}

object OpenRouteServiceParser {
    /**
     * GeoJSON: `features[0].geometry.coordinates` = `[lon, lat]`, a `properties.segments[].steps[]` mają `duration`
     * i zakres punktów `way_points`. Czas kroku rozkładamy na jego odcinki proporcjonalnie do długości.
     */
    fun parse(root: JsonElement): RouteGeometry {
        val feature = root.jsonObject.arr("features")?.firstOrNull() as? JsonObject ?: error("OpenRouteService: brak trasy")
        val coords = feature.obj("geometry")?.arr("coordinates").orEmpty().mapNotNull { c ->
            val a = c as? JsonArray ?: return@mapNotNull null
            val lon = a.getOrNull(0).doubleOrNull() ?: return@mapNotNull null
            val lat = a.getOrNull(1).doubleOrNull() ?: return@mapNotNull null
            GeoPoint(lat, lon)
        }
        if (coords.size < 2) error("OpenRouteService: brak geometrii")
        val props = feature.obj("properties")
        val summary = props?.obj("summary")
        val totalDuration = summary?.get("duration").doubleOrNull() ?: 0.0
        val lengths = coords.zipWithNext { a, b -> a.distanceKmTo(b) }

        val segmentSeconds = DoubleArray(lengths.size)
        var covered = false
        props?.arr("segments").orEmpty().forEach { seg ->
            (seg as? JsonObject)?.arr("steps").orEmpty().forEach { st ->
                val step = st as? JsonObject ?: return@forEach
                val wp = step.arr("way_points") ?: return@forEach
                val from = wp.getOrNull(0).doubleOrNull()?.toInt() ?: return@forEach
                val to = wp.getOrNull(1).doubleOrNull()?.toInt() ?: return@forEach
                val duration = step["duration"].doubleOrNull() ?: 0.0
                val range = (from until to).filter { it in lengths.indices }
                if (range.isEmpty()) return@forEach
                val len = range.sumOf { lengths[it] }
                range.forEach { i -> segmentSeconds[i] += if (len > 0) duration * lengths[i] / len else duration / range.size }
                covered = true
            }
        }
        if (!covered) {
            // Awaryjnie: czas całej trasy proporcjonalnie do długości odcinków.
            val sum = lengths.sum().takeIf { it > 0 } ?: 1.0
            lengths.forEachIndexed { i, l -> segmentSeconds[i] = l / sum * totalDuration }
        }
        val cumulative = segmentSeconds.toList().runningFold(0.0) { acc, d -> acc + d }
        return RouteGeometry(coords, cumulative, summary?.get("distance").doubleOrNull() ?: 0.0)
    }
}
