package pl.pogodnik.data.net

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import pl.pogodnik.domain.model.GeoPoint

private const val EARTH_RADIUS_KM = 6371.0088

/** Odległość po kole wielkim (wzór haversine) w kilometrach. */
fun GeoPoint.distanceKmTo(other: GeoPoint): Double {
    val lat1 = Math.toRadians(latitude)
    val lat2 = Math.toRadians(other.latitude)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(other.longitude - longitude)
    val a = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
    return 2 * EARTH_RADIUS_KM * asin(sqrt(a))
}

/** Zaokrąglenie współrzędnych (MET Norway wymaga maks. 4 miejsc; cache geokodowania używa mniejszej precyzji). */
fun GeoPoint.rounded(decimals: Int): GeoPoint {
    val factor = 10.0.pow(decimals)
    return GeoPoint(
        latitude = Math.round(latitude * factor) / factor,
        longitude = Math.round(longitude * factor) / factor,
    )
}
