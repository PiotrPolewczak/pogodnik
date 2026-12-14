package pl.pogodnik.widget

import pl.pogodnik.domain.repository.activeCity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pl.pogodnik.PogodnikApplication
import pl.pogodnik.R
import pl.pogodnik.domain.model.AppTheme
import pl.pogodnik.domain.widget.StudioAlign
import pl.pogodnik.domain.widget.StudioBlock
import pl.pogodnik.domain.widget.StudioConfig
import pl.pogodnik.domain.widget.StudioPalette
import pl.pogodnik.domain.widget.StudioTextSize
import pl.pogodnik.domain.widget.configOrStarter
import pl.pogodnik.ui.theme.PogodaTheme

/** Renderer Widget Studio v1: wiersze klocków → `RemoteViews` (tekst w natywnych widokach, bitmapy tylko dla ikon). */
object StudioRenderer {

    data class Colors(val background: Int, val text: Int, val secondary: Int, val dark: Boolean)

    fun colors(palette: StudioPalette, themeDark: Boolean): Colors = when (palette) {
        StudioPalette.DARK -> Colors(0xFF1C1C1E.toInt(), 0xFFFFFFFF.toInt(), 0xB3FFFFFF.toInt(), true)
        StudioPalette.LIGHT -> Colors(0xFFF5F7FA.toInt(), 0xFF1B1F24.toInt(), 0xB31B1F24.toInt(), false)
        StudioPalette.BLUE -> Colors(0xFF15365C.toInt(), 0xFFFFFFFF.toInt(), 0xCCDCEBFF.toInt(), true)
        StudioPalette.THEME -> if (themeDark) colors(StudioPalette.DARK, true) else colors(StudioPalette.LIGHT, false)
    }

    private fun textSp(size: StudioTextSize, emphasis: Boolean): Float = when (size) {
        StudioTextSize.SMALL -> if (emphasis) 16f else 12f
        StudioTextSize.MEDIUM -> if (emphasis) 22f else 14f
        StudioTextSize.LARGE -> if (emphasis) 40f else 18f
    }

    fun render(
        context: Context,
        config: StudioConfig,
        model: WidgetModel?,
        themeDark: Boolean,
        iconStyle: pl.pogodnik.domain.model.IconPackStyle,
        openApp: PendingIntent?,
        density: Float = context.resources.displayMetrics.density,
        backgroundStyle: String = pl.pogodnik.ui.background.BackgroundStyles.DEFAULT,
        cityId: String? = null,
        resolver: pl.pogodnik.data.backgrounds.BackgroundResolver? = null,
        preferFileProvider: Boolean = true,
    ): RemoteViews {
        val c = colors(config.palette, themeDark)
        val look = WidgetLook(c.dark, iconStyle, grayscale = false, weatherBackground = config.weatherBackground, backgroundStyle = backgroundStyle, cityId = cityId)
        val bitmaps = BitmapPool(look, density)
        val rv = RemoteViews(context.packageName, R.layout.widget_studio)
        rv.setInt(R.id.studio_bg, "setColorFilter", c.background)
        rv.setInt(R.id.studio_bg, "setImageAlpha", (config.backgroundAlpha.coerceIn(0f, 1f) * 255).toInt())
        openApp?.let { rv.setOnClickPendingIntent(R.id.widget_root, it) }
        rv.removeAllViews(R.id.studio_rows)
        if (model == null) {
            val row = RemoteViews(context.packageName, R.layout.widget_studio_row)
            row.addView(R.id.studio_row, text(context, context.getString(R.string.widget_no_data), c.text, 14f))
            rv.addView(R.id.studio_rows, row)
            return rv
        }
        if (config.weatherBackground) {
            rv.setViewVisibility(R.id.widget_bg, View.VISIBLE)
            rv.setViewVisibility(R.id.widget_scrim, View.VISIBLE)
            WidgetBackgroundBinder.bind(
                context = context,
                rv = rv,
                viewId = R.id.widget_bg,
                cityId = cityId,
                style = backgroundStyle,
                category = model.category,
                isDay = model.isDay,
                resolver = resolver,
                bitmaps = bitmaps,
                preferFileProvider = preferFileProvider,
            )
            rv.setImageViewResource(R.id.widget_scrim, WeatherWidgetRenderer.scrimFor(c.dark, model.isDay))
        }
        rv.setContentDescription(R.id.widget_root, model.contentDescription)
        config.rows.forEach { r ->
            val row = RemoteViews(context.packageName, R.layout.widget_studio_row)
            row.setInt(
                R.id.studio_row, "setGravity",
                Gravity.CENTER_VERTICAL or when (r.align) {
                    StudioAlign.START -> Gravity.START
                    StudioAlign.CENTER -> Gravity.CENTER_HORIZONTAL
                    StudioAlign.END -> Gravity.END
                },
            )
            r.blocks.forEach { block -> addBlock(context, row, block, r.size, config.showCaptions, model, c, look, bitmaps) }
            rv.addView(R.id.studio_rows, row)
        }
        return rv
    }

