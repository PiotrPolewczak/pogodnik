package pl.pogodnik.testutil

import android.app.Application
import kotlinx.serialization.json.jsonObject
import pl.pogodnik.DependencyProvider
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.openmeteo.OPEN_METEO_MODELS
import pl.pogodnik.data.openmeteo.OpenMeteoParser
import pl.pogodnik.domain.fake.FakeCityRepository
import pl.pogodnik.domain.fake.FakeSettingsRepository
import pl.pogodnik.domain.fake.FakeWeatherRepository
import pl.pogodnik.domain.model.AirQualityIndex
import pl.pogodnik.domain.model.AirQualitySnapshot
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.ImgwWarning
import pl.pogodnik.domain.model.ModelHourlySeries
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WarningSeverity
import pl.pogodnik.domain.model.WeatherModelId
import pl.pogodnik.domain.model.WeatherSnapshot
import pl.pogodnik.domain.repository.AppDependencies
import pl.pogodnik.domain.repository.CityLookup
import pl.pogodnik.domain.repository.CurrentLocationOutcome

object SampleData {
    val krakow = SavedCity(id = "krk", name = "Kraków", region = "małopolskie", location = GeoPoint(50.0647, 19.945), terytPowiat = "1261")
    val gdansk = SavedCity(id = "gda", name = "Gdańsk", location = GeoPoint(54.352, 18.6466))

    /** Czas „teraz” dla zrzutów: 24.11.2026 18:00 CET — w zakresie danych z fixture. */
    val nowMillis: Long = java.time.Instant.parse("2026-11-24T17:00:00Z").toEpochMilli()

    /** Migawka z prawdziwej odpowiedzi Open-Meteo (fixture), aby zrzuty pokazywały realistyczne dane. */
    val snapshot: WeatherSnapshot by lazy {
        val root = AppJson.parseToJsonElement(Fixtures.read("openmeteo_forecast_krakow_multimodel.json")).jsonObject
        val f = OpenMeteoParser.parseForecast(root, OPEN_METEO_MODELS)
        WeatherSnapshot(
            cityId = krakow.id,
            cityName = krakow.name,
            fetchedAtEpochMillis = nowMillis - 5 * 60_000,
            activeModel = WeatherModelId.ICON_SEAMLESS,
            sourceLabel = "Open-Meteo · ICON (seamless)",
            current = f.current!!,
            hourly = f.hourly.getValue(WeatherModelId.ICON_SEAMLESS),
            daily = f.daily.getValue(WeatherModelId.ICON_SEAMLESS),
            warnings = listOf(
                ImgwWarning(
                    id = "w1", eventName = "Oblodzenie", severity = WarningSeverity.LEVEL_1,
                    description = "Prognozuje się zamarzanie mokrej nawierzchni dróg i chodników.",
                    validFromEpochSeconds = nowMillis / 1000 - 3600, validToEpochSeconds = nowMillis / 1000 + 15 * 3600,
                    terytPowiaty = listOf("1261"), probabilityPercent = 80,
                ),
            ),
            airQuality = AirQualitySnapshot(
                pm25 = 13.2, pm10 = 21.4, index = AirQualityIndex.GOOD, stationName = "Kraków, Aleja Krasińskiego",
                stationDistanceKm = 0.9, sourceLabel = "GIOŚ (pomiar)",
            ),
            modelSeries = f.hourly.map { (m, rows) -> ModelHourlySeries(m, rows) },
        )
    }
}

class FakeCityLookup : CityLookup {
    override suspend fun searchAsYouType(query: String): List<PlaceSearchResult> = emptyList()
    override suspend fun searchSubmitted(query: String): List<PlaceSearchResult> = emptyList()
    override suspend fun toSavedCity(result: PlaceSearchResult): SavedCity = result.toSavedCity()
    override suspend fun currentLocationCity(): CurrentLocationOutcome = CurrentLocationOutcome.PermissionDenied
}

class FakeDependencies : AppDependencies {
    override val weatherRepository = FakeWeatherRepository(mapOf(SampleData.krakow.id to SampleData.snapshot))
    override val cityRepository = FakeCityRepository(listOf(SampleData.krakow, SampleData.gdansk))
    override val settingsRepository = FakeSettingsRepository()
    override val cityLookup = FakeCityLookup()
    override val widgetUpdater = pl.pogodnik.domain.fake.FakeWidgetUpdater()
}

/** Aplikacja Robolectric z fake'ami (zamiast prawdziwego `AppContainer` z siecią i DataStore). */
class TestApp : Application(), DependencyProvider {
    override val dependencies: AppDependencies get() = deps

    companion object {
        var deps: FakeDependencies = FakeDependencies()
    }
}
