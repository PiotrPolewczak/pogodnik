package pl.pogodnik.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult

sealed interface DeviceLocationResult {
    data class Found(val point: GeoPoint, val isLastKnown: Boolean) : DeviceLocationResult
    data object PermissionDenied : DeviceLocationResult
    data object LocationDisabled : DeviceLocationResult
    data object Unavailable : DeviceLocationResult
}

/**
 * Pozycja urządzenia przez systemowy [LocationManager] (bez Google Play Services):
 * najpierw najświeższa „ostatnia znana” pozycja jako szybki podgląd, potem pojedynczy odczyt `getCurrentLocation`.
 */
class DeviceLocationProvider(private val context: Context) {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    fun hasPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    @Suppress("MissingPermission") // sprawdzane w hasPermission()
    fun lastKnown(): DeviceLocationResult {
        val lm = manager ?: return DeviceLocationResult.Unavailable
        if (!hasPermission()) return DeviceLocationResult.PermissionDenied
        if (!lm.isLocationEnabled) return DeviceLocationResult.LocationDisabled
        val best = lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?: return DeviceLocationResult.Unavailable
        return DeviceLocationResult.Found(best.toGeoPoint(), isLastKnown = true)
    }

    @Suppress("MissingPermission") // sprawdzane w hasPermission()
    suspend fun current(timeoutMillis: Long = 15_000): DeviceLocationResult {
        val lm = manager ?: return DeviceLocationResult.Unavailable
        if (!hasPermission()) return DeviceLocationResult.PermissionDenied
        if (!lm.isLocationEnabled) return DeviceLocationResult.LocationDisabled
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { lm.isProviderEnabled(it) }
            ?: return lastKnown()
        val location = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                lm.getCurrentLocation(provider, signal, context.mainExecutor) { cont.resume(it) }
            }
        }
        return location?.let { DeviceLocationResult.Found(it.toGeoPoint(), isLastKnown = false) } ?: lastKnown()
    }

    private fun Location.toGeoPoint() = GeoPoint(latitude, longitude)
}

/** Systemowy `Geocoder` (API 33+: wersja asynchroniczna). Zwraca `null`, gdy usługa jest niedostępna. */
class AndroidReverseGeocoder(private val context: Context) : ReverseGeocoder {
    override suspend fun placeFor(point: GeoPoint): PlaceSearchResult? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.forLanguageTag("pl-PL"))
        val address = withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine<Address?> { cont ->
                geocoder.getFromLocation(
                    point.latitude,
                    point.longitude,
                    1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { cont.resume(addresses.firstOrNull()) }
                        override fun onError(errorMessage: String?) { cont.resume(null) }
                    },
                )
            }
        } ?: return null
        val name = address.locality ?: address.subAdminArea ?: return null
        return PlaceSearchResult(
            name = name,
            region = address.adminArea,
            countryCode = address.countryCode,
            location = point,
            source = "Android Geocoder",
        )
    }
}
