package pl.pogodnik.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import pl.pogodnik.ui.background.LocalCardAlpha
import pl.pogodnik.ui.background.WeatherBackdrop
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import java.time.Instant
import pl.pogodnik.R
import pl.pogodnik.domain.model.CardHeight
import pl.pogodnik.domain.model.CardLayout
import pl.pogodnik.domain.model.HomeCard
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.ui.format.WeatherFormat

/** Akcje ekranu głównego (oddzielone od ViewModelu, aby ekran był bezstanowy i testowalny zrzutami). */
data class HomeActions(
    val onRefresh: () -> Unit = {},
    val onSelectCity: (String) -> Unit = {},
    val onToggleDay: (String) -> Unit = {},
    val onOpenCities: () -> Unit = {},
    val onOpenMap: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onOpenRoute: () -> Unit = {},
    val onEditCards: (Boolean) -> Unit = {},
    val onReorderCards: (List<HomeCard>) -> Unit = {},
    /** (kafelek, ±szerokość, ±wysokość, liczba kolumn) */
    val onResizeCard: (HomeCard, Int, Int, Int) -> Unit = { _, _, _, _ -> },
    val onSetCardHidden: (HomeCard, Boolean) -> Unit = { _, _ -> },
    val onResetCards: () -> Unit = {},
)

enum class HomeLayout { SINGLE_COLUMN, TWO_PANE_MEDIUM, TWO_PANE_EXPANDED }

/** Fold 6: ekran zewnętrzny ~360 dp → 1 kolumna; rozłożony (pion ~700 dp / poziom ~820 dp) → 2 kolumny kafelków. */
fun homeLayoutFor(widthDp: Int): HomeLayout = when {
    widthDp < 600 -> HomeLayout.SINGLE_COLUMN
    widthDp < 800 -> HomeLayout.TWO_PANE_MEDIUM
    else -> HomeLayout.TWO_PANE_EXPANDED
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    nowEpochMillis: Long = System.currentTimeMillis(),
    backgroundResolver: pl.pogodnik.data.backgrounds.BackgroundResolver? = null,
) {
    val snapshot = state.snapshot
    val showBackground = state.settings.weatherBackground && snapshot != null
    Box(modifier.fillMaxSize()) {
        WeatherBackdrop(
            category = if (showBackground) snapshot.current.weatherCode.category else null,
            isDay = snapshot?.current?.isDay ?: true,
            style = state.settings.backgroundStyle,
            cityId = state.activeCity?.let(pl.pogodnik.data.backgrounds.CityBackgroundStore::storageKey),
            resolver = backgroundResolver,
            revision = state.backgroundRevision,
            bottomReserved = if (state.editing) 0.dp else 48.dp,
        )
        CompositionLocalProvider(LocalCardAlpha provides if (showBackground) CARD_ALPHA_OVER_BACKGROUND else 1f) {
            HomeContent(state, actions, nowEpochMillis)
        }
    }
}

