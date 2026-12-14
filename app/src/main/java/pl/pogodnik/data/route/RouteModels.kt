package pl.pogodnik.data.route

import java.net.URLDecoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.HourlyForecast

/** Punkt trasy odczytany z linku Google Maps — przed geokodowaniem. */
sealed interface RouteStopInput {
    data class Coordinates(val point: GeoPoint, val name: String? = null) : RouteStopInput
    data class Name(val query: String) : RouteStopInput
    /** Pusty segment `/maps/dir//Cel` — „Moja lokalizacja” w Google Maps. */
    data object CurrentLocation : RouteStopInput
}

/**
 * Parser linków Google Maps (zad. 8.1). Kolejność źródeł punktów zgodnie ze spec: (1) współrzędne z `data=`
 * (`!1d<lon>!2d<lat>`), (2) nazwy z segmentów `/maps/dir/...` do geokodowania; obsługuje też `?api=1&origin=…`.
 */
object GoogleMapsLinkParser {
    private val URL_IN_TEXT = Regex("""https?://\S+""")
    private val DATA_COORDS = Regex("""!1d(-?\d+(?:\.\d+)?)!2d(-?\d+(?:\.\d+)?)""")
    private val LAT_LON = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")

    /** Pierwszy link Google Maps w udostępnionym/wklejonym tekście (Google dokleja nazwę miejsca przed linkiem). */
    fun extractUrl(text: String): HttpUrl? = URL_IN_TEXT.findAll(text)
        .mapNotNull { it.value.trimEnd(')', '.', ',').toHttpUrlOrNull() }
        .firstOrNull { isMapsUrl(it) }

    fun isMapsUrl(url: HttpUrl): Boolean =
        isShortLink(url) || (url.host.contains("google.") && url.encodedPath.startsWith("/maps")) || url.host.startsWith("maps.google.")

    fun isShortLink(url: HttpUrl): Boolean = url.host == "maps.app.goo.gl" || (url.host == "goo.gl" && url.encodedPath.startsWith("/maps"))

    /** Strona zgody Google (UE) przekazuje docelowy adres w `continue`. */
    fun unwrapConsent(url: HttpUrl): HttpUrl =
        if (url.host.startsWith("consent.")) url.queryParameter("continue")?.toHttpUrlOrNull() ?: url else url

    /** @return punkty trasy (min. 2) albo `null`, gdy link nie zawiera trasy. */
    fun parse(url: HttpUrl): List<RouteStopInput>? {
        if (url.queryParameter("api") == "1" && url.queryParameter("destination") != null) {
            val stops = listOfNotNull(url.queryParameter("origin")) +
                url.queryParameter("waypoints").orEmpty().split('|').filter { it.isNotBlank() } +
                listOf(url.queryParameter("destination")!!)
            return stops.map(::stopOf).let { if (url.queryParameter("origin") == null) listOf(RouteStopInput.CurrentLocation) + it else it }
                .takeIf { it.size >= 2 }
        }
        val segments = url.encodedPathSegments
        val dir = segments.indexOf("dir")
        if (dir < 0) return null
        val rest = segments.drop(dir + 1)
        val names = rest.takeWhile { !it.startsWith("@") && !it.startsWith("data=") && !it.startsWith("am=") }
            .map { URLDecoder.decode(it.replace("+", "%20"), "UTF-8").trim() }
            .let { list -> if (list.lastOrNull() == "") list.dropLast(1) else list } // końcowy „/”
        val data = rest.firstOrNull { it.startsWith("data=") }.orEmpty()
        val coords = DATA_COORDS.findAll(data).map { GeoPoint(it.groupValues[2].toDouble(), it.groupValues[1].toDouble()) }.toList()

        val stops: List<RouteStopInput> = when {
            names.isNotEmpty() && coords.size == names.count { it.isNotEmpty() } -> {
                // Współrzędne w data= odpowiadają kolejnym nazwanym punktom (pomijając „Moją lokalizację”).
                val it = coords.iterator()
                names.map { n -> if (n.isEmpty()) RouteStopInput.CurrentLocation else RouteStopInput.Coordinates(it.next(), n) }
            }
            names.isNotEmpty() -> names.map { n -> if (n.isEmpty()) RouteStopInput.CurrentLocation else stopOf(n) }
            else -> coords.map { RouteStopInput.Coordinates(it) }
        }
        return stops.takeIf { it.size >= 2 }
    }