    /** Tekst klocka (bez Androida — testowany jednostkowo). `null` = brak danych dla klocka. */
    fun valueOf(block: StudioBlock, m: WidgetModel): String? = when (block) {
        StudioBlock.CITY -> m.cityName
        StudioBlock.TEMPERATURE -> m.temperature
        StudioBlock.CONDITION -> m.condition
        StudioBlock.MIN_MAX -> m.minMax.takeIf { it.isNotBlank() }
        StudioBlock.FEELS_LIKE -> m.feelsLike.removePrefix("odczuwalna ")
        StudioBlock.WIND -> m.wind
        StudioBlock.HUMIDITY -> m.humidity
        StudioBlock.PRESSURE -> m.pressure
        StudioBlock.AIR_QUALITY -> m.airQuality
        StudioBlock.WARNING -> m.warning
        StudioBlock.UPDATED -> m.updatedAt
        StudioBlock.CLOCK, StudioBlock.DATE, StudioBlock.ICON, StudioBlock.HOURS, StudioBlock.DAYS -> null
    }

    private fun addBlock(
        context: Context,
        row: RemoteViews,
        block: StudioBlock,
        size: StudioTextSize,
        captions: Boolean,
        m: WidgetModel,
        c: Colors,
        look: WidgetLook,
        bitmaps: BitmapPool,
    ) {
        val pkg = context.packageName
        when (block) {
            StudioBlock.CLOCK -> RemoteViews(pkg, R.layout.widget_studio_clock).also {
                it.setTextColor(R.id.studio_clock, c.text)
                it.setTextViewTextSize(R.id.studio_clock, TypedValue.COMPLEX_UNIT_SP, textSp(size, emphasis = true))
                row.addView(R.id.studio_row, it)
            }
            StudioBlock.DATE -> RemoteViews(pkg, R.layout.widget_studio_date).also {
                it.setTextColor(R.id.studio_date, c.secondary)
                it.setTextViewTextSize(R.id.studio_date, TypedValue.COMPLEX_UNIT_SP, textSp(size, emphasis = false))
                row.addView(R.id.studio_row, it)
            }
            StudioBlock.ICON -> RemoteViews(pkg, R.layout.widget_studio_icon).also {
                it.setImageViewBitmap(R.id.studio_icon, bitmaps.icon(m.category, m.isDay, if (size == StudioTextSize.LARGE) 56f else 40f))
                row.addView(R.id.studio_row, it)
            }
            StudioBlock.HOURS -> RemoteViews(pkg, R.layout.widget_studio_hours).also { strip ->
                m.hours.take(6).forEach { h ->
                    val cell = RemoteViews(pkg, R.layout.widget_hour_cell)
                    cell.setTextViewText(R.id.hour_label, h.label)
                    cell.setImageViewBitmap(R.id.hour_icon, bitmaps.icon(h.category, h.isDay, 28f))
                    cell.setTextViewText(R.id.hour_temp, h.temperature)
                    cell.setTextColor(R.id.hour_label, c.secondary)
                    cell.setTextColor(R.id.hour_temp, c.text)
                    strip.addView(R.id.studio_hours, cell)
                }
                row.addView(R.id.studio_row, strip)
            }
            StudioBlock.DAYS -> RemoteViews(pkg, R.layout.widget_studio_days).also { list ->
                m.days.take(5).forEach { d ->
                    val dayRow = RemoteViews(pkg, R.layout.widget_day_row)
                    dayRow.setTextViewText(R.id.day_label, d.label)
                    dayRow.setImageViewBitmap(R.id.day_icon, bitmaps.icon(d.category, true, 22f))
                    dayRow.setTextViewText(R.id.day_min, d.min)
                    dayRow.setTextViewText(R.id.day_max, d.max)
                    WeatherWidgetRenderer.bindBar(dayRow, d, look)
                    listOf(R.id.day_label, R.id.day_min, R.id.day_max).forEach { dayRow.setTextColor(it, c.text) }
                    list.addView(R.id.studio_days, dayRow)
                }
                row.addView(R.id.studio_row, list)
            }
            else -> {
                val value = valueOf(block, m) ?: return
                val emphasis = block == StudioBlock.TEMPERATURE
                val label = if (captions && block.caption != null) "${block.caption}: $value" else value
                val color = when (block) {
                    StudioBlock.WARNING -> 0xFFFF8A3D.toInt()
                    StudioBlock.UPDATED, StudioBlock.CITY -> c.secondary
                    else -> c.text
                }
                row.addView(R.id.studio_row, text(context, label, color, textSp(size, emphasis)))
            }
        }
    }

