package pl.pogodnik.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class AppTheme {
    LIGHT,
    DARK,
    OLED,
    BLUE,
    MONO,
}

@Serializable
enum class IconPackStyle {
    FILLED,
    LINE,
    MONOCHROME,
}

@Serializable
enum class ChartStyle {
    LINE,
    BAR,
}

@Serializable
enum class WindUnit {
    KMH,
    MS,
}

/** Karty ekranu głównego o konfigurowalnej kolejności i widoczności (baner ostrzeżeń IMGW jest zawsze na górze). */
@Serializable
enum class HomeCard {
    CURRENT,
    CHART,
    DAILY,
    WIND,
    PRESSURE_UV,
    AIR_QUALITY,
    /** Etap 4: porównanie modeli (zad. 6.2). */
    MODELS,
}

/** Wysokość kafelka w edytorze ekranu głównego (tylko dla kart, których treść ma sens w innym rozmiarze). */
@Serializable
enum class CardHeight { COMPACT, NORMAL, TALL }

/** Rozmiar kafelka: [wide] = cały wiersz siatki (na rozłożonym Foldzie 2 kolumny). */
@Serializable
data class CardLayout(val wide: Boolean = false, val height: CardHeight = CardHeight.NORMAL)

@Serializable
data class AppSettings(
    val preferredModel: WeatherModelId = WeatherModelId.ICON_SEAMLESS,
    val theme: AppTheme = AppTheme.OLED,
    val iconPackStyle: IconPackStyle = IconPackStyle.LINE,
    val grayscaleCharts: Boolean = false,
    /** Ilustracja bieżącej pogody pod treścią ekranu głównego (zad. 3.5). */
    val weatherBackground: Boolean = true,
    /** Zestaw stylu teł (zad. 3.7): „painterly”, „photo”, „minimal”, „city”. */
    val backgroundStyle: String = "painterly",
    val chartStyle: ChartStyle = ChartStyle.LINE,
    val chartStepHours: Int = 1,
    val readableMode: Boolean = false,
    val cardOrder: List<HomeCard> = HomeCard.entries.toList(),
    val hiddenCards: Set<HomeCard> = emptySet(),
    val cardLayouts: Map<HomeCard, CardLayout> = emptyMap(),
    val windUnit: WindUnit = WindUnit.KMH,
    val refreshIntervalMinutes: Int = 60,
    val alertCityId: String? = null,
    val lockScreenCardEnabled: Boolean = false,
    val morningBriefEnabled: Boolean = false,
    val morningBriefHour: Int = 7,
    val morningBriefMinute: Int = 0,
    val morningBriefExactAlarm: Boolean = false,
    val rainAlertEnabled: Boolean = false,
    val rainAlertThresholdMm: Double = 0.5,
    val rainAlertLeadMinutes: Int = 60,
    val stormAlertEnabled: Boolean = false,
    val stormAlertCapeThreshold: Double = 800.0,
    val iceAlertEnabled: Boolean = false,
    val iceAlertTempThresholdC: Double = 1.0,
    val imgwWarningAlertEnabled: Boolean = true,
    val quietHoursEnabled: Boolean = true,
    val quietHoursStartHour: Int = 22,
    val quietHoursEndHour: Int = 7,
    val experimentalImgwOsmetEnabled: Boolean = false,
    /** Dostawca tras dla „Pogody na trasie” (klucz OpenRouteService w `SecretStore`, nie tutaj). */
    val routingProvider: RoutingProviderId = RoutingProviderId.NONE,
    /** Adres własnego serwera OSRM (tylko HTTPS), gdy [routingProvider] = OSRM. */
    val osrmBaseUrl: String = "",
    /** Własny adres serwera Nominatim (tylko HTTPS); pusty = `https://nominatim.openstreetmap.org/`. */
    val nominatimBaseUrl: String = "",
    /** Własny adres `update.json` (tylko HTTPS); pusty = adres wbudowany (`BuildConfig.OTA_MANIFEST_URL`). */
    val updateManifestUrl: String = "",
    val otaManifestUrl: String = "",
)

@Serializable
data class RefreshDiagnostics(
    val lastSuccessEpochMillis: Long? = null,
    val lastFailureEpochMillis: Long? = null,
    val missedOrFailedCount: Int = 0,
    val lastErrorSummary: String? = null,
    /** Ostatnie uruchomienie zadania w tle (udane lub nie) — do wykrywania luk (Deep Sleep). */
    val lastAttemptEpochMillis: Long? = null,
    /** Cykle, które w ogóle nie wystartowały (luka > 2 × interwał). */
    val missedRuns: Int = 0,
    /** Nieudane uruchomienia (błąd sieci/serwera). */
    val failedRuns: Int = 0,
)

/** Dostawca tras: brak (domyślnie), OpenRouteService z kluczem użytkownika albo własny serwer OSRM. */
@Serializable
enum class RoutingProviderId { NONE, OPENROUTESERVICE, OSRM }
