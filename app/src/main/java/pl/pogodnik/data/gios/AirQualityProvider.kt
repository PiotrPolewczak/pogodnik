package pl.pogodnik.data.gios

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import pl.pogodnik.data.cache.JsonFileStore
import pl.pogodnik.data.net.distanceKmTo
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.domain.model.AirQualityIndex
import pl.pogodnik.domain.model.AirQualitySnapshot
import pl.pogodnik.domain.model.GeoPoint

@Serializable
data class CachedStations(val fetchedAtEpochMillis: Long, val stations: List<GiosStation>)

/**
 * Jakość powietrza: najbliższa stacja GIOŚ w promieniu [maxStationDistanceKm] (pomiar + oficjalny indeks),
 * a gdy jej brak, nie ma pomiarów pyłów lub GIOŚ nie odpowiada — prognoza Open-Meteo Air Quality.
 * Prognoza godzinowa Open-Meteo jest dołączana w obu przypadkach (jeśli dostępna).
 */
class AirQualityProvider(
    private val gios: GiosClient,
    private val openMeteo: OpenMeteoClient,
    private val stationCache: JsonFileStore<CachedStations>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxStationDistanceKm: Double = 25.0,
    private val stationListTtlMillis: Long = 24L * 60 * 60 * 1000,
) {
    private val stationsMutex = Mutex()

    suspend fun airQuality(point: GeoPoint): AirQualitySnapshot? = coroutineScope {
        val forecast = async { runCatching { openMeteo.airQuality(point) }.getOrNull() }
        val measured = runCatching { measuredNear(point) }.getOrNull()
        val om = forecast.await()
        when {
            measured != null -> measured.copy(hourlyForecast = om?.hourly.orEmpty())
            om != null -> AirQualitySnapshot(
                pm25 = om.pm25,
                pm10 = om.pm10,
                index = europeanAqiToIndex(om.europeanAqi),
                sourceLabel = SOURCE_OPEN_METEO,
                isForecastFallback = true,
                hourlyForecast = om.hourly,
            )
            else -> null
        }
    }

    private suspend fun measuredNear(point: GeoPoint): AirQualitySnapshot? {
        val (station, distance) = stations()
            .map { it to point.distanceKmTo(it.location) }
            .minByOrNull { it.second }
            ?.takeIf { it.second <= maxStationDistanceKm }
            ?: return null
        val sensors = gios.sensors(station.id)
        val pm25 = sensors.firstOrNull { it.code == "PM2.5" }?.let { gios.latestValue(it.id) }
        val pm10 = sensors.firstOrNull { it.code == "PM10" }?.let { gios.latestValue(it.id) }
        if (pm25 == null && pm10 == null) return null
        val index = runCatching { gios.aqIndex(station.id) }.getOrDefault(AirQualityIndex.UNKNOWN)
        return AirQualitySnapshot(
            pm25 = pm25,
            pm10 = pm10,
            index = index,
            stationName = station.name,
            stationDistanceKm = distance,
            sourceLabel = SOURCE_GIOS,
        )
    }

    private suspend fun stations(): List<GiosStation> = stationsMutex.withLock {
        val cached = stationCache.read(CACHE_KEY)
        if (cached != null && clock() - cached.fetchedAtEpochMillis in 0..stationListTtlMillis) {
            return cached.stations
        }
        val fresh = runCatching { gios.stations() }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (fresh != null) {
            stationCache.write(CACHE_KEY, CachedStations(clock(), fresh))
            fresh
        } else {
            cached?.stations.orEmpty() // nieaktualna lista jest lepsza niż żadna
        }
    }

    companion object {
        const val SOURCE_GIOS = "GIOŚ (pomiar)"
        const val SOURCE_OPEN_METEO = "Open-Meteo (prognoza)"
        private const val CACHE_KEY = "gios_stations"

        /** Przybliżone przełożenie pasm European AQI (0–20, 20–40, …, >100) na 6 kategorii polskiego indeksu. */
        fun europeanAqiToIndex(aqi: Int?): AirQualityIndex = when {
            aqi == null || aqi < 0 -> AirQualityIndex.UNKNOWN
            aqi <= 20 -> AirQualityIndex.VERY_GOOD
            aqi <= 40 -> AirQualityIndex.GOOD
            aqi <= 60 -> AirQualityIndex.MODERATE
            aqi <= 80 -> AirQualityIndex.SUFFICIENT
            aqi <= 100 -> AirQualityIndex.BAD
            else -> AirQualityIndex.VERY_BAD
        }
    }
}
