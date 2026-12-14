package pl.pogodnik.widget

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import java.io.File
import pl.pogodnik.R
import pl.pogodnik.data.backgrounds.BackgroundResolver
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.ui.theme.WeatherPalette
import pl.pogodnik.ui.theme.weatherPalette

enum class WidgetKind { SMALL, WIDE, MEDIUM, LARGE }

/** Wariant układu dla danego minimalnego rozmiaru (dp) w mapie `RemoteViews(Map<SizeF, RemoteViews>)`. */
data class WidgetVariant(val widthDp: Float, val heightDp: Float, val hours: Int, val days: Int, val detailed: Boolean)

data class WidgetLook(
    val dark: Boolean,
    val iconStyle: IconPackStyle,
    val grayscale: Boolean,
    /** Tło pogodowe pod kartą (Średni/Duży) — ten sam przełącznik co w aplikacji. */
    val weatherBackground: Boolean = false,
    val backgroundStyle: String = pl.pogodnik.ui.background.BackgroundStyles.DEFAULT,
    val cityId: String? = null,
) {
    val palette: WeatherPalette = weatherPalette(dark, grayscale)
    val text: Int = if (dark) 0xFFFFFFFF.toInt() else 0xFF1B1F24.toInt()
    val secondaryText: Int = if (dark) 0xB3FFFFFF.toInt() else 0xB31B1F24.toInt()
    val iconMono: Color = Color(text)
    val background: Int = if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light
}

data class WidgetIntents(val open: PendingIntent?, val refresh: PendingIntent?, val nextCity: PendingIntent?)

object WeatherWidgetRenderer {

    fun variants(kind: WidgetKind): List<WidgetVariant> = when (kind) {
        WidgetKind.SMALL -> listOf(
            WidgetVariant(50f, 50f, hours = 0, days = 0, detailed = false),
            // 1×1 na rozłożonym Foldzie (One UI) to ok. 73×96 dp — większa ikona i temperatura niż w najmniejszym wariancie.
            WidgetVariant(70f, 80f, hours = 0, days = 0, detailed = false),
            WidgetVariant(110f, 110f, hours = 0, days = 0, detailed = true),
        )
        WidgetKind.WIDE -> listOf(
            WidgetVariant(110f, 40f, hours = 0, days = 0, detailed = false),
            WidgetVariant(220f, 40f, hours = 0, days = 0, detailed = true),
            WidgetVariant(300f, 40f, hours = hoursFor(300f - 200f), days = 0, detailed = true),
            WidgetVariant(400f, 40f, hours = hoursFor(400f - 200f), days = 0, detailed = true),
        )
        // Pełna karta (zegar, ikona, godziny, stopka) potrzebuje ~215 dp wysokości (4×2 na rozłożonym Foldzie ≈ 235 dp).
        // Niższy kafelek (4×1, ekran zewnętrzny) dostaje układ paska z godzinami — nic nie jest ucinane.
        WidgetKind.MEDIUM -> listOf(180f, 250f, 320f, 420f, 560f).flatMap { w ->
            listOf(
                WidgetVariant(w, 50f, hours = hoursFor(w - 200f), days = 0, detailed = false),
                WidgetVariant(w, 220f, hours = hoursFor(w), days = 0, detailed = true),
            )
        }
        // Maks. 16 wariantów (limit `RemoteViews`). Pomiar na Foldzie 6: karta 6×4 na ekranie głównym = 681×471 dp.
        WidgetKind.LARGE -> listOf(250f, 340f, 460f, 620f).flatMap { w ->
            listOf(250f, 290f, 340f, 400f).map { h -> WidgetVariant(w, h, hours = hoursFor(w), days = daysFor(h), detailed = true) }
        }
    }

    /**
     * Ile wierszy dni (min. 22 dp) zmieści się pod blokiem z zegarem i paskiem godzin (~212 dp razem
     * z marginesami i stopką). Wiersze mają wagę 1, więc nadmiar wysokości rozkłada się równo między nie.
     */
    fun daysFor(heightDp: Float): Int = ((heightDp - 212f) / 22f).toInt().coerceIn(0, MAX_DAYS)

    const val MAX_DAYS = 7

    /** Ile komórek godzinowych (~50 dp każda) mieści się w szerokości widżetu. */
    fun hoursFor(widthDp: Float): Int = ((widthDp - 28f) / 50f).toInt().coerceIn(2, 8)

