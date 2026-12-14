package pl.pogodnik.data.weather

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pl.pogodnik.data.cache.JsonFileStore
import pl.pogodnik.data.imgw.ImgwClient
import pl.pogodnik.data.imgw.ImgwParser
import pl.pogodnik.data.openmeteo.OPEN_METEO_MODELS
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.data.openmeteo.OpenMeteoForecast
import pl.pogodnik.data.openmeteo.openMeteoKey
import pl.pogodnik.domain.model.AirQualitySnapshot
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.CurrentWeather
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.ModelHourlySeries
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.repository.WeatherRepository

/**
 * Repozytorium „cache first”: UI i widżety dostają ostatnią migawkę z dysku od razu, a [refresh]
 * pobiera równolegle prognozę (wymagana), jakość powietrza, ostrzeżenia IMGW i synop (opcjonalne —
 * awaria któregoś z nich nie blokuje migawki; zostają wtedy dane z poprzedniej migawki).
 */
class DefaultWeatherRepository(
    private val openMeteo: OpenMeteoClient,
    private val imgw: ImgwClient,
    private val airQuality: suspend (GeoPoint) -> AirQualitySnapshot?,
    private val terytOf: suspend (GeoPoint) -> String?,
    private val store: JsonFileStore<WeatherSnapshot>,
    private val settings: Flow<AppSettings>,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Etap 4: modele spoza Open-Meteo; błąd któregokolwiek oznacza tylko brak jego serii. */
    private val metNorway: (suspend (GeoPoint) -> List<HourlyForecast>)? = null,
) : WeatherRepository {

    private val memory = MutableStateFlow<Map<String, WeatherSnapshot>>(emptyMap())
    private val loaded = mutableSetOf<String>()
    private val loadMutex = Mutex()
    private val refreshMutex = Mutex()

    override fun observeWeather(cityId: String): Flow<WeatherSnapshot?> = flow {
        ensureLoaded(cityId)
        emitAll(memory.map { it[cityId] }.distinctUntilChanged())
    }

    override suspend fun getCached(cityId: String): WeatherSnapshot? {
        ensureLoaded(cityId)
        return memory.value[cityId]
    }

    override suspend fun refresh(city: SavedCity, force: Boolean): Result<WeatherSnapshot> = refreshMutex.withLock {
        val previous = getCached(city.id)
        val now = clock()
        val currentSettings = settings.first()
        // Wariant bez klienta MET Norway (play): zapisany wybór MET działa jak domyślny ICON, bez etykiety zastępczej.
        val preferred = currentSettings.preferredModel
            .takeUnless { it == WeatherModelId.MET_NORWAY && metNorway == null } ?: WeatherModelId.ICON_SEAMLESS
        if (!force && previous != null && previous.isFresh(now)) {
            // Review 🔴2: zmiana modelu przy świeżej migawce — przeliczenie z zapisanych serii
            // bez sieci; sieć tylko, gdy brakuje serii wybranego modelu (i nie próbowaliśmy w ostatnich 5 min).
            val seriesOf = previous.modelSeries.associate { it.model to it.hours }.filterValues { it.isNotEmpty() }
            val missing = preferred != WeatherModelId.MERGED && preferred !in seriesOf
            val recentlyTried = now - previous.fetchedAtEpochMillis < 5 * 60_000L
            if (!missing || recentlyTried) {
                val selection = ModelSelection.select(
                    series = seriesOf,
                    preferred = preferred,
                    nowSeconds = now / 1000,
                    openMeteoDaily = mapOf(previous.activeModel to previous.daily).filterKeys { it.openMeteoKey != null },
                    referenceDaily = previous.daily,
                    openMeteoCurrent = previous.current.takeIf { previous.activeModel == WeatherModelId.ICON_SEAMLESS },
                ) ?: return@withLock Result.success(previous)
                if (selection.active == previous.activeModel && selection.isFallback == previous.isFallbackSource) {
                    return@withLock Result.success(previous)
                }
                val rebuilt = previous.copy(
                    activeModel = selection.active,
                    sourceLabel = selection.sourceLabel,
                    isFallbackSource = selection.isFallback,
                    current = selection.current,
                    hourly = selection.hourly,
                    daily = selection.daily,
                )
                store.write(city.id, rebuilt)
                memory.update { it + (city.id to rebuilt) }
                return@withLock Result.success(rebuilt)
            }
        }

        val fetched = coroutineScope {
            val forecast = async { runCatching { openMeteo.forecast(city.location, OPEN_METEO_MODELS) } }
            val met = async { metNorway?.let { f -> runCatching { f(city.location) }.getOrNull() } }
            val aq = async { runCatching { airQuality(city.location) }.getOrNull() }
            val warnings = async { runCatching { imgw.warnings() } }
            val synop = async { runCatching { imgw.synop() }.getOrNull() }
            val extra = buildMap {
                met.await()?.takeIf { it.isNotEmpty() }?.let { put(WeatherModelId.MET_NORWAY, it) }
            }
            Fetched(forecast.await(), aq.await(), warnings.await(), synop.await(), extra)
        }
        val forecast = fetched.forecast.getOrElse { return@withLock Result.failure(it) }

        val teryt = city.terytPowiat ?: runCatching { terytOf(city.location) }.getOrNull()
        val snapshot = buildSnapshot(city, teryt, forecast, preferred, fetched, previous, now)
            ?: return@withLock Result.failure(IllegalStateException("Open-Meteo nie zwróciło danych żadnego modelu"))
        store.write(city.id, snapshot)
        memory.update { it + (city.id to snapshot) }
        Result.success(snapshot)
    }

    private fun buildSnapshot(
        city: SavedCity,
        teryt: String?,
        forecast: OpenMeteoForecast,
        preferred: WeatherModelId,
        fetched: Fetched,
        previous: WeatherSnapshot?,
        now: Long,
    ): WeatherSnapshot? {
        // Serie wszystkich modeli: Open-Meteo + (Etap 4) MET Norway. Tryb scalony — zad. 6.2.
        val series: Map<WeatherModelId, List<HourlyForecast>> = forecast.hourly.filterValues { it.isNotEmpty() } + fetched.extra
        val nowSeconds = now / 1000
        val selection = ModelSelection.select(
            series = series,
            preferred = preferred,
            nowSeconds = nowSeconds,
            openMeteoDaily = forecast.daily,
            referenceDaily = forecast.daily[WeatherModelId.ICON_SEAMLESS] ?: forecast.daily.values.firstOrNull().orEmpty(),
            openMeteoCurrent = forecast.current,
        ) ?: return null

        val warnings = (fetched.warnings.getOrNull() ?: previous?.warnings.orEmpty())
            .filter { teryt != null && teryt in it.terytPowiaty && it.validToEpochSeconds > nowSeconds }
            .sortedByDescending { it.severity.level }

        return WeatherSnapshot(
            cityId = city.id,
            cityName = city.name,
            fetchedAtEpochMillis = now,
            activeModel = selection.active,
            sourceLabel = selection.sourceLabel,
            isFallbackSource = selection.isFallback,
            current = selection.current,
            hourly = selection.hourly,
            daily = selection.daily,
            warnings = warnings,
            airQuality = fetched.airQuality ?: previous?.airQuality,
            modelSeries = series.map { (model, rows) -> ModelHourlySeries(model, rows) },
            stationObservation = fetched.synop?.let { ImgwParser.matchStation(it, city.name) }
                ?: previous?.stationObservation,
        )
    }

    private suspend fun ensureLoaded(cityId: String) = loadMutex.withLock {
        if (cityId in loaded) return@withLock
        store.read(cityId)?.let { snapshot -> memory.update { it + (cityId to snapshot) } }
        loaded += cityId
    }

    private class Fetched(
        val forecast: Result<OpenMeteoForecast>,
        val airQuality: AirQualitySnapshot?,
        val warnings: Result<List<pl.pogodnik.domain.model.ImgwWarning>>,
        val synop: List<pl.pogodnik.domain.model.StationObservation>?,
        val extra: Map<WeatherModelId, List<HourlyForecast>> = emptyMap(),
    )
}
