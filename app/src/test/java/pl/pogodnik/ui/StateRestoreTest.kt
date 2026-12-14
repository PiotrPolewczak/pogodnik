package pl.pogodnik.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.MainActivity
import pl.pogodnik.testutil.FakeDependencies
import pl.pogodnik.testutil.TestApp

/**
 * Zad. 3.2: składanie/rozkładanie Folda = zmiana konfiguracji / odtworzenie aktywności. Stan (aktywne miasto,
 * otwarty ekran, rozwinięte sekcje) musi przetrwać, a już wczytane dane nie mogą być pobierane ponownie.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w360dp-h860dp-xxhdpi")
class StateRestoreTest {

    @get:Rule(order = 0)
    val freshDependencies = object : ExternalResource() {
        override fun before() {
            TestApp.deps = FakeDependencies()
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val deps get() = TestApp.deps
    private fun hasState(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    @Test
    fun recreateKeepsActiveCityAndExpandedDayWithoutNewRefresh() {
        compose.waitForIdle()
        // Przełączenie miasta przez chip (Gdańsk nie ma danych w fake'u), potem powrót do Krakowa.
        compose.onNode(hasText("Gdańsk") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Kraków") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag("home_single_column")).performScrollToNode(hasState("zwinięte"))
        compose.onAllNodes(hasState("zwinięte"))[0].performClick()
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(hasState("rozwinięte")).fetchSemanticsNodes().size)
        val refreshesBefore = deps.weatherRepository.refreshCallCount

        compose.activityRule.scenario.recreate()
        compose.waitForIdle()

        assertEquals("krk", runBlocking { deps.cityRepository.activeCityId.first() })
        assertEquals("brak ponownego pobierania po odtworzeniu", refreshesBefore, deps.weatherRepository.refreshCallCount)
        compose.onNode(hasTestTag("home_single_column")).performScrollToNode(hasState("rozwinięte"))
        assertEquals(1, compose.onAllNodes(hasState("rozwinięte")).fetchSemanticsNodes().size)
        compose.onAllNodesWithText("Kraków")[0].assertExists()
    }

    @Test
    fun openScreenSurvivesRecreate() {
        compose.waitForIdle()
        compose.onNodeWithText("Ustawienia").performClick()
        compose.waitForIdle()

        compose.activityRule.scenario.recreate()
        compose.waitForIdle()

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Karty ekranu głównego"))
        compose.onNodeWithText("Karty ekranu głównego").assertExists()
    }
}
