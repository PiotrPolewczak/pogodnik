package pl.pogodnik.data.route

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.location.ReverseGeocoder
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.arr
import pl.pogodnik.data.net.distanceKmTo
import pl.pogodnik.data.net.doubleOrNull
import pl.pogodnik.data.net.obj
import pl.pogodnik.data.net.stringOrNull
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult

/** Własny serwer OSRM użytkownika (tylko HTTPS): przebieg i czasy odcinków (`annotations=duration`). */
class OsrmClient(private val http: HttpJsonClient) {
    suspend fun route(baseUrl: HttpUrl, stops: List<GeoPoint>): RouteGeometry {
        val coords = stops.joinToString(";") { "%.5f,%.5f".format(java.util.Locale.ROOT, it.longitude, it.latitude) }
        val url = baseUrl.newBuilder().addPathSegments("route/v1/driving").addPathSegment(coords)
            .addQueryParameter("overview", "full")
            .addQueryParameter("geometries", "polyline")
            .addQueryParameter("annotations", "duration")
            .addQueryParameter("steps", "false")
            .build()
        return OsrmParser.parse(http.get(url))
    }
}

object OsrmParser {
    fun parse(root: JsonElement): RouteGeometry {
        val o = root.jsonObject
        if (o["code"].stringOrNull() != "Ok") error("OSRM: ${o["code"].stringOrNull()} ${o["message"].stringOrNull().orEmpty()}")
        val route = o.arr("routes")?.firstOrNull() as? JsonObject ?: error("OSRM: brak trasy")
        val points = Polyline.decode(route["geometry"].stringOrNull() ?: error("OSRM: brak geometrii"))
        val totalDuration = route["duration"].doubleOrNull() ?: 0.0
        val segments = route.arr("legs").orEmpty().flatMap { leg ->
            ((leg as? JsonObject)?.obj("annotation")?.get("duration") as? JsonArray).orEmpty().map { it.doubleOrNull() ?: 0.0 }
        }
        val cumulative = if (segments.size == points.size - 1) {
            // Czasy odcinków nie zawierają kar za skręty/skrzyżowania — skalujemy je do czasu całej trasy.
            val sum = segments.sum()
            val scale = if (sum > 0 && totalDuration > 0) totalDuration / sum else 1.0
            segments.runningFold(0.0) { acc, d -> acc + d * scale }
        } else {
            // Awaryjnie: czas rozłożony proporcjonalnie do długości odcinków.
            val lengths = points.zipWithNext { a, b -> a.distanceKmTo(b) }
            val sum = lengths.sum().takeIf { it > 0 } ?: 1.0
            lengths.runningFold(0.0) { acc, l -> acc + l / sum * totalDuration }
        }
        return RouteGeometry(points, cumulative, route["distance"].doubleOrNull() ?: 0.0)
    }
}

/** Wynik planowania (zad. 8.1). */
sealed interface RoutePlanResult {
    data class Success(val samples: List<RouteSample>, val distanceKm: Double, val drivingSeconds: Long, val stopNames: List<String>) : RoutePlanResult
    /** Nazwa punktu ma kilka możliwych dopasowań — użytkownik wybiera (spec). */
    data class Ambiguous(val stopIndex: Int, val query: String, val candidates: List<PlaceSearchResult>) : RoutePlanResult
    data class Failure(val reason: Reason, val detail: String? = null) : RoutePlanResult

    enum class Reason(val message: String) {
        NOT_A_ROUTE("Nie rozpoznano trasy w linku. Wklej link trasy z Google Maps („Udostępnij” z widoku trasy)."),
        PLACE_NOT_FOUND("Nie znaleziono miejscowości z trasy."),
        NO_CURRENT_LOCATION("Trasa zaczyna się od „Mojej lokalizacji” — włącz lokalizację albo wpisz punkt startu."),
        ROUTING_NOT_CONFIGURED("Wybierz dostawcę tras: darmowy klucz OpenRouteService albo adres własnego serwera OSRM."),
        ROUTING_KEY_REJECTED("Dostawca tras odrzucił klucz — sprawdź klucz OpenRouteService w ustawieniach."),
        ROUTING_UNAVAILABLE("Usługa trasowania niedostępna. Spróbuj ponownie za chwilę."),
        WEATHER_UNAVAILABLE("Nie udało się pobrać prognozy dla trasy."),
        DEPARTURE_OUT_OF_RANGE("Wyjazd można zaplanować najwyżej 7 dni naprzód."),
    }
}

/**
 * Łączy parser linku, geokodowanie nazw (Open-Meteo Geocoding), dostawcę tras z ustawień ([RoutingProvider]), próbkowanie co ≤ 1 h, jedno zbiorcze zapytanie
 * pogodowe i nazwy punktów (systemowy Geocoder z fallbackiem Nominatim — przez [ReverseGeocoder] z limitem i cache).
 */
