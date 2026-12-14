package pl.pogodnik.domain.repository

import kotlinx.coroutines.flow.first
import pl.pogodnik.domain.model.SavedCity

/** Aktywne miasto aplikacji (wspólne dla UI, widżetów, alertów i pracy w tle): wybrane albo pierwsze dostępne. */
suspend fun CityRepository.activeCity(): SavedCity? {
    val all = listOfNotNull(currentLocationCity.first()) + savedCities.first()
    val id = activeCityId.first()
    return all.firstOrNull { it.id == id } ?: all.firstOrNull()
}