    private fun stopOf(text: String): RouteStopInput {
        val m = LAT_LON.find(text) ?: return RouteStopInput.Name(text.trim())
        return RouteStopInput.Coordinates(GeoPoint(m.groupValues[1].toDouble(), m.groupValues[2].toDouble()))
    }
}

/** Przebieg trasy z OSRM: punkty geometrii i skumulowany czas jazdy [s] w każdym punkcie. */
data class RouteGeometry(val points: List<GeoPoint>, val cumulativeSeconds: List<Double>, val distanceMeters: Double) {
    val durationSeconds: Double get() = cumulativeSeconds.lastOrNull() ?: 0.0
}

/** Przerwa w podróży: po [afterDrivingMinutes] minutach jazdy, na [durationMinutes] minut. */
data class RouteBreak(val afterDrivingMinutes: Int, val durationMinutes: Int)

/** Punkt kontrolny trasy z przewidywanym czasem dotarcia i (po pobraniu) pogodą. */
data class RouteSample(
    val point: GeoPoint,
    val drivingSeconds: Long,
    val etaEpochSeconds: Long,
    val placeName: String? = null,
    val weather: HourlyForecast? = null,
)

object RoutePlanner {
    const val MAX_STEP_SECONDS = 3600L
    const val MIN_GAP_BEFORE_END_SECONDS = 15 * 60L
    const val MAX_DEPARTURE_AHEAD_SECONDS = 7 * 24 * 3600L

    /**
     * Próbki co maks. 1 h jazdy (plus start i cel). ETA = wyjazd + czas jazdy + przerwy rozpoczęte wcześniej
     * (punkt dokładnie w chwili przerwy to miejsce postoju — przerwa przesuwa dopiero następne punkty).
     */
    fun sample(route: RouteGeometry, departureEpochSeconds: Long, breaks: List<RouteBreak> = emptyList()): List<RouteSample> {
        require(route.points.size >= 2 && route.points.size == route.cumulativeSeconds.size) { "Nieprawidłowa geometria trasy" }
        val total = route.durationSeconds
        // Punkt godzinowy tuż przed celem (< 15 min) dublowałby cel — pomijamy go.
        val marks = generateSequence(0.0) { it + MAX_STEP_SECONDS }.takeWhile { it == 0.0 || it < total - MIN_GAP_BEFORE_END_SECONDS }.toList() + total
        var index = 0
        return marks.distinct().map { t ->
            while (index < route.points.lastIndex && route.cumulativeSeconds[index + 1] <= t) index++
            val point = route.points[index]
            val delay = breaks.filter { it.afterDrivingMinutes * 60.0 < t }.sumOf { it.durationMinutes * 60L }
            RouteSample(point, t.toLong(), departureEpochSeconds + t.toLong() + delay)
        }
    }

    fun validateDeparture(departureEpochSeconds: Long, nowEpochSeconds: Long): Boolean =
        departureEpochSeconds >= nowEpochSeconds - 3600 && departureEpochSeconds <= nowEpochSeconds + MAX_DEPARTURE_AHEAD_SECONDS

    /** Godzina prognozy najbliższa ETA (bez interpolacji). */
    fun weatherAt(hours: List<HourlyForecast>, etaEpochSeconds: Long): HourlyForecast? =
        hours.minByOrNull { kotlin.math.abs(it.epochSeconds - etaEpochSeconds) }
            ?.takeIf { kotlin.math.abs(it.epochSeconds - etaEpochSeconds) <= 3600 }
}

/** Dekoder polilinii Google/OSRM (precyzja 5). */
object Polyline {
    fun decode(encoded: String, precision: Int = 5): List<GeoPoint> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<GeoPoint>()
        var index = 0
        var lat = 0
        var lon = 0
        while (index < encoded.length) {
            for (pass in 0..1) {
                var result = 0
                var shift = 0
                var b: Int
                do {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                } while (b >= 0x20)
                val delta = if (result and 1 != 0) (result shr 1).inv() else result shr 1
                if (pass == 0) lat += delta else lon += delta
            }
            out += GeoPoint(lat / factor, lon / factor)
        }
        return out
    }
}
