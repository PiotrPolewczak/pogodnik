package pl.pogodnik.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
)

@Serializable
data class SavedCity(
    val id: String,
    val name: String,
    val region: String? = null,
    val countryCode: String = "PL",
    val location: GeoPoint,
    val terytPowiat: String? = null,
    val isCurrentLocation: Boolean = false,
)

/** Wynik wyszukiwania miejscowości (Open-Meteo Geocoding lub Nominatim). */
@Serializable
data class PlaceSearchResult(
    val name: String,
    val region: String? = null,
    val countryCode: String? = null,
    val location: GeoPoint,
    val source: String,
    val sourceId: String? = null,
) {
    /** Stabilny identyfikator zapisanego miasta: współrzędne zaokrąglone do ~100 m. */
    fun toSavedCity(terytPowiat: String? = null): SavedCity = SavedCity(
        id = cityIdFor(location),
        name = name,
        region = region,
        countryCode = countryCode ?: "PL",
        location = location,
        terytPowiat = terytPowiat,
    )
}

fun cityIdFor(point: GeoPoint): String =
    "geo:%.3f,%.3f".format(java.util.Locale.ROOT, point.latitude, point.longitude)

sealed interface AddCityResult {
    data object Added : AddCityResult
    data object AlreadyExists : AddCityResult
    data class LimitReached(val maxCities: Int = MAX_SAVED_CITIES) : AddCityResult

    companion object {
        const val MAX_SAVED_CITIES: Int = 10
    }
}
