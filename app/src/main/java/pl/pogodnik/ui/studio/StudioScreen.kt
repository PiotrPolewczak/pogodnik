package pl.pogodnik.ui.studio

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.pogodnik.domain.model.IconPackStyle
import pl.pogodnik.domain.widget.StudioAlign
import pl.pogodnik.domain.widget.StudioBlock
import pl.pogodnik.domain.widget.StudioConfig
import pl.pogodnik.domain.widget.StudioEdits
import pl.pogodnik.domain.widget.StudioPalette
import pl.pogodnik.domain.widget.StudioRepository
import pl.pogodnik.domain.widget.StudioTextSize
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.home.WeatherCard
import pl.pogodnik.widget.StudioRenderer
import pl.pogodnik.widget.WidgetModel

/** Proporcje podglądu: typowe miejsca widżetu na Foldzie 6 (dp). */
enum class PreviewAspect(val label: String, val widthDp: Int, val heightDp: Int) {
    COVER("Ekran zewnętrzny", 300, 140),
    MAIN("Ekran główny", 420, 190),
    LOCK("Pasek", 320, 96),
}

class StudioViewModel(private val repo: StudioRepository, private val onChanged: suspend () -> Unit) : ViewModel() {
    val configs: StateFlow<List<StudioConfig>> = repo.configs.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _draft = MutableStateFlow<StudioConfig?>(null)
    val draft: StateFlow<StudioConfig?> = _draft
    private var original: StudioConfig? = null

    val isDirty: Boolean get() = _draft.value != null && _draft.value != original

    fun new() = open(StudioConfig.starter("studio-" + System.currentTimeMillis(), "Widżet ${configs.value.size + 1}"), isNew = true)

    fun open(config: StudioConfig, isNew: Boolean = false) {
        original = if (isNew) null else config
        _draft.value = config
    }

    fun edit(transform: (StudioConfig) -> StudioConfig) = _draft.update { it?.let(transform) }

    fun save() {
        val d = _draft.value ?: return
        viewModelScope.launch {
            repo.save(d)
            original = d
            onChanged()
        }
    }

    fun close() {
        _draft.value = null
        original = null
    }

    fun delete(config: StudioConfig) {
        viewModelScope.launch {
            repo.delete(config.id)
            onChanged()
        }
    }
}

