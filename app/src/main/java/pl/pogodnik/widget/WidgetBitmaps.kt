package pl.pogodnik.widget

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews
import androidx.annotation.IdRes
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.FileProvider
import java.io.File
import pl.pogodnik.data.backgrounds.BackgroundResolver
import pl.pogodnik.data.backgrounds.ResolvedBackground
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.ui.background.BackgroundStyles
import pl.pogodnik.ui.icons.drawWeatherIcon
import pl.pogodnik.ui.theme.WeatherPalette

/**
 * Bitmapy widżetów: ikony (≤ 224 px) oraz opcjonalny fallback lokalnego tła miasta (`RGB_565` ≤ 512×320 px ≈ 327 KB)
 * współdzielony przez wszystkie warianty w [BitmapPool]. Tekst zostaje w natywnych `TextView`, paski zakresu to natywne widoki.
 */
object WidgetBitmaps {
    const val MAX_ICON_PX = 224
    const val MAX_BG_WIDTH_PX = 384
    const val MAX_BG_HEIGHT_PX = 240

    private fun render(width: Int, height: Int, block: DrawScope.() -> Unit): Bitmap {
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat()), block)
        return image.asAndroidBitmap()
    }

    fun icon(
        category: WeatherIconCategory,
        isDay: Boolean,
        style: IconPackStyle,
        palette: WeatherPalette,
        monochrome: Color,
        sizePx: Int,
    ): Bitmap {
        val px = sizePx.coerceIn(16, MAX_ICON_PX)
        return render(px, px) { drawWeatherIcon(category, isDay, style, palette, monochrome) }
    }

    /**
     * Dekoduje lokalny plik tła miasta w kompaktowym formacie `RGB_565` (≤ 512×320 px, maks. 327 KB)
     * — bezpieczny fallback dla podglądu w procesie oraz w razie braku `FileProvider`.
     */
    fun background(
        file: File,
        maxWidthPx: Int = MAX_BG_WIDTH_PX,
        maxHeightPx: Int = MAX_BG_HEIGHT_PX,
    ): Bitmap? {
        if (!file.isFile || file.length() == 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidthPx && bounds.outHeight / (sample * 2) >= maxHeightPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        if (decoded.width <= maxWidthPx && decoded.height <= maxHeightPx) return decoded
        val scale = minOf(maxWidthPx.toFloat() / decoded.width, maxHeightPx.toFloat() / decoded.height)
        val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
        val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }
}

/**
 * Wiąże tło pogodowe widżetu (kaskada 3-poziomowa z [BackgroundResolver]):
 * - dla wbudowanego zasobu używa `setImageViewResource`,
 * - dla lokalnego pliku miasta z `filesDir/city-backgrounds/` preferuje [FileProvider] (`setImageViewUri`
 *   z nadaniem `FLAG_GRANT_READ_URI_PERMISSION` pakietom launchera `CATEGORY_HOME` — zerowe obciążenie Bindera),
 *   a w podglądzie wewnątrz procesu lub gdy plik leży poza `FileProvider` przechodzi na współdzieloną
 *   bitmapę `RGB_565` (≤ 512×320 px) z [BitmapPool].
 */
object WidgetBackgroundBinder {
    fun bind(
        context: Context,
        rv: RemoteViews,
        @IdRes viewId: Int,
        cityId: String?,
        style: String,
        category: WeatherIconCategory,
        isDay: Boolean,
        resolver: BackgroundResolver?,
        bitmaps: BitmapPool,
        preferFileProvider: Boolean = true,
        uriProvider: (Context, File) -> Uri? = ::fileProviderUri,
    ) {
        val fallbackRes = BackgroundStyles.resource(context, style, category, isDay, wide = true)
        val resolved = resolver?.resolve(cityId, style, category, isDay, wide = true)
            ?: ResolvedBackground.Resource(fallbackRes)
        when (resolved) {
            is ResolvedBackground.Resource -> rv.setImageViewResource(viewId, resolved.id)
            is ResolvedBackground.LocalFile -> {
                val uri = if (preferFileProvider) uriProvider(context, resolved.file) else null
                if (uri != null) {
                    grantLauncherRead(context, uri)
                    rv.setImageViewUri(viewId, uri)
                } else {
                    val bmp = bitmaps.background(resolved.file)
                    if (bmp != null) {
                        rv.setImageViewBitmap(viewId, bmp)
                    } else {
                        rv.setImageViewResource(viewId, fallbackRes)
                    }
                }
            }
        }
    }

    /**
     * URI z `FileProvider` z wersją pliku w parametrze `v` (FileProvider go ignoruje przy otwieraniu).
     * Bez niej po „Wygeneruj ponownie” / imporcie URI byłby identyczny, a `ImageView.setImageURI` w launcherze
     * (reapply tego samego układu) pomija ponowne ładowanie równego URI — widżet zostałby przy starym obrazie.
     */
    internal fun fileProviderUri(context: Context, file: File): Uri? = runCatching {
        withVersion(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file), file)
    }.getOrNull()

    internal fun withVersion(uri: Uri, file: File): Uri =
        uri.buildUpon().appendQueryParameter("v", file.lastModified().toString()).build()

    private fun grantLauncherRead(context: Context, uri: Uri) {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = runCatching {
            context.packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo?.packageName }
        }.getOrDefault(emptyList())
        val targets = (launchers + listOf("com.sec.android.app.launcher", "com.android.systemui")).distinct()
        targets.forEach { pkg ->
            runCatching { context.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}
