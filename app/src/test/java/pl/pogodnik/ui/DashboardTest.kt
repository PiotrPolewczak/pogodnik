package pl.pogodnik.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.CardHeight
import pl.pogodnik.domain.model.CardLayout
import pl.pogodnik.domain.model.HomeCard
import pl.pogodnik.ui.home.Dashboard

class DashboardTest {

    private val order = listOf(HomeCard.CURRENT, HomeCard.CHART, HomeCard.DAILY, HomeCard.WIND, HomeCard.PRESSURE_UV, HomeCard.AIR_QUALITY)

    @Test
    fun `dragging a tile onto another moves it to that position`() {
        assertEquals(
            listOf(HomeCard.CHART, HomeCard.DAILY, HomeCard.WIND, HomeCard.CURRENT, HomeCard.PRESSURE_UV, HomeCard.AIR_QUALITY),
            Dashboard.move(order, HomeCard.CURRENT, HomeCard.WIND),
        )
        assertEquals(
            listOf(HomeCard.AIR_QUALITY, HomeCard.CURRENT, HomeCard.CHART, HomeCard.DAILY, HomeCard.WIND, HomeCard.PRESSURE_UV),
            Dashboard.move(order, HomeCard.AIR_QUALITY, HomeCard.CURRENT),
        )
        assertEquals(order, Dashboard.move(order, HomeCard.WIND, HomeCard.WIND))
        assertEquals(order, Dashboard.shift(order, HomeCard.CURRENT, -1))
        assertEquals(HomeCard.CHART, Dashboard.shift(order, HomeCard.CURRENT, 1).first())
    }

    @Test
    fun `resize widens only on two columns and steps through allowed heights`() {
        val base = CardLayout()
        assertTrue(Dashboard.resize(base, HomeCard.WIND, dw = 1, dh = 0, columns = 2).wide)
        assertFalse(Dashboard.resize(base, HomeCard.WIND, dw = 1, dh = 0, columns = 1).wide)
        assertFalse(Dashboard.resize(CardLayout(wide = true), HomeCard.WIND, dw = -1, dh = 0, columns = 2).wide)
        // Wykres: 3 wysokości, bez wychodzenia poza zakres.
        val taller = Dashboard.resize(base, HomeCard.CHART, 0, 1, 2)
        assertEquals(CardHeight.TALL, taller.height)
        assertEquals(CardHeight.TALL, Dashboard.resize(taller, HomeCard.CHART, 0, 1, 2).height)
        assertEquals(CardHeight.COMPACT, Dashboard.resize(base, HomeCard.CHART, 0, -1, 2).height)
        // Wiatr nie ma innych wysokości.
        assertEquals(CardHeight.NORMAL, Dashboard.resize(base, HomeCard.WIND, 0, 1, 2).height)
        assertFalse(Dashboard.canResize(HomeCard.WIND, columns = 1))
        assertTrue(Dashboard.canResize(HomeCard.DAILY, columns = 1))
    }

    @Test
    fun `saving visible order keeps hidden cards and reset restores defaults`() {
        val settings = AppSettings(hiddenCards = setOf(HomeCard.WIND))
        val visible = listOf(HomeCard.DAILY, HomeCard.CURRENT, HomeCard.CHART, HomeCard.PRESSURE_UV, HomeCard.AIR_QUALITY)
        val saved = Dashboard.withVisibleOrder(settings, visible)
        assertEquals(visible + HomeCard.WIND + HomeCard.MODELS, saved.cardOrder)
        val reset = Dashboard.reset(saved.copy(cardLayouts = mapOf(HomeCard.CHART to CardLayout(wide = true))))
        assertEquals(HomeCard.entries.toList(), reset.cardOrder)
        assertTrue(reset.hiddenCards.isEmpty() && reset.cardLayouts.isEmpty())
        assertEquals(1, Dashboard.columnsFor(360))
        assertEquals(2, Dashboard.columnsFor(700))
    }
}