/** Kafelki nad tłem pogodowym: lekko przezroczyste, żeby ilustracja była widoczna, a tekst czytelny. */
private const val CARD_ALPHA_OVER_BACKGROUND = 0.84f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(state: HomeUiState, actions: HomeActions, nowEpochMillis: Long) {
    Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val columns = Dashboard.columnsFor(maxWidth.value.toInt())
            Column(Modifier.fillMaxSize()) {
                if (state.editing) {
                    EditHeader(actions, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                } else {
                    HomeHeader(state, actions, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                PullToRefreshBox(
                    isRefreshing = state.isRefreshing,
                    onRefresh = actions.onRefresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    HomeGrid(state, actions, nowEpochMillis, columns)
                }
                if (!state.editing) BottomActions(actions, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Siatka kafelków („masonry”): 1 kolumna na ekranie zewnętrznym, 2 na rozłożonym Foldzie.
 * Kafelek szeroki zajmuje cały wiersz. W trybie edycji kafelki można przeciągać i zmieniać ich rozmiar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeGrid(state: HomeUiState, actions: HomeActions, nowEpochMillis: Long, columns: Int) {
    val settings = state.settings
    val snapshot = state.snapshot
    val gridState = rememberLazyStaggeredGridState()
    val visible = WeatherFormat.visibleCards(settings.cardOrder, settings.hiddenCards)
    // Kolejność lokalna podczas przeciągania; zapis do ustawień dopiero po upuszczeniu.
    var order by remember(visible) { mutableStateOf(visible) }
    val drag = remember(gridState) { CardDragState(gridState) }
    LaunchedEffect(drag.draggingKey) {
        // Autoprzewijanie, gdy przeciągany kafelek dotyka górnej lub dolnej krawędzi.
        while (drag.draggingKey != null) {
            val speed = drag.autoScrollSpeed()
            if (speed != 0f) {
                gridState.scrollBy(speed)
                drag.retarget { from, to -> order = Dashboard.move(order, from, to) }
            }
            withFrameNanos { }
        }
    }
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier.fillMaxSize().testTag(if (columns == 1) "home_single_column" else "home_grid"),
        contentPadding = PaddingValues(16.dp),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (snapshot == null) {
            item(key = "empty", span = StaggeredGridItemSpan.FullLine) { EmptyState(state) }
            return@LazyVerticalStaggeredGrid
        }
        val today = Instant.ofEpochMilli(nowEpochMillis).atZone(WeatherFormat.ZONE).toLocalDate()
        val nowSeconds = nowEpochMillis / 1000
        if (snapshot.warnings.isNotEmpty()) {
            item(key = "warnings", span = StaggeredGridItemSpan.FullLine) { WarningsBanner(snapshot.warnings) }
        }
        items(
            order,
            key = { it.name },
            span = { if (columns > 1 && Dashboard.layoutOf(settings, it).wide) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
        ) { card ->
            val layout = Dashboard.layoutOf(settings, card)
            val dragged = drag.draggingKey == card.name
            EditableTile(
                card = card,
                editing = state.editing,
                dragged = dragged,
                dragOffset = { if (dragged) drag.offset() else Offset.Zero },
                modifier = if (dragged) Modifier.zIndex(1f) else Modifier.animateItem(),
                onLongPress = { actions.onEditCards(true) },
                onDragStart = { drag.start(card.name) },
                onDrag = { delta -> drag.drag(delta) { from, to -> order = Dashboard.move(order, from, to) } },
                onDragEnd = {
                    drag.end()
                    actions.onReorderCards(order)
                },
                onResize = { dw, dh -> actions.onResizeCard(card, dw, dh, columns) },
                onHide = { actions.onSetCardHidden(card, true) },
                onShift = { delta -> actions.onReorderCards(Dashboard.shift(order, card, delta)) },
                layout = layout,
                columns = columns,
            ) {
                when (card) {
                    HomeCard.CURRENT -> CurrentConditionsCard(snapshot, today, compact = layout.height == CardHeight.COMPACT)
                    HomeCard.CHART -> ChartCard(
                        snapshot.hourly, nowSeconds, settings.chartStepHours, settings.chartStyle,
                        chartHeight = when (layout.height) {
                            CardHeight.COMPACT -> 110.dp
                            CardHeight.NORMAL -> 170.dp
                            CardHeight.TALL -> 250.dp
                        },
                    )
                    HomeCard.WIND -> WindCard(snapshot, settings.windUnit)
                    HomeCard.PRESSURE_UV -> PressureUvCard(snapshot, nowSeconds)
                    HomeCard.AIR_QUALITY -> AirQualityCard(snapshot.airQuality)
                    HomeCard.MODELS -> ModelComparisonCard(snapshot, nowSeconds)
                    HomeCard.DAILY -> DailyCard(
                        snapshot.daily, snapshot.hourly, state.expandedDays, today, actions.onToggleDay,
                        currentTemperatureC = snapshot.current.temperatureC,
                        maxDays = if (layout.height == CardHeight.COMPACT) 3 else Int.MAX_VALUE,
                    )
                }
            }
        }
        val hidden = HomeCard.entries.filter { it in settings.hiddenCards }
        if (state.editing && hidden.isNotEmpty()) {
            item(key = "hidden", span = StaggeredGridItemSpan.FullLine) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.ui_edit_hidden_cards), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        hidden.forEach { card ->
                            AssistChip(
                                onClick = { actions.onSetCardHidden(card, false) },
                                label = { Text("+ ${HOME_CARD_LABELS.getValue(card)}") },
                            )
                        }
                    }
                }
            }
        }
        item(key = "source", span = StaggeredGridItemSpan.FullLine) {
            Text(
                stringResource(R.string.ui_source_footer, snapshot.sourceLabel, WeatherFormat.hour(snapshot.fetchedAtEpochMillis / 1000)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Licencja Open-Meteo (CC BY 4.0) wymaga odnośnika obok miejsca, gdzie pokazujemy dane.
        item(key = "open_meteo_credit", span = StaggeredGridItemSpan.FullLine) {
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            Text(
                "Weather data by Open-Meteo.com",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { runCatching { uri.openUri(OPEN_METEO_URL) } }.padding(vertical = 4.dp),
            )
        }
    }
}


const val OPEN_METEO_URL = "https://open-meteo.com/"
/**
 * Stan przeciągania kafelka. Przesunięcie rysowanego kafelka = pozycja startowa + suma ruchu − bieżąca pozycja w siatce,
 * więc po zamianie miejsc kafelek zostaje pod palcem. [lastSwap] tłumi „miganie” przy kafelkach różnej wysokości.
 */
private class CardDragState(private val grid: LazyStaggeredGridState) {
    var draggingKey by mutableStateOf<String?>(null)
        private set
    private var initialOffset = Offset.Zero
    private var total by mutableStateOf(Offset.Zero)
    private var lastSwap: String? = null

    private fun info(key: String) = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    fun offset(): Offset {
        val item = draggingKey?.let(::info) ?: return Offset.Zero
        return initialOffset + total - item.offset.toOffset()
    }

    fun start(key: String) {
        val item = info(key) ?: return
        initialOffset = item.offset.toOffset()
        total = Offset.Zero
        lastSwap = null
        draggingKey = key
    }

    fun drag(delta: Offset, onMove: (HomeCard, HomeCard) -> Unit) {
        total += delta
        retarget(onMove)
    }

    fun retarget(onMove: (HomeCard, HomeCard) -> Unit) {
        val key = draggingKey ?: return
        val item = info(key) ?: return
        val center = initialOffset + total + Offset(item.size.width / 2f, item.size.height / 2f)
        val target = grid.layoutInfo.visibleItemsInfo.firstOrNull { other ->
            other.key != key && HomeCard.entries.any { it.name == other.key } &&
                Rect(other.offset.toOffset(), other.size.toSize()).contains(center)
        }
        if (target == null) {
            lastSwap = null
            return
        }
        val targetKey = target.key as String
        if (targetKey == lastSwap) return
        lastSwap = targetKey
        onMove(HomeCard.valueOf(key), HomeCard.valueOf(targetKey))
    }

    /** Prędkość autoprzewijania (px/klatkę), gdy środek kafelka jest blisko krawędzi siatki. */
    fun autoScrollSpeed(): Float {
        val key = draggingKey ?: return 0f
        val item = info(key) ?: return 0f
        val top = initialOffset.y + total.y
        val bottom = top + item.size.height
        val viewportEnd = grid.layoutInfo.viewportEndOffset.toFloat()
        val edge = 120f
        return when {
            top < edge -> -18f
            bottom > viewportEnd - edge && item.size.height < viewportEnd - 2 * edge -> 18f
            else -> 0f
        }
    }

    fun end() {
        draggingKey = null
        total = Offset.Zero
        lastSwap = null
    }
}

/**
 * Przytrzymanie kafelka poza trybem edycji. Nasłuch w przebiegu [PointerEventPass.Initial], żeby działało także na
 * klikalnych wierszach dni i przewijanym wykresie; po rozpoznaniu reszta gestu jest konsumowana (dzień się nie rozwinie).
 */
private fun Modifier.longPressToEdit(onLongPress: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val cancelled = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || change.isConsumed ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                ) break
            }
            true
        }
        if (cancelled == null) {
            onLongPress()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

@Composable
private fun EditableTile(
    card: HomeCard,
    editing: Boolean,
    dragged: Boolean,
    dragOffset: () -> Offset,
    modifier: Modifier,
    onLongPress: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onResize: (Int, Int) -> Unit,
    onHide: () -> Unit,
    onShift: (Int) -> Unit,
    layout: CardLayout,
    columns: Int,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestResize by rememberUpdatedState(onResize)
    val latestLongPress by rememberUpdatedState(onLongPress)
    val label = HOME_CARD_LABELS.getValue(card)
    val shape = RoundedCornerShape(12.dp)
    val heights = Dashboard.heightsFor(card)
    Box(
        modifier
            .graphicsLayer {
                val o = dragOffset()
                translationX = o.x
                translationY = o.y
                val scale = when {
                    dragged -> 1.03f
                    editing -> 0.97f
                    else -> 1f
                }
                scaleX = scale
                scaleY = scale
                shadowElevation = if (dragged) 16.dp.toPx() else 0f
                this.shape = shape
            }
            .then(
                if (editing) Modifier else Modifier.longPressToEdit {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestLongPress()
                },
            )
            .semantics {
                if (editing) {
                    customActions = buildList {
                        add(CustomAccessibilityAction("Przesuń wcześniej") { onShift(-1); true })
                        add(CustomAccessibilityAction("Przesuń później") { onShift(1); true })
                        if (columns > 1) {
                            add(CustomAccessibilityAction(if (layout.wide) "Zwęź do jednej kolumny" else "Poszerz na cały wiersz") {
                                onResize(if (layout.wide) -1 else 1, 0); true
                            })
                        }
                        if (heights.size > 1) {
                            add(CustomAccessibilityAction("Wyższy") { onResize(0, 1); true })
                            add(CustomAccessibilityAction("Niższy") { onResize(0, -1); true })
                        }
                        add(CustomAccessibilityAction("Ukryj kafelek") { onHide(); true })
                    }
                }
            },
    ) {
        Column(
            if (editing) {
                Modifier
                    .clip(shape)
                    .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (dragged) 1f else 0.6f), shape)
            } else {
                Modifier
            },
        ) {
            if (editing) {
                TileToolbar(
                    label = label,
                    layout = layout,
                    heights = heights,
                    columns = columns,
                    // Cały pasek z nazwą przeciąga kafelek od razu (bez przytrzymania) — duży, łatwy cel.
                    dragModifier = Modifier.pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestDragStart()
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                latestDrag(amount)
                            },
                            onDragEnd = { latestDragEnd() },
                            onDragCancel = { latestDragEnd() },
                        )
                    },
                    onResize = { dw, dh ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestResize(dw, dh)
                    },
                    onHide = onHide,
                )
            }
            Box {
                content()
                if (editing) {
                    // Nakładka: treść nie reaguje w trybie edycji; przytrzymanie treści też zaczyna przeciąganie.
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
                            .pointerInput(Unit) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        latestDragStart()
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        latestDrag(amount)
                                    },
                                    onDragEnd = { latestDragEnd() },
                                    onDragCancel = { latestDragEnd() },
                                )
                            }
                            .semantics { contentDescription = "Kafelek: $label (tryb edycji)" },
                    )
                }
            }
        }
    }
}

