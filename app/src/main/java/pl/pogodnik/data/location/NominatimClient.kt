package pl.pogodnik.data.location

import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.double
import pl.pogodnik.data.net.obj
import pl.pogodnik.data.net.rounded
import pl.pogodnik.data.net.string
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult

/** Kolejkuje wywołania tak, by między kolejnymi startami minęło co najmniej [minIntervalMillis]. */
class RateLimiter(
    private val minIntervalMillis: Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var lastStart = Long.MIN_VALUE

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock {
        if (lastStart != Long.MIN_VALUE) {
            val wait = lastStart + minIntervalMillis - clock()
            if (wait > 0) delay(wait)
        }
        lastStart = clock()
        block()
    }
}

/**
 * Nominatim (OSM, ODbL) zgodnie z polityką użycia: maks. 1 żądanie/s, identyfikujący `User-Agent`
 * (ustawiany w kliencie HTTP), cache wyników i brak autouzupełniania — wywołania tylko po zatwierdzeniu.
 */
class NominatimClient(
    private val http: HttpJsonClient,
    /** Adres serwera — zmienialny w ustawieniach (wymóg polityki Nominatim: zmiana endpointu bez aktualizacji aplikacji). */
    private val baseUrl: suspend () -> HttpUrl = { DEFAULT_BASE },
    private val limiter: RateLimiter = RateLimiter(1_000),
) {
    /** Stały adres (testy). */
    constructor(http: HttpJsonClient, base: HttpUrl, limiter: RateLimiter = RateLimiter(1_000)) : this(http, { base }, limiter)

    companion object {
        val DEFAULT_BASE: HttpUrl = "https://nominatim.openstreetmap.org/".toHttpUrl()
    }

    private val reverseCache = object : LinkedHashMap<GeoPoint, PlaceSearchResult?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GeoPoint, PlaceSearchResult?>) = size > 200
    }
    private val cacheMutex = Mutex()

    suspend fun reverse(point: GeoPoint): PlaceSearchResult? {
        val key = point.rounded(3) // ~100 m
        cacheMutex.withLock { if (reverseCache.containsKey(key)) return reverseCache[key] }
        val url = baseUrl().newBuilder().addPathSegment("reverse")
            // Do usługi zewnętrznej tylko ~100 m dokładności (zoom 10 = poziom miejscowości) — zob. PRIVACY.md.
            .addQueryParameter("lat", "%.3f".format(Locale.ROOT, key.latitude))
            .addQueryParameter("lon", "%.3f".format(Locale.ROOT, key.longitude))
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("zoom", "10")
            .addQueryParameter("addressdetails", "1")
            .addQueryParameter("accept-language", "pl")
            .build()
        val result = limiter.run { http.get(url) as? JsonObject }?.let { NominatimParser.parsePlace(it, point) }
        cacheMutex.withLock { reverseCache[key] = result }
        return result
    }

    /** Wyszukanie polskiego kodu pocztowego `XX-XXX` (tylko po zatwierdzeniu zapytania przez użytkownika). */
    suspend fun searchPostalCode(postalCode: String): List<PlaceSearchResult> {
        val url = baseUrl().newBuilder().addPathSegment("search")
            .addQueryParameter("postalcode", postalCode)
            .addQueryParameter("country", "pl")
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("addressdetails", "1")
            .addQueryParameter("limit", "5")
            .addQueryParameter("accept-language", "pl")
            .build()
        val array = limiter.run { http.get(url) as? JsonArray } ?: return emptyList()
        return array.mapNotNull { (it as? JsonObject)?.let { o -> NominatimParser.parsePlace(o, null) } }
    }
}

object NominatimParser {
    private val PLACE_KEYS = listOf("city", "town", "village", "municipality", "hamlet", "suburb", "county")

    /** Nazwa miejscowości z `address` (miasto → wieś → gmina…), z fallbackiem na `name`. */
    fun parsePlace(o: JsonObject, requested: GeoPoint?): PlaceSearchResult? {
        val address = o.obj("address")
        val name = PLACE_KEYS.firstNotNullOfOrNull { address?.string(it) } ?: o.string("name") ?: return null
        val lat = o.double("lat") ?: requested?.latitude ?: return null
        val lon = o.double("lon") ?: requested?.longitude ?: return null
        return PlaceSearchResult(
            name = name,
            region = address?.string("state"),
            countryCode = address?.string("country_code")?.uppercase(Locale.ROOT),
            // Dla geokodowania odwrotnego zostawiamy współrzędne użytkownika, a nie środek miasta z OSM.
            location = requested ?: GeoPoint(lat, lon),
            source = "OpenStreetMap",
            sourceId = o.string("place_id"),
        )
    }
}
