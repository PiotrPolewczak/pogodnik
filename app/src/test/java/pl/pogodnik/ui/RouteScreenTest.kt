package pl.pogodnik.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.data.location.ReverseGeocoder
import pl.pogodnik.data.route.RouteGeometry
import pl.pogodnik.data.route.RouteService
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.PlaceSearchResult
import pl.pogodnik.testutil.SampleData
import pl.pogodnik.testutil.TestApp
import pl.pogodnik.ui.route.RouteScreen
import pl.pogodnik.ui.route.RouteViewModel
import pl.pogodnik.ui.theme.PogodaTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w700dp-h820dp-xxhdpi")
class RouteScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun routeScreenTwoPanes() {
        val now = SampleData.nowMillis
        val towns = listOf("Kraków", "Jędrzejów", "Kielce", "Radom", "Warszawa")
        val service = RouteService(
            resolveRedirect = { it },
            search = { q -> listOf(PlaceSearchResult(q, location = if (q == "Kraków") GeoPoint(50.06, 19.94) else GeoPoint(52.23, 21.01), source = "t")) },
            route = { RouteGeometry((0..10).map { GeoPoint(50.06 + it * 0.217, 19.94 + it * 0.107) }, (0..10).map { it * 1187.0 }, 295_083.0) },
            forecastMany = { pts -> pts.map { SampleData.snapshot.hourly } },
            reverse = ReverseGeocoder { p -> PlaceSearchResult(towns[((p.latitude - 50.06) / 0.55).toInt().coerceIn(1, 3)], location = p, source = "t") },
            currentLocation = { null },
            now = { now },
        )
        val vm = RouteViewModel(service) { now }
        vm.setInput("https://www.google.com/maps/dir/Krak%C3%B3w/Warszawa/")
        vm.addBreak(2, 30)
        vm.plan()
        compose.setContent {
            PogodaTheme(AppTheme.OLED) {
                val state = vm.state.collectAsState().value
                RouteScreen(state, vm, onBack = {}, nowEpochMillis = now)
            }
        }
        compose.waitUntil(5_000) { vm.state.value.result != null }
        compose.waitForIdle()
        compose.onNodeWithText("Kraków → Warszawa").assertExists()
        compose.onRoot().captureRoboImage("src/test/screenshots/route_700x820.png")
    }
}