/**
 * Pasek kafelka w trybie edycji (nad treścią, więc niczego nie zasłania): nazwa jako uchwyt przeciągania
 * oraz przyciski rozmiaru — dotknięcie zamiast precyzyjnego przeciągania narożnika.
 */
@Composable
private fun TileToolbar(
    label: String,
    layout: CardLayout,
    heights: List<CardHeight>,
    columns: Int,
    dragModifier: Modifier,
    onResize: (Int, Int) -> Unit,
    onHide: () -> Unit,
) {
    val fg = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(MaterialTheme.colorScheme.primaryContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            dragModifier
                .weight(1f)
                .fillMaxHeight()
                .padding(start = 12.dp)
                .semantics { contentDescription = "Przeciągnij kafelek $label" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditIconGlyph(EditIcon.DRAG, fg)
            Text(" $label", style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (columns > 1) {
            if (layout.wide) {
                ToolbarButton(EditIcon.NARROW, "Zwęź do jednej kolumny", "Zwęź kafelek $label do jednej kolumny") { onResize(-1, 0) }
            } else {
                ToolbarButton(EditIcon.WIDEN, "Poszerz na cały wiersz", "Poszerz kafelek $label na cały wiersz") { onResize(1, 0) }
            }
        }
        if (heights.size > 1) {
            val index = heights.indexOf(layout.height)
            ToolbarButton(EditIcon.SHORTER, "Niższy", "Niższy kafelek $label", enabled = index > 0) { onResize(0, -1) }
            ToolbarButton(EditIcon.TALLER, "Wyższy", "Wyższy kafelek $label", enabled = index < heights.lastIndex) { onResize(0, 1) }
        }
        ToolbarButton(EditIcon.HIDE, "Ukryj kafelek", "Ukryj kafelek $label", onClick = onHide)
    }
}

/** Przycisk-ikona paska edycji; przytrzymanie pokazuje dymek z opisem (dla tych, którzy nie znają ikony). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolbarButton(icon: EditIcon, tooltip: String, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    val fg = MaterialTheme.colorScheme.onPrimaryContainer
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(tooltip) } },
        state = rememberTooltipState(),
    ) {
        Box(
            Modifier
                .widthIn(min = 44.dp)
                .fillMaxHeight()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 10.dp)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            EditIconGlyph(icon, if (enabled) fg else fg.copy(alpha = 0.3f))
        }
    }
}

@Composable
private fun EditHeader(actions: HomeActions, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.ui_edit_title), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
            Text(
                stringResource(R.string.ui_edit_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = actions.onResetCards) { Text(stringResource(R.string.ui_edit_reset)) }
        Button(onClick = { actions.onEditCards(false) }) { Text(stringResource(R.string.ui_edit_done)) }
    }
}

@Composable
private fun EmptyState(state: HomeUiState) {
    WeatherCard(title = null) {
        Text(
            when {
                state.activeCity == null && state.loaded -> stringResource(R.string.ui_empty_no_city)
                state.refreshError != null -> state.refreshError
                else -> stringResource(R.string.ui_loading)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun HomeHeader(state: HomeUiState, actions: HomeActions, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.activeCity?.name ?: stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val status = when {
                    state.isRefreshing -> stringResource(R.string.ui_refreshing)
                    state.refreshError != null && state.snapshot != null ->
                        stringResource(R.string.ui_offline_data, state.refreshError, WeatherFormat.hour(state.snapshot.fetchedAtEpochMillis / 1000))
                    state.snapshot != null -> stringResource(R.string.ui_updated_at, WeatherFormat.hour(state.snapshot.fetchedAtEpochMillis / 1000))
                    else -> null
                }
                if (status != null) {
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = if (state.refreshError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = actions.onRefresh, enabled = !state.isRefreshing) { Text(stringResource(R.string.ui_action_refresh)) }
        }
        if (state.cities.size > 1) CitySwitcher(state.cities, state.activeCity?.id, actions.onSelectCity)
    }
}

@Composable
private fun CitySwitcher(cities: List<SavedCity>, activeId: String?, onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cities.forEach { city ->
            FilterChip(
                selected = city.id == activeId,
                onClick = { onSelect(city.id) },
                label = { Text(if (city.isCurrentLocation) "📍 ${city.name}" else city.name, maxLines = 1) },
            )
        }
    }
}

@Composable
private fun BottomActions(actions: HomeActions, modifier: Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = LocalCardAlpha.current)) {
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = actions.onOpenCities) { Text(stringResource(R.string.ui_nav_cities)) }
            TextButton(onClick = actions.onOpenMap) { Text(stringResource(R.string.ui_nav_map)) }
            TextButton(onClick = actions.onOpenRoute) { Text(stringResource(R.string.ui_nav_route)) }
            TextButton(onClick = actions.onOpenSettings) { Text(stringResource(R.string.ui_nav_settings)) }
        }
    }
}