    fun build(
        context: Context,
        kind: WidgetKind,
        model: WidgetModel?,
        look: WidgetLook,
        intents: WidgetIntents,
        density: Float = context.resources.displayMetrics.density,
        resolver: BackgroundResolver? = null,
        preferFileProvider: Boolean = true,
        uriProvider: (Context, File) -> android.net.Uri? = WidgetBackgroundBinder::fileProviderUri,
    ): RemoteViews {
        val bitmaps = BitmapPool(look, density)
        val views = variants(kind).associate { v ->
            SizeF(v.widthDp, v.heightDp) to single(context, kind, model, look, v, intents, bitmaps, resolver, preferFileProvider, uriProvider)
        }
        return RemoteViews(views)
    }

    /** Pojedynczy wariant (np. dla podglądu lub testów zrzutowych). */
    internal fun single(
        context: Context,
        kind: WidgetKind,
        model: WidgetModel?,
        look: WidgetLook,
        variant: WidgetVariant,
        intents: WidgetIntents,
        bitmaps: BitmapPool = BitmapPool(look, context.resources.displayMetrics.density),
        resolver: BackgroundResolver? = null,
        preferFileProvider: Boolean = true,
        uriProvider: (Context, File) -> android.net.Uri? = WidgetBackgroundBinder::fileProviderUri,
    ): RemoteViews {
        val asStrip = kind == WidgetKind.MEDIUM && !variant.detailed
        val layout = when {
            kind == WidgetKind.SMALL -> R.layout.widget_small
            kind == WidgetKind.WIDE || asStrip -> R.layout.widget_wide
            else -> R.layout.widget_card
        }
        val rv = RemoteViews(context.packageName, layout)
        rv.setInt(R.id.widget_root, "setBackgroundResource", look.background)
        intents.open?.let { rv.setOnClickPendingIntent(R.id.widget_root, it) }
        if (model == null) {
            bindEmpty(context, rv, if (asStrip) WidgetKind.WIDE else kind, look)
            return rv
        }
        rv.setContentDescription(R.id.widget_root, model.contentDescription)
        when (kind) {
            WidgetKind.SMALL -> bindSmall(rv, model, look, variant, bitmaps)
            WidgetKind.WIDE -> bindWide(context, rv, model, look, variant, bitmaps)
            WidgetKind.MEDIUM, WidgetKind.LARGE -> if (asStrip) {
                bindWide(context, rv, model, look, variant.copy(detailed = true), bitmaps)
            } else bindCard(context, rv, kind, model, look, variant, intents, bitmaps, resolver, preferFileProvider, uriProvider)
        }
        return rv
    }

    private fun bindEmpty(context: Context, rv: RemoteViews, kind: WidgetKind, look: WidgetLook) {
        val textId = when (kind) {
            WidgetKind.SMALL, WidgetKind.WIDE -> R.id.condition
            else -> R.id.now_line
        }
        rv.setTextViewText(textId, context.getString(R.string.widget_no_data))
        rv.setTextColor(textId, look.text)
        if (kind == WidgetKind.MEDIUM || kind == WidgetKind.LARGE) {
            listOf(R.id.divider_hours, R.id.divider_days, R.id.days, R.id.hours, R.id.action_next_city, R.id.action_refresh)
                .forEach { rv.setViewVisibility(it, View.GONE) }
            listOf(R.id.clock, R.id.date).forEach { rv.setTextColor(it, look.text) }
        }
    }

    private fun bindSmall(rv: RemoteViews, m: WidgetModel, look: WidgetLook, v: WidgetVariant, b: BitmapPool) {
        rv.setImageViewBitmap(R.id.icon, b.icon(m.category, m.isDay, 44f))
        if (!v.detailed) {
            // 1×1: mniejsza ikona, żeby zmieściła się temperatura — najważniejsza informacja.
            // Najmniejszy kafelek (~44 dp wnętrza) — 22 dp / 17 sp; typowy 1×1 One UI (~73×96 dp) — 36 dp / 26 sp.
            val roomy = v.widthDp >= 70f
            val icon = if (roomy) 36f else 22f
            rv.setViewLayoutWidth(R.id.icon, icon, android.util.TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.icon, icon, android.util.TypedValue.COMPLEX_UNIT_DIP)
            rv.setTextViewTextSize(R.id.temperature, android.util.TypedValue.COMPLEX_UNIT_SP, if (roomy) 26f else 17f)
        }
        rv.setTextViewText(R.id.temperature, m.temperature)
        rv.setTextViewText(R.id.condition, m.condition)
        rv.setTextViewText(R.id.min_max, m.minMax)
        rv.setTextViewText(R.id.city, m.cityName)
        listOf(R.id.temperature, R.id.condition).forEach { rv.setTextColor(it, look.text) }
        listOf(R.id.min_max, R.id.city).forEach { rv.setTextColor(it, look.secondaryText) }
        val detail = if (v.detailed) View.VISIBLE else View.GONE
        listOf(R.id.condition, R.id.min_max, R.id.city).forEach { rv.setViewVisibility(it, detail) }
    }