    private fun text(context: Context, value: String, color: Int, sp: Float) = RemoteViews(context.packageName, R.layout.widget_studio_text).apply {
        setTextViewText(R.id.studio_text, value)
        setTextColor(R.id.studio_text, color)
        setTextViewTextSize(R.id.studio_text, TypedValue.COMPLEX_UNIT_SP, sp)
    }

    /** Przerysowuje wszystkie instancje Studio (po odświeżeniu, zmianie konfiguracji). */
    suspend fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, StudioWidgetProvider::class.java))
        if (ids.isNotEmpty()) update(context, ids)
    }

    suspend fun update(context: Context, ids: IntArray) {
        val container = (context.applicationContext as? PogodnikApplication)?.container ?: return
        val settings = container.settingsRepository.settings.first()
        val city = container.cityRepository.activeCity()
        val model = city?.let { container.weatherRepository.getCached(it.id) }?.let { WidgetModelMapper.map(it, System.currentTimeMillis(), windUnit = settings.windUnit) }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val manager = AppWidgetManager.getInstance(context)
        ids.forEach { id ->
            val config = container.studioRepository.configOrStarter(id)
            manager.updateAppWidget(
                id,
                render(
                    context = context,
                    config = config,
                    model = model,
                    themeDark = pl.pogodnik.ui.theme.isDarkTheme(settings.theme),
                    iconStyle = settings.iconPackStyle,
                    openApp = open,
                    backgroundStyle = settings.backgroundStyle,
                    cityId = city?.let(pl.pogodnik.data.backgrounds.CityBackgroundStore::storageKey),
                    resolver = container.backgroundResolver,
                ),
            )
        }
    }

    /** Przypina nowy widżet z konfiguracją [configId] (launcher pyta o miejsce); powiązanie robi [StudioPinReceiver]. */
    fun requestPin(context: Context, configId: String): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) return false
        val callback = PendingIntent.getBroadcast(
            context, configId.hashCode(),
            Intent(context, StudioPinReceiver::class.java).putExtra(StudioPinReceiver.EXTRA_CONFIG_ID, configId),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return manager.requestPinAppWidget(ComponentName(context, StudioWidgetProvider::class.java), null, callback)
    }
}

class StudioWidgetProvider : AppWidgetProvider() {
    private val scope get() = StudioScope.scope

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        scope.launch {
            try {
                StudioRenderer.update(context, appWidgetIds)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val container = (context.applicationContext as? PogodnikApplication)?.container ?: return
        val pending = goAsync()
        scope.launch {
            try {
                appWidgetIds.forEach { container.studioRepository.unbind(it) }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Jeden zakres korutyn dla odbiorników Studio (review 🟡15 — wcześniej nowy na każdą instancję odbiornika). */
private object StudioScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

/** Wynik `requestPinAppWidget`: launcher podaje nowy `appWidgetId` — wiążemy go z konfiguracją. */
class StudioPinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val configId = intent.getStringExtra(EXTRA_CONFIG_ID) ?: return
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val container = (context.applicationContext as? PogodnikApplication)?.container ?: return
        val pending = goAsync()
        StudioScope.scope.launch {
            try {
                container.studioRepository.bind(id, configId)
                StudioRenderer.update(context, intArrayOf(id))
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_CONFIG_ID = "pl.pogodnik.STUDIO_CONFIG_ID"
    }
}

/** Ekran konfiguracji przy dodawaniu widżetu Studio z launchera: wybór zapisanej konfiguracji (lub startowej). */
class StudioConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        val container = (application as? PogodnikApplication)?.container
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID || container == null) {
            finish()
            return
        }
        fun choose(config: StudioConfig) {
            lifecycleScope.launch {
                container.studioRepository.save(config)
                container.studioRepository.bind(widgetId, config.id)
                StudioRenderer.update(this@StudioConfigureActivity, intArrayOf(widgetId))
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                finish()
            }
        }
        setContent {
            val theme by container.settingsRepository.settings.collectAsState(pl.pogodnik.domain.model.AppSettings())
            PogodaTheme(theme.theme) {
                val configs by container.studioRepository.configs.collectAsState(emptyList())
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.padding(24.dp)) {
                        Text("Wybierz wygląd widżetu", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Nowe układy tworzysz w aplikacji: Ustawienia › Widget Studio.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        (configs.ifEmpty { listOf(StudioConfig.starter("starter", "Startowy")) }).forEach { config ->
                            Text(
                                config.name,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.fillMaxWidth().clickable { choose(config) }.padding(vertical = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
