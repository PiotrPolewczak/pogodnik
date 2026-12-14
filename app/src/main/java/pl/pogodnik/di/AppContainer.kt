package pl.pogodnik.di

import kotlinx.coroutines.flow.first
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.File
import pl.pogodnik.BuildConfig
import pl.pogodnik.R
import pl.pogodnik.data.cache.JsonFileStore
import pl.pogodnik.data.gios.AirQualityProvider
import pl.pogodnik.data.gios.CachedStations
import pl.pogodnik.data.gios.GiosClient
import pl.pogodnik.data.imgw.ImgwClient
import pl.pogodnik.data.location.AndroidReverseGeocoder
import pl.pogodnik.data.location.CityResolver
import pl.pogodnik.data.location.CitySearchService
import pl.pogodnik.data.location.DeviceLocationProvider
import pl.pogodnik.data.location.FallbackReverseGeocoder
import pl.pogodnik.data.location.NominatimClient
import pl.pogodnik.data.location.ReverseGeocoder
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.data.net.createHttpClient
import pl.pogodnik.data.openmeteo.OpenMeteoClient
import pl.pogodnik.data.settings.DataStoreCityRepository
import pl.pogodnik.data.settings.DataStoreSettingsRepository
import pl.pogodnik.data.teryt.PowiatLocator
import pl.pogodnik.data.weather.DefaultWeatherRepository
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.domain.notify.NotificationChannels
import pl.pogodnik.domain.notify.NotificationPublisher
import pl.pogodnik.domain.notify.WeatherNotification
import pl.pogodnik.domain.repository.CityRepository
import pl.pogodnik.domain.repository.SettingsRepository
import pl.pogodnik.domain.repository.WeatherRepository
import pl.pogodnik.data.location.DeviceLocationResult
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.repository.AppDependencies
import pl.pogodnik.domain.repository.CityLookup
import pl.pogodnik.domain.repository.CurrentLocationOutcome

/**
 * Ręczny kontener DI aplikacji (bez Hilta). Tworzony raz w [pl.pogodnik.PogodnikApplication];
 * DataStore wymaga jednej instancji na plik w procesie.
 */
class AppContainer(private val appContext: Context) : AppDependencies {

    val notificationChannels: NotificationChannels = AndroidNotificationChannels(appContext)
    val notificationPublisher: NotificationPublisher =
        AndroidNotificationPublisher(appContext, notificationChannels)

    private val http = HttpJsonClient(createHttpClient(BuildConfig.HTTP_USER_AGENT))
    val openMeteo = OpenMeteoClient(http)
    val imgw = ImgwClient(http)
    val gios = GiosClient(http)
    val nominatim = NominatimClient(http, baseUrl = {
        pl.pogodnik.data.net.HttpsEndpoint.parseOr(settingsRepository.settings.first().nominatimBaseUrl, NominatimClient.DEFAULT_BASE)
    })

    val powiatLocator = PowiatLocator { appContext.assets.open("poland_powiaty_teryt.geojson") }
    private val terytOf: suspend (pl.pogodnik.domain.model.GeoPoint) -> String? = { powiatLocator.locateAsync(it)?.teryt }

    private val cacheDir = File(appContext.filesDir, "weather-cache")

