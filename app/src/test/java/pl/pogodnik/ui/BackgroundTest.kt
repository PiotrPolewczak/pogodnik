package pl.pogodnik.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.testutil.TestApp
import pl.pogodnik.ui.background.WeatherBackgrounds

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class BackgroundTest {

    @Test
    fun `every weather category has a bundled day and night background`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        WeatherIconCategory.entries.forEach { category ->
            listOf(true, false).forEach { day ->
                val name = WeatherBackgrounds.resourceName(category, day)
                @Suppress("DiscouragedApi")
                val id = context.resources.getIdentifier(name, "drawable", context.packageName)
                assertTrue("brak zasobu $name", id != 0)
                assertEquals(name, context.resources.getResourceEntryName(WeatherBackgrounds.resource(category, day)))
            }
        }
        assertEquals("bg_overcast_night", WeatherBackgrounds.resourceName(WeatherIconCategory.UNKNOWN, isDay = false))
    }

    @Test
    fun `background styles fall back to painterly until a complete set is bundled`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val styles = pl.pogodnik.ui.background.BackgroundStyles
        assertEquals("bg_photo_rain_night", styles.resourceName("photo", WeatherIconCategory.RAIN, isDay = false))
        assertEquals("bg_rain_night", styles.resourceName("painterly", WeatherIconCategory.RAIN, isDay = false))
        assertEquals(WeatherBackgrounds.resource(WeatherIconCategory.SNOW, true), styles.resource(context, "nieistniejacy", WeatherIconCategory.SNOW, true))
        assertEquals(listOf("painterly", "photo", "minimal", "city"), styles.available(context))
        // Widżety: poziomy kadr z dolnej części obrazu.
        assertEquals("bg_city_rain_night_w", context.resources.getResourceEntryName(styles.resource(context, "city", WeatherIconCategory.RAIN, false, wide = true)))
        assertEquals("bg_rain_night_w", context.resources.getResourceEntryName(styles.resource(context, "painterly", WeatherIconCategory.RAIN, false, wide = true)))
        assertTrue(styles.resource(context, "city", WeatherIconCategory.RAIN, false) != WeatherBackgrounds.resource(WeatherIconCategory.RAIN, false))
    }
}
