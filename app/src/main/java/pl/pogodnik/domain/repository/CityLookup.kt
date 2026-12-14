package pl.pogodnik.domain.repository

import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.SavedCity

sealed interface CurrentLocationOutcome {
    data class Found(val city: SavedCity) : CurrentLocationOutcome
    data object PermissionDenied : CurrentLocationOutcome
    data object LocationDisabled : CurrentLocationOutcome
    data object Unavailable : CurrentLocationOutcome
}

/** Wyszukiwanie miejscowości i ustalanie „Mojej lokalizacji” (implementacja w `data/location`). */
interface CityLookup {
    suspend fun searchAsYouType(query: String): List<PlaceSearchResult>
    suspend fun searchSubmitted(query: String): List<PlaceSearchResult>
    suspend fun toSavedCity(result: PlaceSearchResult): SavedCity
    suspend fun currentLocationCity(): CurrentLocationOutcome
}

/** Zależności potrzebne warstwie UI — implementuje je `AppContainer`, a testy podstawiają fake'i. */
interface AppDependencies {
    val weatherRepository: WeatherRepository
    val cityRepository: CityRepository
    val settingsRepository: SettingsRepository
    val cityLookup: CityLookup
    val widgetUpdater: pl.pogodnik.domain.widget.WidgetUpdater
    /** Planer pogody na trasie (Etap 6); `null` w testach UI bez sieci. */
    val routeService: pl.pogodnik.data.route.RouteService? get() = null
    /** Wariant dystrybucji (aktualizacje OTA tylko w `direct`); `null` w testach UI. */
    val distribution: pl.pogodnik.distribution.Distribution? get() = null
    /** Widget Studio (Etap 5); `null` w testach UI. */
    val studioRepository: pl.pogodnik.domain.widget.StudioRepository? get() = null
    /** Klucze API użytkownika (BYOK); `null` w testach UI. */
    val secretStore: pl.pogodnik.data.secrets.SecretStore? get() = null
    /** Eksport/import ustawień, miast i Widget Studio; `null` w testach UI. */
    val settingsArchive: pl.pogodnik.data.settings.SettingsArchive? get() = null
    /** Lokalne tła pogodowe generowane/importowane per miasto (Etap C); `null` w prostych testach UI. */
    val cityBackgroundStore: pl.pogodnik.data.backgrounds.CityBackgroundStore? get() = null
    val backgroundResolver: pl.pogodnik.data.backgrounds.BackgroundResolver? get() = null
    val kieAiClient: pl.pogodnik.data.backgrounds.KieAiClient? get() = null
    val cityBackgroundArchive: pl.pogodnik.data.backgrounds.CityBackgroundArchive? get() = null
}
