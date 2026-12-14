package pl.pogodnik.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.ChartStyle
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.testutil.SampleData
import pl.pogodnik.testutil.TestApp
import pl.pogodnik.ui.home.HomeActions
import pl.pogodnik.domain.model.CardHeight
import pl.pogodnik.domain.model.CardLayout
import pl.pogodnik.domain.model.HomeCard
import androidx.compose.ui.test.onNodeWithText
import pl.pogodnik.ui.home.HomeScreen
import pl.pogodnik.ui.home.HomeUiState
import pl.pogodnik.ui.icons.WeatherIcon
import pl.pogodnik.ui.theme.PogodaTheme

/**
 * Zrzuty Roborazzi w trzech profilach Galaxy Z Fold 6 (zad. 3.1 / 3.2):
 * ekran zewnętrzny 360×860 dp, główny w pionie 700×820 dp i w poziomie 820×700 dp.
 * Nagrywanie: `./gradlew :app:recordRoborazziDebug`, weryfikacja: `./gradlew :app:verifyRoborazziDebug`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class)
class FoldScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val state = HomeUiState(
        loaded = true,
        cities = listOf(SampleData.krakow, SampleData.gdansk),
        activeCity = SampleData.krakow,
        snapshot = SampleData.snapshot,
        settings = AppSettings(),
        expandedDays = setOf(SampleData.snapshot.daily[1].dateIso),
    )

    private fun home(file: String, theme: AppTheme = AppTheme.OLED, settings: AppSettings = state.settings, editing: Boolean = false) {
        compose.setContent {
            PogodaTheme(theme, settings.iconPackStyle, settings.grayscaleCharts, settings.readableMode) {
                HomeScreen(state.copy(settings = settings.copy(theme = theme), editing = editing), HomeActions(), nowEpochMillis = SampleData.nowMillis)
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$file.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h860dp-xxhdpi")
    fun coverScreen_singleColumn() {
        home("fold6_cover_360x860_oled")
        compose.onNodeWithTag("home_single_column").assertExists()
    }

    @Test
    @Config(qualifiers = "w700dp-h820dp-xxhdpi")
    fun mainScreenPortrait_twoPanes() {
        home("fold6_main_700x820_oled")
        compose.onNodeWithTag("home_grid").assertExists()
    }

    @Test
    @Config(qualifiers = "w820dp-h700dp-xxhdpi")
    fun mainScreenLandscape_twoPanes() {
        home("fold6_main_820x700_light", theme = AppTheme.LIGHT, settings = AppSettings(chartStyle = ChartStyle.BAR, chartStepHours = 3))
        compose.onNodeWithTag("home_grid").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h860dp-xxhdpi")
    fun coverScreen_readableMonoTheme() {
        home("fold6_cover_360x860_mono_readable", theme = AppTheme.MONO, settings = AppSettings(readableMode = true, chartStepHours = 3))
    }

    @Test
    @Config(qualifiers = "w700dp-h820dp-xxhdpi")
    fun mainScreen_tileEditorWithWideChartAndHiddenCard() {
        home(
            "fold6_main_700x820_editor",
            settings = AppSettings(
                cardOrder = listOf(HomeCard.CHART, HomeCard.CURRENT, HomeCard.DAILY, HomeCard.WIND, HomeCard.PRESSURE_UV, HomeCard.AIR_QUALITY),
                hiddenCards = setOf(HomeCard.AIR_QUALITY),
                cardLayouts = mapOf(
                    HomeCard.CHART to CardLayout(wide = true, height = CardHeight.COMPACT),
                    HomeCard.DAILY to CardLayout(height = CardHeight.COMPACT),
                ),
            ),
            editing = true,
        )
        compose.onNodeWithText("Edycja kafelków").assertExists()
        compose.onNodeWithText("Gotowe").assertExists()
    }

    @Test
    @Config(qualifiers = "w700dp-h820dp-xxhdpi")
    fun modelComparisonCard() {
        compose.setContent {
            PogodaTheme(AppTheme.OLED) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    pl.pogodnik.ui.home.ModelComparisonCard(SampleData.snapshot, SampleData.nowMillis / 1000, Modifier.padding(16.dp))
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/model_comparison_card.png")
    }

    @Test
    @Config(qualifiers = "w700dp-h820dp-xxhdpi")
    fun themesAndIconPacks() {
        compose.setContent {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppTheme.entries.forEach { theme ->
                    PogodaTheme(theme) {
                        Surface(color = MaterialTheme.colorScheme.background) {
                            Column(Modifier.padding(8.dp)) {
                                Text(theme.name, color = MaterialTheme.colorScheme.onBackground)
                                IconPackStyle.entries.forEach { style -> IconRow(style) }
                            }
                        }
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/themes_and_icon_packs.png")
    }

    @Composable
    private fun IconRow(style: IconPackStyle) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            WeatherIconCategory.entries.forEach { c -> WeatherIcon(c, isDay = true, contentDescription = c.name, size = 32.dp, style = style) }
            WeatherIcon(WeatherIconCategory.CLEAR, isDay = false, contentDescription = "noc", size = 32.dp, style = style)
        }
    }
}