    private val settingsStore = PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile("settings") }
    private val citiesStore = PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile("cities") }
    private val studioStore = PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile("studio") }

    override val settingsRepository: SettingsRepository = DataStoreSettingsRepository(settingsStore)
    override val cityRepository: CityRepository = DataStoreCityRepository(citiesStore)
    override val studioRepository: pl.pogodnik.domain.widget.StudioRepository =
        pl.pogodnik.data.settings.DataStoreStudioRepository(studioStore)
    override val settingsArchive = pl.pogodnik.data.settings.SettingsArchive(
        settingsStore, citiesStore, studioStore, BuildConfig.VERSION_NAME,
    )

    val airQualityProvider = AirQualityProvider(
        gios = gios,
        openMeteo = openMeteo,
        stationCache = JsonFileStore(File(appContext.cacheDir, "gios"), CachedStations.serializer()),
    )

    private val metNorwayStore = JsonFileStore(File(appContext.cacheDir, "metno"), pl.pogodnik.data.metno.MetNorwayCacheEntry.serializer())
    val metNorway = pl.pogodnik.data.metno.MetNorwayClient(
        http,
        load = { metNorwayStore.read(it) },
        save = { key, entry -> metNorwayStore.write(key, entry) },
    )

    override val weatherRepository: WeatherRepository = DefaultWeatherRepository(
        openMeteo = openMeteo,
        imgw = imgw,
        airQuality = airQualityProvider::airQuality,
        terytOf = terytOf,
        store = JsonFileStore(cacheDir, WeatherSnapshot.serializer()),
        settings = settingsRepository.settings,
        metNorway = if (pl.pogodnik.BuildConfig.MET_NORWAY_ENABLED) metNorway::forecast else null,
    )

    val deviceLocation = DeviceLocationProvider(appContext)
    /** Systemowy Geocoder z fallbackiem Nominatim (limit 1 req/s w kliencie) — miasta i punkty trasy. */
    private val reverseGeocoder = FallbackReverseGeocoder(
        listOf(AndroidReverseGeocoder(appContext), ReverseGeocoder { nominatim.reverse(it) }),
    )
    val cityResolver = CityResolver(geocoder = reverseGeocoder, terytOf = terytOf)

    /** Klucze API użytkownika (BYOK: kie.ai, OpenRouteService) — Android Keystore, poza kopią zapasową. */
    override val secretStore = pl.pogodnik.data.secrets.SecretStore(
        File(appContext.filesDir, "secrets/keys.bin"),
        pl.pogodnik.data.secrets.AndroidKeystoreCipher(),
    )

    /** Tła na zamówienie z danego miasta (zad. 4.1–5.3) — `filesDir/city-backgrounds/`, poza kopią zapasową. */
    override val cityBackgroundStore = pl.pogodnik.data.backgrounds.CityBackgroundStore(
        File(appContext.filesDir, "city-backgrounds"),
    )
    override val kieAiClient = pl.pogodnik.data.backgrounds.KieAiClient(http)
    override val cityBackgroundArchive = pl.pogodnik.data.backgrounds.CityBackgroundArchive(cityBackgroundStore)
    override val backgroundResolver = pl.pogodnik.data.backgrounds.BackgroundResolver(cityBackgroundStore) { style, cat, day, wide ->
        pl.pogodnik.ui.background.BackgroundStyles.resource(appContext, style, cat, day, wide)
    }

    /** Różnice wariantów `play`/`direct` (aktualizacje OTA, dokładne alarmy). */
    override val distribution = pl.pogodnik.distribution.createDistribution(appContext, http)

    /** Dostawca tras (zad. 2.3): OpenRouteService z kluczem użytkownika albo własny OSRM. */
    val routing = pl.pogodnik.data.route.RoutingProvider(
        settings = { settingsRepository.settings.first() },
        // Klucz zapisany przez użytkownika; w buildach debug awaryjnie klucz dewelopera z `.ors_api_key` (wydania: pusty).
        orsKey = {
            secretStore.get(pl.pogodnik.data.secrets.SecretName.OPENROUTESERVICE_API_KEY)
                ?: BuildConfig.DEV_ORS_API_KEY.takeIf { it.isNotBlank() }
        },
        openRouteService = pl.pogodnik.data.route.OpenRouteServiceClient(http)::route,
        osrm = pl.pogodnik.data.route.OsrmClient(http)::route,
    )

    override val routeService = pl.pogodnik.data.route.RouteService(
        resolveRedirect = http::resolveRedirects,
        search = { openMeteo.search(it) },
        route = routing::route,
        routingConfigured = routing::isConfigured,
        forecastMany = openMeteo::forecastMany,
        reverse = reverseGeocoder,
        currentLocation = { (deviceLocation.current() as? DeviceLocationResult.Found)?.point },
    )
    val citySearch = CitySearchService(openMeteo, nominatim)

    override val cityLookup: CityLookup = object : CityLookup {
        override suspend fun searchAsYouType(query: String): List<PlaceSearchResult> = citySearch.searchAsYouType(query)
        override suspend fun searchSubmitted(query: String): List<PlaceSearchResult> = citySearch.searchSubmitted(query)
        override suspend fun toSavedCity(result: PlaceSearchResult): SavedCity = cityResolver.fromSearch(result)
        override suspend fun currentLocationCity(): CurrentLocationOutcome = when (val r = deviceLocation.current()) {
            is DeviceLocationResult.Found -> CurrentLocationOutcome.Found(cityResolver.currentLocationCity(r.point))
            DeviceLocationResult.PermissionDenied -> CurrentLocationOutcome.PermissionDenied
            DeviceLocationResult.LocationDisabled -> CurrentLocationOutcome.LocationDisabled
            DeviceLocationResult.Unavailable -> CurrentLocationOutcome.Unavailable
        }
    }

    val lockScreenCard = pl.pogodnik.notify.LockScreenCardNotifier(
        settingsRepository, cityRepository, weatherRepository, notificationPublisher,
    )

    /** Wywoływany po każdym odświeżeniu i zmianie wyglądu: przerysowuje widżety i republikuje kartę blokady. */
    override val widgetUpdater = pl.pogodnik.widget.ForecastSurfaces(
        pl.pogodnik.widget.AppWidgetUpdater(appContext) { this },
        lockScreenCard,
    )

    private val alertStore = JsonFileStore(File(appContext.filesDir, "alerts"), pl.pogodnik.notify.AlertState.serializer())
    val alertNotifier = pl.pogodnik.notify.AlertNotifier(
        settings = settingsRepository,
        publisher = notificationPublisher,
        load = { alertStore.read(ALERT_STATE_KEY) ?: pl.pogodnik.notify.AlertState() },
        save = { alertStore.write(ALERT_STATE_KEY, it) },
    )

    val backgroundRefresher = pl.pogodnik.work.BackgroundRefresher(
        settingsRepository, cityRepository, weatherRepository, widgetUpdater, alerts = alertNotifier,
    )

    private companion object {
        const val ALERT_STATE_KEY = "state"
    }
}

