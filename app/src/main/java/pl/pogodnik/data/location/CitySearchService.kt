package pl.pogodnik.data.location

import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult

/** Geokodowanie odwrotne: najpierw systemowy `Geocoder` (bez limitów), potem Nominatim. */
fun interface ReverseGeocoder {
    suspend fun placeFor(point: GeoPoint): PlaceSearchResult?
}

class FallbackReverseGeocoder(private val sources: List<ReverseGeocoder>) : ReverseGeocoder {
    override suspend fun placeFor(point: GeoPoint): PlaceSearchResult? =
        sources.firstNotNullOfOrNull { source -> runCatching { source.placeFor(point) }.getOrNull() }
}

/**
 * Wyszukiwarka miast:
 * - podczas pisania ([searchAsYouType]) — wyłącznie Open-Meteo Geocoding (Nominatim zabrania autouzupełniania),
 * - po zatwierdzeniu ([searchSubmitted]) — dla kodu `XX-XXX` dodatkowo jednorazowo Nominatim,
 *   bo Open-Meteo nie zna polskich kodów pocztowych.
 */
class CitySearchService(
    private val openMeteo: OpenMeteoClient,
    private val nominatim: NominatimClient,
) {
    suspend fun searchAsYouType(query: String): List<PlaceSearchResult> {
        val q = query.trim()
        if (q.length < MIN_QUERY_LENGTH || isPolishPostalCode(q)) return emptyList()
        return openMeteo.search(q)
    }

    suspend fun searchSubmitted(query: String): List<PlaceSearchResult> {
        val q = query.trim()
        if (q.length < MIN_QUERY_LENGTH) return emptyList()
        if (!isPolishPostalCode(q)) return openMeteo.search(q)
        val fromOpenMeteo = runCatching { openMeteo.search(q) }.getOrDefault(emptyList())
        return fromOpenMeteo.ifEmpty { nominatim.searchPostalCode(q) }
    }

    companion object {
        const val MIN_QUERY_LENGTH = 2
        private val POSTAL = Regex("^\\d{2}-\\d{3}$")

        fun isPolishPostalCode(query: String): Boolean = POSTAL.matches(query.trim())
    }
}