    private fun bindWide(context: Context, rv: RemoteViews, m: WidgetModel, look: WidgetLook, v: WidgetVariant, b: BitmapPool) {
        rv.setImageViewBitmap(R.id.icon, b.icon(m.category, m.isDay, 40f))
        rv.setTextViewText(R.id.temperature, m.temperature)
        rv.setTextViewText(R.id.condition, m.condition)
        rv.setTextViewText(R.id.city, listOf(m.cityName, m.minMax).filter { it.isNotBlank() }.joinToString(" · "))
        rv.setTextColor(R.id.temperature, look.text)
        rv.setTextColor(R.id.condition, look.text)
        rv.setTextColor(R.id.city, look.secondaryText)
        rv.setViewVisibility(R.id.text_block, if (v.detailed) View.VISIBLE else View.GONE)
        bindHours(context, rv, m, look, v.hours, b, compact = true)
    }

    private fun bindCard(
        context: Context,
        rv: RemoteViews,
        kind: WidgetKind,
        m: WidgetModel,
        look: WidgetLook,
        v: WidgetVariant,
        intents: WidgetIntents,
        b: BitmapPool,
        resolver: BackgroundResolver?,
        preferFileProvider: Boolean,
        uriProvider: (Context, File) -> android.net.Uri?,
    ) {
        intents.refresh?.let { rv.setOnClickPendingIntent(R.id.action_refresh, it) }
        intents.nextCity?.let { rv.setOnClickPendingIntent(R.id.action_next_city, it) }

        if (look.weatherBackground) {
            rv.setViewVisibility(R.id.widget_bg, View.VISIBLE)
            rv.setViewVisibility(R.id.widget_scrim, View.VISIBLE)
            WidgetBackgroundBinder.bind(
                context = context,
                rv = rv,
                viewId = R.id.widget_bg,
                cityId = look.cityId,
                style = look.backgroundStyle,
                category = m.category,
                isDay = m.isDay,
                resolver = resolver,
                bitmaps = b,
                preferFileProvider = preferFileProvider,
                uriProvider = uriProvider,
            )
            rv.setImageViewResource(R.id.widget_scrim, scrimFor(look.dark, m.isDay))
        }
        rv.setImageViewBitmap(R.id.icon, b.icon(m.category, m.isDay, 64f))
        rv.setTextViewText(R.id.big_temp, m.temperature)
        rv.setTextViewText(R.id.now_line, "${m.condition.replaceFirstChar { it.uppercase() }} · ${m.feelsLike}")
        // Ostrzeżenie IMGW zastępuje datę pod zegarem (oszczędza wiersz).
        rv.setViewVisibility(R.id.warning, if (m.warning != null) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.date, if (m.warning != null) View.GONE else View.VISIBLE)
        m.warning?.let { rv.setTextViewText(R.id.warning, it) }
        val updated = context.getString(if (m.isStale) R.string.widget_stale else R.string.widget_updated, m.updatedAt)
        rv.setTextViewText(R.id.footer, "${m.cityName} · $updated")
        rv.setViewVisibility(R.id.action_next_city, if (kind == WidgetKind.LARGE) View.VISIBLE else View.GONE)

        listOf(R.id.action_refresh, R.id.action_next_city, R.id.big_temp, R.id.clock)
            .forEach { rv.setTextColor(it, look.text) }
        listOf(R.id.now_line, R.id.date).forEach { rv.setTextColor(it, look.secondaryText) }
        rv.setTextColor(R.id.footer, look.secondaryText)

        bindHours(context, rv, m, look, v.hours, b, compact = false)
        rv.setViewVisibility(R.id.divider_days, if (v.days > 0) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.days, if (v.days > 0) View.VISIBLE else View.GONE)
        rv.removeAllViews(R.id.days)
        m.days.take(v.days).forEach { d ->
            val row = RemoteViews(context.packageName, R.layout.widget_day_row)
            row.setTextViewText(R.id.day_label, d.label)
            row.setImageViewBitmap(R.id.day_icon, b.icon(d.category, true, 22f))
            row.setTextViewText(R.id.day_min, d.min)
            row.setTextViewText(R.id.day_max, d.max)
            bindBar(row, d, look)
            row.setContentDescription(R.id.day_root, d.description)
            listOf(R.id.day_label, R.id.day_min, R.id.day_max).forEach { row.setTextColor(it, look.text) }
            rv.addView(R.id.days, row)
        }
    }

    /** Warstwa kontrastu pod tekstem: jasna w jasnym motywie, w ciemnym mocniejsza dla jaśniejszych obrazów dziennych. */
    internal fun scrimFor(dark: Boolean, isDay: Boolean): Int = when {
        !dark -> R.drawable.widget_scrim_light
        isDay -> R.drawable.widget_scrim_dark_day
        else -> R.drawable.widget_scrim_dark
    }