private class AndroidNotificationChannels(
    private val context: Context,
) : NotificationChannels {

    override fun ensureChannelsCreated() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        NotificationChannelId.LEGACY_RAW_IDS.forEach { manager.deleteNotificationChannel(it) }
        val channels = listOf(
            // IMPORTANCE_DEFAULT (nie LOW): kanały LOW Android traktuje jako „ciche”, a te bywają ukrywane na blokadzie.
            NotificationChannel(
                NotificationChannelId.LOCK_SCREEN_CARD.rawId,
                context.getString(R.string.notify_channel_lockscreen_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notify_channel_lockscreen_desc)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
            NotificationChannel(
                NotificationChannelId.MORNING_BRIEF.rawId,
                context.getString(R.string.notify_channel_morning_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notify_channel_morning_desc)
            },
            NotificationChannel(
                NotificationChannelId.RAIN_ALERT.rawId,
                context.getString(R.string.notify_channel_rain_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notify_channel_rain_desc)
            },
            NotificationChannel(
                NotificationChannelId.STORM_ALERT.rawId,
                context.getString(R.string.notify_channel_storm_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notify_channel_storm_desc)
            },
            NotificationChannel(
                NotificationChannelId.ICE_ALERT.rawId,
                context.getString(R.string.notify_channel_ice_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notify_channel_ice_desc)
            },
            NotificationChannel(
                NotificationChannelId.IMGW_WARNING.rawId,
                context.getString(R.string.notify_channel_imgw_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notify_channel_imgw_desc)
            },
            NotificationChannel(
                NotificationChannelId.CITY_BACKGROUNDS.rawId,
                context.getString(R.string.notify_channel_city_bg_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notify_channel_city_bg_desc)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                setShowBadge(false)
            },
        )
        manager.createNotificationChannels(channels)
    }
}

private class AndroidNotificationPublisher(
    private val context: Context,
    private val channels: NotificationChannels,
) : NotificationPublisher {

    override fun hasNotificationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

    override fun publish(notification: WeatherNotification): Boolean {
        if (!hasNotificationPermission()) return false
        channels.ensureChannelsCreated()
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val builder = NotificationCompat.Builder(context, notification.channel.rawId)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setSilent(notification.silent)
            .setOnlyAlertOnce(notification.onlyAlertOnce)
            .setOngoing(notification.ongoing)
            .setVisibility(
                if (notification.publicVisibility) {
                    NotificationCompat.VISIBILITY_PUBLIC
                } else {
                    NotificationCompat.VISIBILITY_PRIVATE
                },
            )
        if (notification.expandedBody != null) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(notification.expandedBody))
        }
        notification.whenEpochMillis?.let { builder.setWhen(it).setShowWhen(true) }
        notification.iconCategory?.let { category ->
            val px = (64 * context.resources.displayMetrics.density).toInt()
            val palette = pl.pogodnik.ui.theme.weatherPalette(dark = false, gray = false)
            builder.setLargeIcon(
                pl.pogodnik.widget.WidgetBitmaps.icon(
                    category, notification.iconIsDay, pl.pogodnik.domain.model.IconPackStyle.FILLED, palette,
                    androidx.compose.ui.graphics.Color(0xFF5F6368), px,
                ),
            )
        }
        if (notification.channel == NotificationChannelId.LOCK_SCREEN_CARD) builder.setCategory(NotificationCompat.CATEGORY_STATUS)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            builder.setContentIntent(
                android.app.PendingIntent.getActivity(
                    context, notification.id, launch,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        manager.notify(notification.id, builder.build())
        return true
    }

    override fun cancel(notificationId: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(notificationId)
    }
}
