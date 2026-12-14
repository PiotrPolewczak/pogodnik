package pl.pogodnik.domain.model

import java.time.ZoneId

/** Strefa czasowa prognoz (Polska) — wspólna dla danych, alertów, widżetów i UI. */
object WeatherZone {
    val POLAND: ZoneId = ZoneId.of("Europe/Warsaw")
}
