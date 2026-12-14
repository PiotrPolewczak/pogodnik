package pl.pogodnik.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.data.backgrounds.BackgroundScene
import pl.pogodnik.data.backgrounds.CityBackgroundArchive
import pl.pogodnik.data.backgrounds.CityBackgroundPack
import pl.pogodnik.data.backgrounds.CityBackgroundStore
import pl.pogodnik.data.backgrounds.CitySceneMeta
import pl.pogodnik.data.backgrounds.GenerationMode
import pl.pogodnik.data.secrets.SecretCipher
import pl.pogodnik.data.secrets.SecretName
import pl.pogodnik.data.secrets.SecretStore
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.model.GeoPoint
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.testutil.TestApp
import pl.pogodnik.ui.background.CityBackgroundsScreen
import pl.pogodnik.ui.theme.PogodaTheme
import pl.pogodnik.work.CityGenerationProgress

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w700dp-h820dp-xxhdpi")
class CityBackgroundsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val passThroughCipher = object : SecretCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(sealed: ByteArray): ByteArray = sealed
    }

    private val cities = listOf(
        SavedCity("krakow", "Kraków", "małopolskie", "PL", GeoPoint(50.06, 19.94)),
        SavedCity("gdansk", "Gdańsk", "pomorskie", "PL", GeoPoint(54.35, 18.65)),
    )

    private fun writeGradientWebp(file: File, width: Int, height: Int, topColor: Int, bottomColor: Int) {
        file.parentFile?.mkdirs()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height.toFloat(), topColor, bottomColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        file.outputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, out)
        }
        bmp.recycle()
    }

    @Test
    fun `no-key state disables generation, keeps ZIP import enabled and exposes no free prompt`() {
        val store = CityBackgroundStore(tmp.newFolder("no-key-bg"))
        val secrets = SecretStore(File(tmp.root, "no-key-secrets.bin"), passThroughCipher)
        val archive = CityBackgroundArchive(store)

        compose.setContent {
            PogodaTheme(AppTheme.OLED) {
                CityBackgroundsScreen(
                    cities = cities,
                    activeCityId = "krakow",
                    initialStyle = "city",
                    store = store,
                    secretStore = secrets,
                    archive = archive,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Klucz API kie.ai (opcjonalny)").assertIsDisplayed()
        compose.onNodeWithText("Wygeneruj próbkę (1 obraz)").assertIsNotEnabled()
        compose.onNodeWithText("Wygeneruj pakiet (6 scen)").assertIsNotEnabled()
        compose.onNodeWithText("Importuj ZIP").assertIsEnabled()
        compose.onNodeWithText("Kraków").assertIsDisplayed()
    }

    @Test
    fun `sample preview shows both app and widget crops and triggers pack resume`() {
        val store = CityBackgroundStore(tmp.newFolder("sample-bg"))
        val secrets = SecretStore(File(tmp.root, "sample-secrets.bin"), passThroughCipher)
        runBlocking {
            secrets.set(SecretName.KIE_AI_API_KEY, "sk-test-key-12345")
            writeGradientWebp(
                store.fileFor("krakow", "city", BackgroundScene.SAMPLE, wide = false),
                width = 360,
                height = 640,
                topColor = Color.rgb(66, 133, 244),
                bottomColor = Color.rgb(245, 200, 120),
            )
            writeGradientWebp(
                store.fileFor("krakow", "city", BackgroundScene.SAMPLE, wide = true),
                width = 360,
                height = 225,
                topColor = Color.rgb(90, 150, 235),
                bottomColor = Color.rgb(245, 190, 110),
            )
            store.recordScene("krakow", "Kraków", "city", CityBackgroundPack.BASIC_6, BackgroundScene.SAMPLE, CitySceneMeta(model = "z-image"))
        }

        val started = mutableListOf<Triple<String, GenerationMode, BackgroundScene?>>()
        var activated: Pair<String, String>? = null
        compose.setContent {
            PogodaTheme(AppTheme.OLED) {
                CityBackgroundsScreen(
                    cities = cities,
                    activeCityId = "krakow",
                    initialStyle = "city",
                    store = store,
                    secretStore = secrets,
                    archive = CityBackgroundArchive(store),
                    weatherBackgroundEnabled = true,
                    activeBackgroundStyle = "painterly",
                    onActivateStyle = { cityId, style -> activated = cityId to style },
                    onBack = {},
                    onStartGeneration = { city, _, _, mode, scene, _ -> started += Triple(city.id, mode, scene) },
                )
            }
        }
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithContentDescription("Podgląd próbki aplikacji").assertExists(); true }.getOrDefault(false)
        }
        compose.onNodeWithText("Ustaw jako aktywne tło").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("krakow" to "city", activated)

        // Kliknięcie podglądu próbki otwiera pełnoekranową galerię bez przycinania.
        compose.onNodeWithContentDescription("Podgląd próbki aplikacji").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bezchmurnie (dzień) (1/1)").assertIsDisplayed()
        compose.onNodeWithText("Zamknij").performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Podgląd próbki widżetu").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Dokończ (1/6)").performScrollTo().assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf(Triple("krakow", GenerationMode.PACK, null)), started)
    }

    @Test
    fun `progress state shows active progress, cancel button and saved sets list`() {
        val store = CityBackgroundStore(tmp.newFolder("progress-bg"))
        val secrets = SecretStore(File(tmp.root, "progress-secrets.bin"), passThroughCipher)
        runBlocking {
            secrets.set(SecretName.KIE_AI_API_KEY, "sk-test-key-99999")
            listOf(
                BackgroundScene(WeatherIconCategory.CLEAR, true),
                BackgroundScene(WeatherIconCategory.CLEAR, false),
                BackgroundScene(WeatherIconCategory.OVERCAST, true),
            ).forEach { scene ->
                writeGradientWebp(store.fileFor("krakow", "city", scene, wide = false), 360, 640, Color.DKGRAY, Color.LTGRAY)
                writeGradientWebp(store.fileFor("krakow", "city", scene, wide = true), 360, 225, Color.DKGRAY, Color.LTGRAY)
                store.recordScene("krakow", "Kraków", "city", CityBackgroundPack.BASIC_6, scene, CitySceneMeta(model = "z-image"))
            }
        }

        var cancelledPair: Pair<String, String>? = null
        compose.setContent {
            PogodaTheme(AppTheme.OLED) {
                CityBackgroundsScreen(
                    cities = cities,
                    activeCityId = "krakow",
                    initialStyle = "city",
                    store = store,
                    secretStore = secrets,
                    archive = CityBackgroundArchive(store),
                    onBack = {},
                    progressOverride = CityGenerationProgress(
                        running = true,
                        done = 3,
                        total = 6,
                        currentSceneKey = "rain_day",
                    ),
                    onCancelGeneration = { cityId, style -> cancelledPair = cityId to style },
                )
            }
        }
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithContentDescription("Podgląd próbki aplikacji").assertExists(); true }.getOrDefault(false)
        }
        compose.onNodeWithText("Generowanie: 3/6 · Deszcz (dzień)").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage("src/test/screenshots/city_backgrounds_700x820.png")

        compose.onNodeWithText("Anuluj").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("krakow" to "city", cancelledPair)
        assertTrue(store.existingScenes("krakow", "city").size == 3)
    }
}
