package pl.pogodnik.domain.widget

interface WidgetUpdater {
    suspend fun updateAllWidgets()
    suspend fun updateWidgetsForCity(cityId: String)
}