/** Widget Studio v1 (zad. 7.1). */
@Composable
fun StudioScreen(
    vm: StudioViewModel,
    configs: List<StudioConfig>,
    draft: StudioConfig?,
    previewModel: WidgetModel?,
    iconStyle: IconPackStyle,
    onPin: (StudioConfig) -> Boolean,
    backgroundStyle: String = pl.pogodnik.ui.background.BackgroundStyles.DEFAULT,
    cityId: String? = null,
    backgroundResolver: pl.pogodnik.data.backgrounds.BackgroundResolver? = null,
    onBack: () -> Unit,
) {
    var askDiscard by remember { mutableStateOf(false) }
    var pinMessage by remember { mutableStateOf<String?>(null) }
    val leave = { if (draft != null && vm.isDirty) askDiscard = true else if (draft != null) vm.close() else onBack() }
    BackHandler(onBack = leave)

    ScreenScaffold(title = if (draft == null) "Widget Studio" else "Edycja: ${draft.name}", onBack = leave) {
        if (draft == null) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text(
                        "Zbuduj własny widżet z wierszy klocków. Dodasz go z listy widżetów launchera („Pogoda — Widget Studio”) albo przyciskiem „Przypnij”.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                configs.forEach { c ->
                    item(key = c.id) {
                        WeatherCard(c.name) {
                            Text("${c.rows.size} wiersze · ${c.palette.label}", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { vm.open(c) }) { Text("Edytuj") }
                                OutlinedButton(onClick = { pinMessage = if (onPin(c)) "Wybierz miejsce na ekranie głównym." else "Launcher nie obsługuje przypinania — dodaj widżet z listy widżetów." }) { Text("Przypnij") }
                                TextButton(onClick = { vm.delete(c) }) { Text("Usuń") }
                            }
                        }
                    }
                }
                item { Button(onClick = vm::new, modifier = Modifier.fillMaxWidth()) { Text("Nowy widżet") } }
                pinMessage?.let { m -> item { Text(m, style = MaterialTheme.typography.bodySmall) } }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth >= 600.dp) {
                    Row(Modifier.fillMaxSize()) {
                        LazyColumn(Modifier.weight(0.5f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            editor(draft, vm)
                        }
                        Column(Modifier.weight(0.5f).padding(16.dp)) { Preview(draft, previewModel, iconStyle, backgroundStyle, cityId, backgroundResolver) }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item { Preview(draft, previewModel, iconStyle, backgroundStyle, cityId, backgroundResolver) }
                        editor(draft, vm)
                    }
                }
            }
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text("Niezapisane zmiany") },
            text = { Text("Zapisać zmiany w widżecie przed wyjściem?") },
            confirmButton = { TextButton(onClick = { vm.save(); vm.close(); askDiscard = false }) { Text("Zapisz") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { askDiscard = false }) { Text("Anuluj") }
                    TextButton(onClick = { vm.close(); askDiscard = false }) { Text("Odrzuć") }
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.editor(d: StudioConfig, vm: StudioViewModel) {
    item(key = "name") {
        OutlinedTextField(d.name, { v -> vm.edit { it.copy(name = v.take(30)) } }, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    d.rows.forEachIndexed { i, row ->
        item(key = "row$i") {
            WeatherCard("Wiersz ${i + 1}") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.blocks.forEach { b ->
                        InputChip(selected = false, onClick = { vm.edit { StudioEdits.removeBlock(it, i, b) } }, label = { Text("${b.label}  ✕") })
                    }
                }
                Chips {
                    listOf(StudioAlign.START to "Do lewej", StudioAlign.CENTER to "Środek", StudioAlign.END to "Do prawej").forEach { (a, l) ->
                        FilterChip(row.align == a, { vm.edit { StudioEdits.updateRow(it, i) { r -> r.copy(align = a) } } }, { Text(l) })
                    }
                }
                Chips {
                    listOf(StudioTextSize.SMALL to "Mały", StudioTextSize.MEDIUM to "Średni", StudioTextSize.LARGE to "Duży").forEach { (s, l) ->
                        FilterChip(row.size == s, { vm.edit { StudioEdits.updateRow(it, i) { r -> r.copy(size = s) } } }, { Text(l) })
                    }
                }
                Text("Dodaj klocek:", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudioBlock.entries.filter { it !in row.blocks }.forEach { b ->
                        AssistChip(onClick = { vm.edit { StudioEdits.addBlock(it, i, b) } }, label = { Text("+ ${b.label}") })
                    }
                }
                Row {
                    TextButton(enabled = i > 0, onClick = { vm.edit { StudioEdits.moveRow(it, i, -1) } }) { Text("W górę") }
                    TextButton(enabled = i < d.rows.lastIndex, onClick = { vm.edit { StudioEdits.moveRow(it, i, 1) } }) { Text("W dół") }
                    TextButton(onClick = { vm.edit { StudioEdits.removeRow(it, i) } }) { Text("Usuń wiersz") }
                }
            }
        }
    }
    item(key = "addRow") {
        OutlinedButton(enabled = d.rows.size < StudioEdits.MAX_ROWS, onClick = { vm.edit(StudioEdits::addRow) }, modifier = Modifier.fillMaxWidth()) {
            Text("Dodaj wiersz")
        }
    }
    item(key = "look") {
        WeatherCard("Wygląd") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Podpisy (np. „Wiatr: 11 km/h”)", Modifier.weight(1f))
                Switch(d.showCaptions, { v -> vm.edit { it.copy(showCaptions = v) } })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tło pogodowe", Modifier.weight(1f))
                Switch(d.weatherBackground, { v -> vm.edit { it.copy(weatherBackground = v) } })
            }
            Text("Krycie tła: ${(d.backgroundAlpha * 100).toInt()}%")
            Slider(d.backgroundAlpha, { v -> vm.edit { it.copy(backgroundAlpha = v) } }, valueRange = 0f..1f, steps = 9)
            Chips { StudioPalette.entries.forEach { p -> FilterChip(d.palette == p, { vm.edit { it.copy(palette = p) } }, { Text(p.label) }) } }
        }
    }
    item(key = "save") {
        Button(onClick = vm::save, modifier = Modifier.fillMaxWidth()) { Text("Zapisz") }
    }
}

/** Podgląd na żywo: te same `RemoteViews` co na ekranie, w wybranej proporcji. */
@Composable
private fun Preview(
    d: StudioConfig,
    model: WidgetModel?,
    iconStyle: IconPackStyle,
    backgroundStyle: String,
    cityId: String?,
    backgroundResolver: pl.pogodnik.data.backgrounds.BackgroundResolver?,
) {
    var aspect by remember { mutableStateOf(PreviewAspect.MAIN) }
    val themeDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val density = LocalDensity.current.density
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chips { PreviewAspect.entries.forEach { a -> FilterChip(aspect == a, { aspect = a }, { Text(a.label) }) } }
        Box(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = Modifier.size(aspect.widthDp.dp, aspect.heightDp.dp),
                factory = { ctx -> FrameLayout(ctx) },
                update = { frame ->
                    frame.removeAllViews()
                    val rv = StudioRenderer.render(
                        context = frame.context,
                        config = d,
                        model = model,
                        themeDark = themeDark,
                        iconStyle = iconStyle,
                        openApp = null,
                        density = density,
                        backgroundStyle = backgroundStyle,
                        cityId = cityId,
                        resolver = backgroundResolver,
                        preferFileProvider = false,
                    )
                    frame.addView(rv.apply(frame.context, frame), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                },
            )
        }
        Text(
            "Podgląd ${aspect.widthDp}×${aspect.heightDp} dp. Rzeczywisty rozmiar zależy od launchera.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Chips(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
