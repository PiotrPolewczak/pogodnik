package pl.pogodnik.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.testutil.SampleData
import pl.pogodnik.testutil.TestApp

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, qualifiers = "w700dp-h820dp-xxhdpi")
class WidgetTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val model = WidgetModelMapper.map(SampleData.snapshot, SampleData.nowMillis)
    private val dark = WidgetLook(dark = true, iconStyle = IconPackStyle.LINE, grayscale = false)

    @Test
    fun `model maps current weather, hour strip from now and days on a shared scale`() {
        assertEquals("Kraków", model.cityName)
        assertEquals("Teraz", model.hours.first().label)
        assertEquals("19:00", model.hours[1].label)
        assertEquals(8, model.hours.size)
        assertEquals(WeatherWidgetRenderer.MAX_DAYS, model.days.size)
        assertEquals("Dziś", model.days.first().label)
        assertNotNull(model.days.first().markerFraction)
        assertNull(model.days[1].markerFraction)
        // Wspólna skala: najzimniejsze minimum = 0, najcieplejsze maksimum = 1.
        assertEquals(0f, model.days.minOf { minOf(it.startFraction, it.markerFraction ?: 1f) }, 1e-6f)
        assertEquals(1f, model.days.maxOf { it.endFraction }, 1e-6f)
        assertTrue(model.days.all { it.startFraction <= it.endFraction })
        assertTrue(model.warning!!.contains("Oblodzenie"))
        assertTrue(model.contentDescription.startsWith("Kraków:"))
    }

    @Test
    fun `stale data is flagged after three hours`() {
        val later = WidgetModelMapper.map(SampleData.snapshot, SampleData.snapshot.fetchedAtEpochMillis + 4 * 3_600_000L)
        assertTrue(later.isStale)
    }

    @Test
    fun `every kind stays within the 16-variant RemoteViews limit and covers the Fold 6 main screen`() {
        WidgetKind.entries.forEach { assertTrue(WeatherWidgetRenderer.variants(it).size <= 16) }
        // Rzeczywisty rozmiar karty 6×4 na rozłożonym Foldzie 6 (dumpsys appwidget): 681×471 dp.
        val best = WeatherWidgetRenderer.variants(WidgetKind.LARGE).filter { it.widthDp <= 681f && it.heightDp <= 471f }
            .maxBy { it.widthDp * it.heightDp }
        assertEquals(8, best.hours)
        assertEquals(7, best.days)
    }

    @Test
    fun `hour cell count follows widget width and day rows follow height`() {
        assertEquals(0, WeatherWidgetRenderer.daysFor(200f))
        assertEquals(4, WeatherWidgetRenderer.daysFor(310f))
        assertEquals(7, WeatherWidgetRenderer.daysFor(400f))
        assertEquals(5, WeatherWidgetRenderer.daysFor(340f))
        assertEquals(3, WeatherWidgetRenderer.hoursFor(180f))
        assertEquals(8, WeatherWidgetRenderer.hoursFor(560f))
        assertEquals(2, WeatherWidgetRenderer.hoursFor(60f))
    }

    @Test
    fun `bitmaps of the largest widget stay far below the binder limit`() {
        val pool = BitmapPool(dark, density = 2.625f) // gęstość ekranu głównego Fold 6
        WeatherWidgetRenderer.variants(WidgetKind.LARGE).forEach { v ->
            WeatherWidgetRenderer.single(context, WidgetKind.LARGE, model, dark, v, WidgetIntents(null, null, null), pool)
        }
        val bytes = pool.all.sumOf { it.allocationByteCount }
        assertTrue("Bitmapy zajmują $bytes B", bytes < 400_000)
        assertTrue(pool.all.all { maxOf(it.width, it.height) <= WidgetBitmaps.MAX_ICON_PX })
    }

    @Test
    fun `native range bar weights place fill between min and max and the marker on the shared scale`() {
        val w = BarWeights.of(0.25f, 0.75f, 0.5f)
        assertEquals(0.75f, 1f / w.fillOuter, 1e-6f)                    // koniec wypełnienia
        assertEquals(0.5f, (1f / w.fillOuter) / w.fillInner, 1e-6f)     // długość = max − min
        assertEquals(0.5f, 1f / w.marker!!, 1e-6f)
        // Dzień o stałej temperaturze i skrajne wartości nie dają dzielenia przez zero.
        val flat = BarWeights.of(1f, 1f, 0f)
        assertTrue(flat.fillOuter.isFinite() && flat.fillInner.isFinite() && flat.marker!!.isFinite())
        assertTrue((1f / flat.fillOuter) / flat.fillInner > 0.03f)
        assertNull(BarWeights.of(0f, 1f, null).marker)
    }

    private fun capture(kind: WidgetKind, variant: WidgetVariant, look: WidgetLook, name: String, withData: Boolean = true) =
        captureModel(kind, variant, look, if (withData) model else null, name)

    private fun captureModel(kind: WidgetKind, variant: WidgetVariant, look: WidgetLook, m: WidgetModel?, name: String) {
        val rv = WeatherWidgetRenderer.single(context, kind, m, look, variant, WidgetIntents(null, null, null))
        val density = context.resources.displayMetrics.density
        val host = FrameLayout(context).apply {
            setBackgroundColor(if (look.dark) 0xFF3A4A5A.toInt() else 0xFFB7C9DB.toInt()) // „tapeta”
            setPadding(24, 24, 24, 24)
        }
        val view: View = rv.apply(context, host)
        host.addView(view, ViewGroup.LayoutParams((variant.widthDp * density).toInt(), (variant.heightDp * density).toInt()))
        val w = View.MeasureSpec.makeMeasureSpec(((variant.widthDp * density) + 48).toInt(), View.MeasureSpec.EXACTLY)
        val h = View.MeasureSpec.makeMeasureSpec(((variant.heightDp * density) + 48).toInt(), View.MeasureSpec.EXACTLY)
        host.measure(w, h)
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        val bitmap = android.graphics.Bitmap.createBitmap(host.measuredWidth, host.measuredHeight, android.graphics.Bitmap.Config.ARGB_8888)
        host.draw(android.graphics.Canvas(bitmap))
        bitmap.captureRoboImage("src/test/screenshots/widget_$name.png")
    }

    /** Najtrudniejszy przypadek kontrastu: bezchmurny dzień (jasne niebo) we wszystkich stylach teł. */
    @Test
    fun sunnyDayBackgroundsInAllStyles() {
        val sunny = model.copy(category = pl.pogodnik.domain.model.WeatherIconCategory.CLEAR, isDay = true)
        listOf("painterly", "photo", "minimal", "city").forEach { style ->
            listOf(true, false).forEach { darkTheme ->
                val look = WidgetLook(darkTheme, IconPackStyle.LINE, grayscale = false, weatherBackground = true, backgroundStyle = style)
                captureModel(WidgetKind.LARGE, WidgetVariant(681f, 471f, 8, 7, true), look, sunny, "sunny_${style}_${if (darkTheme) "dark" else "light"}")
            }
        }
    }

    @Test
    fun widgetScreenshots() {
        val light = dark.copy(dark = false)
        capture(WidgetKind.LARGE, WidgetVariant(340f, 320f, 6, WeatherWidgetRenderer.daysFor(320f), true), dark, "large_340x320_dark")
        // Rzeczywisty rozmiar karty 6×4 na Foldzie 6 — wiersze dni muszą wypełnić całą wysokość.
        capture(WidgetKind.LARGE, WidgetVariant(681f, 471f, 8, 7, true), dark, "large_681x471_fold6_dark")
        capture(WidgetKind.LARGE, WidgetVariant(681f, 471f, 8, 7, true), dark.copy(weatherBackground = true), "large_681x471_fold6_background")
        capture(WidgetKind.MEDIUM, WidgetVariant(330f, 235f, 6, 0, true), light.copy(weatherBackground = true), "medium_330x235_light_background")
        capture(WidgetKind.LARGE, WidgetVariant(250f, 260f, 4, 2, true), light, "large_250x260_light")
        capture(WidgetKind.MEDIUM, WidgetVariant(320f, 110f, 2, 0, false), dark, "medium_320x110_strip_dark")
        capture(WidgetKind.MEDIUM, WidgetVariant(330f, 235f, 6, 0, true), dark, "medium_330x235_dark")
        capture(WidgetKind.WIDE, WidgetVariant(400f, 60f, 4, 0, true), dark, "wide_400x60_dark")
        capture(WidgetKind.SMALL, WidgetVariant(110f, 110f, 0, 0, true), dark, "small_110_dark")
        capture(WidgetKind.SMALL, WidgetVariant(60f, 60f, 0, 0, false), light, "small_60_light")
        capture(WidgetKind.SMALL, WidgetVariant(73f, 96f, 0, 0, false), dark, "small_73x96_fold6_dark")
        capture(WidgetKind.MEDIUM, WidgetVariant(320f, 130f, 5, 0, true), dark, "medium_empty_dark", withData = false)
    }

    @Test
    fun `city background Parcel size stays small with FileProvider URI and RGB_565 fallback shares one bitmap`() {
        val cityDir = java.io.File(context.filesDir, "city-backgrounds")
        val store = pl.pogodnik.data.backgrounds.CityBackgroundStore(cityDir)
        val scene = pl.pogodnik.data.backgrounds.BackgroundScene(pl.pogodnik.domain.model.WeatherIconCategory.RAIN, isDay = true)
        val wideFile = store.fileFor("krakow", "city", scene, wide = true)
        wideFile.parentFile?.mkdirs()
        try {
            // Obraz 1024×640 (proporcja 1,6:1 jak z CityImageProcessor).
            val bmp = android.graphics.Bitmap.createBitmap(1024, 640, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(bmp).drawColor(0xFF284B70.toInt())
            wideFile.outputStream().use { out -> bmp.compress(android.graphics.Bitmap.CompressFormat.WEBP_LOSSY, 80, out) }
            bmp.recycle()

            val resolver = pl.pogodnik.data.backgrounds.BackgroundResolver(store) { style, cat, isDay, wide ->
                pl.pogodnik.ui.background.BackgroundStyles.resource(context, style, cat, isDay, wide)
            }
            val rainModel = model.copy(category = pl.pogodnik.domain.model.WeatherIconCategory.DRIZZLE, isDay = true)
            val look = WidgetLook(
                dark = true,
                iconStyle = IconPackStyle.LINE,
                grayscale = false,
                weatherBackground = true,
                backgroundStyle = "city",
                cityId = "krakow",
            )
            // Kaskada 3-poziomowa: DRIZZLE (brak pliku) → RAIN (lokalny plik miasta Kraków).
            val resolved = resolver.resolve("krakow", "city", pl.pogodnik.domain.model.WeatherIconCategory.DRIZZLE, isDay = true, wide = true)
            assertEquals(pl.pogodnik.data.backgrounds.ResolvedBackground.LocalFile(wideFile), resolved)
            // Miasto bez własnych teł → zasób wbudowany.
            assertTrue(resolver.resolve("gdansk", "city", pl.pogodnik.domain.model.WeatherIconCategory.DRIZZLE, isDay = true, wide = true) is pl.pogodnik.data.backgrounds.ResolvedBackground.Resource)

            fun parcelSize(rv: android.widget.RemoteViews): Int {
                val parcel = android.os.Parcel.obtain()
                return try {
                    rv.writeToParcel(parcel, 0)
                    parcel.dataSize()
                } finally {
                    parcel.recycle()
                }
            }

            // 1. Wariant preferowany: FileProvider URI (`setImageViewUri`) dla wszystkich 16 wariantów WidgetKind.LARGE.
            // (W Robolectric na Windowsie FileProvider używa ścieżek z `\` zamiast `/`, więc fallback testowy daje identyczny URI.)
            val contentUri = WidgetBackgroundBinder.fileProviderUri(context, wideFile)
                ?: android.net.Uri.parse("content://${context.packageName}.fileprovider/city_backgrounds/krakow/city/${wideFile.name}")
            val rvUri = WeatherWidgetRenderer.build(
                context, WidgetKind.LARGE, rainModel, look, WidgetIntents(null, null, null),
                density = 2.625f, resolver = resolver, preferFileProvider = true,
                uriProvider = { _, _ -> contentUri },
            )
            val uriParcelBytes = parcelSize(rvUri)

            // 2. Wariant fallback: współdzielona bitmapa RGB_565 (≤ 512×320 px) w BitmapPool.
            val fallbackPool = BitmapPool(look, density = 2.625f)
            WeatherWidgetRenderer.variants(WidgetKind.LARGE).forEach { v ->
                WeatherWidgetRenderer.single(
                    context, WidgetKind.LARGE, rainModel, look, v, WidgetIntents(null, null, null),
                    bitmaps = fallbackPool, resolver = resolver, preferFileProvider = false,
                )
            }
            val rvBmp = WeatherWidgetRenderer.build(
                context, WidgetKind.LARGE, rainModel, look, WidgetIntents(null, null, null),
                density = 2.625f, resolver = resolver, preferFileProvider = false,
            )
            val bmpParcelBytes = parcelSize(rvBmp)
            val poolBytes = fallbackPool.all.sumOf { it.allocationByteCount }
            val bgBmp = fallbackPool.background(wideFile)!!
            println("SPIKE_WIDGET_PARCEL: uri=${uriParcelBytes}B, rgb565=${bmpParcelBytes}B, pool=${poolBytes}B, bg=${bgBmp.width}x${bgBmp.height}/${bgBmp.config}")

            assertTrue("URI Parcel powinien mieć duży zapas poniżej 1 MB Bindera (było $uriParcelBytes B)", uriParcelBytes < 400_000)
            assertTrue("URI Parcel ($uriParcelBytes B) powinien być istotnie mniejszy niż bitmapa ($bmpParcelBytes B)", uriParcelBytes < bmpParcelBytes)
            assertTrue("Bitmapa tła musi zmieścić się w 384x240 px (było ${bgBmp.width}x${bgBmp.height})", bgBmp.width <= 384 && bgBmp.height <= 240)
            assertTrue("Cały BitmapPool z tłem RGB_565 < 600 KB (było $poolBytes B)", poolBytes < 600_000)

            // StudioRenderer również obsługuje lokalne tło miasta bez błędów.
            val studioRv = StudioRenderer.render(
                context = context,
                config = pl.pogodnik.domain.widget.StudioConfig.starter("s1", "Test").copy(weatherBackground = true),
                model = rainModel,
                themeDark = true,
                iconStyle = IconPackStyle.LINE,
                openApp = null,
                backgroundStyle = "city",
                cityId = "krakow",
                resolver = resolver,
                preferFileProvider = false,
            )
            val host = FrameLayout(context)
            assertNotNull(studioRv.apply(context, host))
        } finally {
            java.io.File(cityDir, "krakow").deleteRecursively()
        }
    }
}
