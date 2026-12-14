package pl.pogodnik.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.settings.DataStoreStudioRepository
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.widget.StudioAlign
import pl.pogodnik.domain.widget.StudioBlock
import pl.pogodnik.domain.widget.StudioConfig
import pl.pogodnik.domain.widget.StudioEdits
import pl.pogodnik.domain.widget.StudioPalette
import pl.pogodnik.domain.widget.StudioRow
import pl.pogodnik.domain.widget.StudioTextSize
import pl.pogodnik.domain.widget.configOrStarter
import pl.pogodnik.testutil.InMemoryPreferencesDataStore
import pl.pogodnik.testutil.SampleData
import pl.pogodnik.testutil.TestApp

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w700dp-h820dp-xxhdpi")
class StudioTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val model = WidgetModelMapper.map(SampleData.snapshot, SampleData.nowMillis)

    @Test
    fun `configs survive serialization and widget ids map to configs`() = runTest {
        val repo = DataStoreStudioRepository(InMemoryPreferencesDataStore())
        val a = StudioConfig.starter("a", "Kuchnia").copy(palette = StudioPalette.BLUE, showCaptions = true, backgroundAlpha = 0.4f)
        val b = StudioConfig.starter("b", "Sypialnia")
        repo.save(a)
        repo.save(b)
        repo.save(a.copy(name = "Kuchnia 2")) // aktualizacja, nie duplikat
        assertEquals(listOf("Kuchnia 2", "Sypialnia"), repo.configs.first().map { it.name })
        assertEquals(a.copy(name = "Kuchnia 2"), AppJson.decodeFromString(StudioConfig.serializer(), AppJson.encodeToString(StudioConfig.serializer(), a.copy(name = "Kuchnia 2"))))

        repo.bind(11, "a")
        repo.bind(12, "a")
        repo.bind(13, "b")
        assertEquals("Kuchnia 2", repo.configFor(11)?.name)
        assertEquals(setOf(11, 12), repo.widgetsUsing("a").toSet())
        repo.unbind(12)
        assertEquals(listOf(11), repo.widgetsUsing("a"))
        repo.delete("a")
        assertNull(repo.configFor(11)) // usunięta konfiguracja zwalnia powiązania
        assertEquals("Sypialnia", repo.configFor(13)?.name)
    }

    @Test
    fun `widget added without configuration gets an editable starter config`() = runTest {
        val repo = DataStoreStudioRepository(InMemoryPreferencesDataStore())
        val first = repo.configOrStarter(42)
        assertEquals("Widżet na ekranie", first.name)
        assertEquals(first, repo.configFor(42))
        assertEquals(listOf(first), repo.configs.first())
        assertEquals(first, repo.configOrStarter(42)) // bez duplikatów przy kolejnych odświeżeniach
        assertEquals(1, repo.configs.first().size)
    }

    @Test
    fun `editor operations keep rows valid`() {
        var c = StudioConfig.starter("x")
        c = StudioEdits.addBlock(c, 0, StudioBlock.WIND)
        assertEquals(listOf(StudioBlock.CITY, StudioBlock.CLOCK, StudioBlock.WIND), c.rows[0].blocks)
        c = StudioEdits.addBlock(c, 0, StudioBlock.HUMIDITY)
        c = StudioEdits.addBlock(c, 0, StudioBlock.PRESSURE) // ponad limit 4 klocków
        assertEquals(4, c.rows[0].blocks.size)
        c = StudioEdits.addBlock(c, 1, StudioBlock.DAYS) // klocek szeroki zastępuje wiersz
        assertEquals(listOf(StudioBlock.DAYS), c.rows[1].blocks)
        assertEquals(c, StudioEdits.addBlock(c, 1, StudioBlock.WIND)) // do wiersza z klockiem szerokim nic nie dodajemy
        c = StudioEdits.removeBlock(c, 1, StudioBlock.DAYS)
        assertEquals(2, c.rows.size) // pusty wiersz znika
        c = StudioEdits.moveRow(c, 1, -1)
        assertEquals(listOf(StudioBlock.HOURS), c.rows[0].blocks)
        repeat(10) { c = StudioEdits.addRow(c) }
        assertEquals(StudioEdits.MAX_ROWS, c.rows.size)
    }

    @Test
    fun `block values come from the widget model`() {
        assertEquals("Kraków", StudioRenderer.valueOf(StudioBlock.CITY, model))
        assertEquals(model.temperature, StudioRenderer.valueOf(StudioBlock.TEMPERATURE, model))
        assertTrue(StudioRenderer.valueOf(StudioBlock.WIND, model)!!.contains("km/h"))
        assertTrue(StudioRenderer.valueOf(StudioBlock.HUMIDITY, model)!!.endsWith("%"))
        assertEquals("Dobry", StudioRenderer.valueOf(StudioBlock.AIR_QUALITY, model))
        assertNull(StudioRenderer.valueOf(StudioBlock.HOURS, model))
    }

    private fun capture(config: StudioConfig, w: Int, h: Int, name: String, dark: Boolean = true) {
        val rv = StudioRenderer.render(context, config, model, dark, IconPackStyle.LINE, null)
        val density = context.resources.displayMetrics.density
        val host = FrameLayout(context).apply {
            setBackgroundColor(if (dark) 0xFF3A4A5A.toInt() else 0xFFB7C9DB.toInt())
            setPadding(24, 24, 24, 24)
        }
        val view: View = rv.apply(context, host)
        host.addView(view, ViewGroup.LayoutParams((w * density).toInt(), (h * density).toInt()))
        host.measure(
            View.MeasureSpec.makeMeasureSpec((w * density).toInt() + 48, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((h * density).toInt() + 48, View.MeasureSpec.EXACTLY),
        )
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        val bitmap = android.graphics.Bitmap.createBitmap(host.measuredWidth, host.measuredHeight, android.graphics.Bitmap.Config.ARGB_8888)
        host.draw(android.graphics.Canvas(bitmap))
        bitmap.captureRoboImage("src/test/screenshots/studio_$name.png")
    }

    @Test
    fun studioScreenshots() {
        capture(StudioConfig.starter("s"), 420, 190, "starter_main")
        capture(
            StudioConfig(
                id = "c", name = "Szczegóły", showCaptions = true, palette = StudioPalette.LIGHT, backgroundAlpha = 0.7f,
                rows = listOf(
                    StudioRow(listOf(StudioBlock.TEMPERATURE, StudioBlock.CONDITION), StudioAlign.CENTER, StudioTextSize.LARGE),
                    StudioRow(listOf(StudioBlock.WIND, StudioBlock.HUMIDITY, StudioBlock.PRESSURE), StudioAlign.CENTER, StudioTextSize.SMALL),
                    StudioRow(listOf(StudioBlock.DAYS)),
                ),
            ),
            320, 300, "captions_light", dark = false,
        )
    }
}