    internal fun bindBar(row: RemoteViews, d: DayRow, look: WidgetLook) {
        val w = BarWeights.of(d.startFraction, d.endFraction, d.markerFraction)
        row.setInt(R.id.bar_track, "setBackgroundResource",
            if (look.dark) R.drawable.widget_bar_track_dark else R.drawable.widget_bar_track_light)
        row.setFloat(R.id.bar_fill_outer, "setWeightSum", w.fillOuter)
        row.setFloat(R.id.bar_fill_inner, "setWeightSum", w.fillInner)
        if (w.marker != null) {
            row.setViewVisibility(R.id.bar_marker_outer, View.VISIBLE)
            row.setFloat(R.id.bar_marker_outer, "setWeightSum", w.marker)
            row.setImageViewResource(R.id.bar_marker,
                if (look.dark) R.drawable.widget_bar_marker_dark else R.drawable.widget_bar_marker_light)
        }
    }

    private fun bindHours(
        context: Context,
        rv: RemoteViews,
        m: WidgetModel,
        look: WidgetLook,
        count: Int,
        b: BitmapPool,
        compact: Boolean,
    ) {
        rv.removeAllViews(R.id.hours)
        rv.setViewVisibility(R.id.hours, if (count > 0) View.VISIBLE else View.GONE)
        if (count > 0) rv.setViewVisibility(R.id.divider_hours, View.VISIBLE)
        m.hours.take(count).forEach { h ->
            val cell = RemoteViews(context.packageName, if (compact) R.layout.widget_hour_cell_compact else R.layout.widget_hour_cell)
            cell.setTextViewText(R.id.hour_label, h.label)
            cell.setImageViewBitmap(R.id.hour_icon, b.icon(h.category, h.isDay, if (compact) 18f else 28f))
            cell.setTextViewText(R.id.hour_temp, h.temperature)
            cell.setTextColor(R.id.hour_label, look.secondaryText)
            cell.setTextColor(R.id.hour_temp, look.text)
            rv.addView(R.id.hours, cell)
        }
    }
}

/**
 * Każda bitmapa powstaje raz na aktualizację i jest współdzielona przez wszystkie warianty rozmiaru —
 * `RemoteViews` deduplikuje identyczne obiekty `Bitmap`, więc paczka Bindera pozostaje mała.
 */
class BitmapPool(private val look: WidgetLook, private val density: Float) {
    private val cache = LinkedHashMap<String, Bitmap>()

    val all: Collection<Bitmap> get() = cache.values

    fun icon(category: WeatherIconCategory, isDay: Boolean, sizeDp: Float): Bitmap {
        val px = (sizeDp * density).toInt().coerceAtMost(WidgetBitmaps.MAX_ICON_PX)
        return cache.getOrPut("i:$category:$isDay:$px") {
            WidgetBitmaps.icon(category, isDay, look.iconStyle, look.palette, look.iconMono, px)
        }
    }

    fun background(file: File): Bitmap? {
        val key = "bg:${file.absolutePath}:${file.lastModified()}"
        cache[key]?.let { return it }
        val decoded = WidgetBitmaps.background(file) ?: return null
        cache[key] = decoded
        return decoded
    }
}

/**
 * Sumy wag dla natywnego paska zakresu (`widget_day_row.xml`). Dziecko o wadze 1 w `LinearLayout`
 * z `weightSum = S` zajmuje 1/S wolnej szerokości, więc:
 * - zewnętrzny kontener wypełnienia: 1/max → szerokość = max,
 * - wewnętrzny (wyrównany do końca): max/(max−min) → wypełnienie od min do max,
 * - znacznik: 1/f → odstęp = f × (szerokość − średnica znacznika).
 */
data class BarWeights(val fillOuter: Float, val fillInner: Float, val marker: Float?) {
    companion object {
        private const val MIN_FRACTION = 0.001f
        /** Najkrótsze wypełnienie (ułamek szerokości), aby dzień o stałej temperaturze był widoczny. */
        private const val MIN_FILL = 0.04f

        fun of(start: Float, end: Float, marker: Float?): BarWeights {
            var s = start.coerceIn(0f, 1f)
            var e = end.coerceIn(0f, 1f).coerceAtLeast(s)
            if (e - s < MIN_FILL) {
                e = (s + MIN_FILL).coerceAtMost(1f)
                s = (e - MIN_FILL).coerceAtLeast(0f)
            }
            return BarWeights(
                fillOuter = 1f / e,
                fillInner = e / (e - s),
                marker = marker?.let { 1f / it.coerceIn(MIN_FRACTION, 1f) },
            )
        }
    }
}
