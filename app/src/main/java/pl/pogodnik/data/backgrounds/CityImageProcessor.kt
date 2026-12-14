package pl.pogodnik.data.backgrounds

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.roundToInt

/** Czysta geometria skalowania i kadrowania poziomego widżetów — taka sama formuła jak w `tools/backgrounds/generate.py`. */
data class ImageCropSpec(
    val scaledWidth: Int,
    val scaledHeight: Int,
    val cropX: Int,
    val cropY: Int,
    val cropWidth: Int,
    val cropHeight: Int,
)

object CityImageCrop {
    const val MAX_HEIGHT_PX = 1440
    const val WIDE_ASPECT = 1.6
    const val BOTTOM_FRACTION = 0.94

    fun compute(sourceWidth: Int, sourceHeight: Int): ImageCropSpec {
        require(sourceWidth > 0 && sourceHeight > 0) { "Niepoprawne wymiary obrazu: ${sourceWidth}x${sourceHeight}" }
        val (scaledW, scaledH) = if (sourceHeight > MAX_HEIGHT_PX) {
            val w = (sourceWidth.toDouble() * MAX_HEIGHT_PX / sourceHeight).roundToInt().coerceAtLeast(1)
            w to MAX_HEIGHT_PX
        } else {
            sourceWidth to sourceHeight
        }
        val cropH = (scaledW / WIDE_ASPECT).roundToInt().coerceIn(1, scaledH)
        val bottom = (scaledH * BOTTOM_FRACTION).roundToInt().coerceIn(cropH, scaledH)
        val top = (bottom - cropH).coerceAtLeast(0)
        return ImageCropSpec(
            scaledWidth = scaledW,
            scaledHeight = scaledH,
            cropX = 0,
            cropY = top,
            cropWidth = scaledW,
            cropHeight = cropH,
        )
    }

    /** Górna granica pikseli źródła (np. 8000×12500) — większe obrazy, także z importu ZIP, są odrzucane. */
    const val MAX_SOURCE_PIXELS = 100_000_000L

    /** Górna granica pikseli po zdekodowaniu (≈ 16 MB ARGB) — chroni przed OOM przy skrajnych proporcjach. */
    const val MAX_DECODED_PIXELS = 4_000_000L

    /**
     * Potęga dwójki dla `BitmapFactory.Options.inSampleSize` — unika dekodowania 4K do pełnej pamięci.
     * Zmniejsza do wys. ≥ [targetHeight] i jednocześnie do ≤ [MAX_DECODED_PIXELS] pikseli.
     */
    fun sampleSize(sourceHeight: Int, targetHeight: Int = MAX_HEIGHT_PX, sourceWidth: Int = 0): Int {
        var sample = 1
        while (sourceHeight / (sample * 2) >= targetHeight) {
            sample *= 2
        }
        if (sourceWidth > 0) {
            while ((sourceWidth.toLong() / sample) * (sourceHeight.toLong() / sample) > MAX_DECODED_PIXELS) {
                sample *= 2
            }
        }
        return sample
    }

    /** Czy wymiary obrazu nadają się do bezpiecznego przetworzenia (niezerowe, w limicie pikseli). */
    fun isAcceptable(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && width.toLong() * height <= MAX_SOURCE_PIXELS
}

/**
 * Lokalne przetwarzanie obrazu na urządzeniu (zad. 4.2):
 * skalowanie do wys. ≤ 1440 px, kompresja `WEBP_LOSSY` (jakość 80) oraz wycięcie poziomego kadru `*_w.webp`
 * z dolnej części obrazu (horyzont i panorama miasta dla widżetów), z jawnym zwalnianiem bitmap.
 */
object CityImageProcessor {
    private const val WEBP_QUALITY = 80

    fun process(sourceFile: File, portraitDest: File, wideDest: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Nie udało się odczytać wymiarów obrazu ${sourceFile.name}" }
        require(CityImageCrop.isAcceptable(bounds.outWidth, bounds.outHeight)) {
            "Obraz ${sourceFile.name} jest za duży (${bounds.outWidth}×${bounds.outHeight} px)"
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = CityImageCrop.sampleSize(bounds.outHeight, sourceWidth = bounds.outWidth)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOpts)
            ?: error("Nie udało się zdekodować obrazu ${sourceFile.name}")
        var scaled: Bitmap? = null
        var wide: Bitmap? = null
        try {
            val spec = CityImageCrop.compute(decoded.width, decoded.height)
            scaled = if (decoded.width != spec.scaledWidth || decoded.height != spec.scaledHeight) {
                Bitmap.createScaledBitmap(decoded, spec.scaledWidth, spec.scaledHeight, true)
            } else {
                decoded
            }
            writeWebpAtomically(scaled, portraitDest)
            wide = Bitmap.createBitmap(scaled, spec.cropX, spec.cropY, spec.cropWidth, spec.cropHeight)
            writeWebpAtomically(wide, wideDest)
        } finally {
            if (wide != null && wide !== scaled && wide !== decoded) wide.recycle()
            if (scaled != null && scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }

    private fun writeWebpAtomically(bitmap: Bitmap, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            tmp.outputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, out)) {
                    "Nie udało się zapisać WebP: ${target.name}"
                }
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }
}