class RouteService(
    private val resolveRedirect: suspend (HttpUrl) -> HttpUrl,
    private val search: suspend (String) -> List<PlaceSearchResult>,
    private val route: suspend (List<GeoPoint>) -> RouteGeometry,
    /** `false` → plan kończy się [RoutePlanResult.Reason.ROUTING_NOT_CONFIGURED] bez żadnych zapytań sieciowych. */
    private val routingConfigured: suspend () -> Boolean = { true },
    private val forecastMany: suspend (List<GeoPoint>) -> List<List<pl.pogodnik.domain.model.HourlyForecast>>,
    private val reverse: ReverseGeocoder,
    private val currentLocation: suspend () -> GeoPoint?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Review 🟠9: synchronizowany cache LRU (singleton w kontenerze, możliwe równoległe wywołania). */
    private val nameCache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String?>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>?) = size > 300
        },
    )

    /** Punkty trasy z tekstu (link lub udostępniony tekst z linkiem); `null` = nie rozpoznano trasy. */
    suspend fun stopsFrom(text: String): List<RouteStopInput>? {
        var url = GoogleMapsLinkParser.extractUrl(text) ?: return null
        if (GoogleMapsLinkParser.isShortLink(url)) url = GoogleMapsLinkParser.unwrapConsent(resolveRedirect(url))
        return GoogleMapsLinkParser.parse(url)
    }

    /**
     * @param choices wybrane wcześniej dopasowania niejednoznacznych nazw (indeks punktu → miejsce).
     */
    suspend fun plan(
        stops: List<RouteStopInput>,
        departureEpochSeconds: Long,
        breaks: List<RouteBreak>,
        choices: Map<Int, PlaceSearchResult> = emptyMap(),
    ): RoutePlanResult {
        if (!RoutePlanner.validateDeparture(departureEpochSeconds, now() / 1000)) {
            return RoutePlanResult.Failure(RoutePlanResult.Reason.DEPARTURE_OUT_OF_RANGE)
        }
        if (!routingConfigured()) return RoutePlanResult.Failure(RoutePlanResult.Reason.ROUTING_NOT_CONFIGURED)
        val points = mutableListOf<GeoPoint>()
        val names = mutableListOf<String?>()
        stops.forEachIndexed { i, stop ->
            when (stop) {
                is RouteStopInput.Coordinates -> {
                    points += stop.point
                    names += stop.name // null = same współrzędne (np. „Moja lokalizacja” z Google Maps) → nazwa z geokodera
                }
                RouteStopInput.CurrentLocation -> {
                    points += currentLocation() ?: return RoutePlanResult.Failure(RoutePlanResult.Reason.NO_CURRENT_LOCATION)
                    names += null
                }
                is RouteStopInput.Name -> {
                    val chosen = choices[i] ?: run {
                        val found = runCatching { search(stop.query) }.getOrDefault(emptyList())
                        when {
                            found.isEmpty() -> return RoutePlanResult.Failure(RoutePlanResult.Reason.PLACE_NOT_FOUND, stop.query)
                            isAmbiguous(found) -> return RoutePlanResult.Ambiguous(i, stop.query, found.take(5))
                            else -> found.first()
                        }
                    }
                    points += chosen.location
                    names += chosen.name
                }
            }
        }
        val geometry = runCatching { route(points) }.getOrElse {
            val reason = when (it) {
                is RoutingNotConfiguredException -> RoutePlanResult.Reason.ROUTING_NOT_CONFIGURED
                is RoutingKeyRejectedException -> RoutePlanResult.Reason.ROUTING_KEY_REJECTED
                else -> RoutePlanResult.Reason.ROUTING_UNAVAILABLE
            }
            return RoutePlanResult.Failure(reason, it.message)
        }
        // Punkty bez nazwy (same współrzędne) dostają nazwę miejscowości z geokodera, awaryjnie współrzędne.
        val resolved = points.indices.map { i ->
            names[i] ?: placeName(points[i]) ?: "%.3f, %.3f".format(java.util.Locale.ROOT, points[i].latitude, points[i].longitude)
        }
        val samples = RoutePlanner.sample(geometry, departureEpochSeconds, breaks)
        val forecasts = runCatching { forecastMany(samples.map { it.point }) }.getOrElse {
            return RoutePlanResult.Failure(RoutePlanResult.Reason.WEATHER_UNAVAILABLE, it.message)
        }
        val withWeather = samples.mapIndexed { i, s ->
            s.copy(
                weather = forecasts.getOrNull(i)?.let { RoutePlanner.weatherAt(it, s.etaEpochSeconds) },
                placeName = when (i) {
                    0 -> resolved.first()
                    samples.lastIndex -> resolved.last()
                    else -> placeName(s.point)
                },
            )
        }
        return RoutePlanResult.Success(withWeather, geometry.distanceMeters / 1000, geometry.durationSeconds.toLong(), resolved)
    }

    /** Niejednoznaczne, gdy jest kilka miejsc o tej samej nazwie odległych o > 30 km (np. kilka „Nowych Wsi”). */
    private fun isAmbiguous(found: List<PlaceSearchResult>): Boolean {
        val first = found.firstOrNull() ?: return false
        return found.drop(1).any { it.name.equals(first.name, ignoreCase = true) && it.location.distanceKmTo(first.location) > 30.0 }
    }

    private suspend fun placeName(point: GeoPoint): String? {
        val key = "%.2f,%.2f".format(java.util.Locale.ROOT, point.latitude, point.longitude)
        if (nameCache.containsKey(key)) return nameCache[key]
        val name = runCatching { reverse.placeFor(point)?.name }.getOrNull()
        nameCache[key] = name
        return name
    }
}
