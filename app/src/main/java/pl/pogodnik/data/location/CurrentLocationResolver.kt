package pl.pogodnik.data.location

import pl.pogodnik.data.settings.DataStoreCityRepository
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.SavedCity

/** Zamienia współrzędne (pozycja urządzenia lub wynik wyszukiwania) na [SavedCity] z nazwą i kodem TERYT. */
class CityResolver(
    private val geocoder: ReverseGeocoder,
    private val terytOf: suspend (GeoPoint) -> String?,
) {
    suspend fun currentLocationCity(point: GeoPoint): SavedCity {
        val place = runCatching { geocoder.placeFor(point) }.getOrNull()
        return SavedCity(
            id = DataStoreCityRepository.CURRENT_LOCATION_ID,
            name = place?.name ?: FALLBACK_NAME,
            region = place?.region,
            countryCode = place?.countryCode ?: "PL",
            location = point,
            terytPowiat = terytOf(point),
            isCurrentLocation = true,
        )
    }

    suspend fun fromSearch(result: PlaceSearchResult): SavedCity = result.toSavedCity(terytOf(result.location))

    companion object {
        const val FALLBACK_NAME = "Moja lokalizacja"
    }
}
