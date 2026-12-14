package pl.pogodnik.domain.widget

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Klocki Widget Studio v1 (zad. 7.1) — każdy to jedna informacja w wierszu widżetu. */
@Serializable
enum class StudioBlock(val label: String, val caption: String?) {
    CITY("Miasto", null),
    CLOCK("Zegar", null),
    DATE("Data", null),
    ICON("Ikona pogody", null),
    TEMPERATURE("Temperatura", null),
    CONDITION("Opis pogody", null),
    MIN_MAX("Min / max dnia", "Dziś"),
    FEELS_LIKE("Odczuwalna", "Odczuwalna"),
    WIND("Wiatr", "Wiatr"),
    HUMIDITY("Wilgotność", "Wilgotność"),
    PRESSURE("Ciśnienie", "Ciśnienie"),
    AIR_QUALITY("Jakość powietrza", "Powietrze"),
    WARNING("Ostrzeżenie IMGW", null),
    UPDATED("Czas aktualizacji", "Akt."),
    HOURS("Pasek godzin", null),
    DAYS("Kolejne dni", null),
    ;

    /** Klocki „szerokie” zajmują cały wiersz (pasek godzin, lista dni). */
    val wide: Boolean get() = this == HOURS || this == DAYS
}

@Serializable
enum class StudioAlign { START, CENTER, END }

@Serializable
enum class StudioTextSize { SMALL, MEDIUM, LARGE }

@Serializable
enum class StudioPalette(val label: String) { THEME("Jak motyw"), DARK("Ciemna"), LIGHT("Jasna"), BLUE("Niebieska") }

@Serializable
data class StudioRow(
    val blocks: List<StudioBlock>,
    val align: StudioAlign = StudioAlign.START,
    val size: StudioTextSize = StudioTextSize.MEDIUM,
)

@Serializable
data class StudioConfig(
    val id: String,
    val name: String,
    val rows: List<StudioRow>,
    val showCaptions: Boolean = false,
    /** Krycie tła 0–1 (0 = przezroczyste — np. na tapetę). */
    val backgroundAlpha: Float = 0.85f,
    val palette: StudioPalette = StudioPalette.THEME,
    val weatherBackground: Boolean = false,
) {
    companion object {
        /** Startowy układ nowego widżetu: zegar, temperatura z ikoną, opis i pasek godzin. */
        fun starter(id: String, name: String = "Mój widżet") = StudioConfig(
            id = id,
            name = name,
            rows = listOf(
                StudioRow(listOf(StudioBlock.CITY, StudioBlock.CLOCK), StudioAlign.START),
                StudioRow(listOf(StudioBlock.ICON, StudioBlock.TEMPERATURE, StudioBlock.CONDITION), StudioAlign.START, StudioTextSize.LARGE),
                StudioRow(listOf(StudioBlock.HOURS)),
            ),
        )
    }
}

/** Czyste operacje edytora (testowane jednostkowo). */
object StudioEdits {
    const val MAX_ROWS = 6
    const val MAX_BLOCKS_PER_ROW = 4

    fun addRow(c: StudioConfig): StudioConfig =
        if (c.rows.size >= MAX_ROWS) c else c.copy(rows = c.rows + StudioRow(listOf(StudioBlock.TEMPERATURE)))

    fun removeRow(c: StudioConfig, index: Int): StudioConfig = c.copy(rows = c.rows.filterIndexed { i, _ -> i != index })

    fun moveRow(c: StudioConfig, index: Int, delta: Int): StudioConfig {
        val target = index + delta
        if (index !in c.rows.indices || target !in c.rows.indices) return c
        return c.copy(rows = c.rows.toMutableList().apply { add(target, removeAt(index)) })
    }

    /** Klocek szeroki zastępuje zawartość wiersza; do wiersza z klockiem szerokim nie da się dodać innych. */
    fun addBlock(c: StudioConfig, rowIndex: Int, block: StudioBlock): StudioConfig = updateRow(c, rowIndex) { row ->
        when {
            block.wide -> row.copy(blocks = listOf(block))
            row.blocks.any { it.wide } || row.blocks.size >= MAX_BLOCKS_PER_ROW || block in row.blocks -> row
            else -> row.copy(blocks = row.blocks + block)
        }
    }

    fun removeBlock(c: StudioConfig, rowIndex: Int, block: StudioBlock): StudioConfig =
        updateRow(c, rowIndex) { it.copy(blocks = it.blocks - block) }.let { r -> r.copy(rows = r.rows.filter { it.blocks.isNotEmpty() }) }

    fun updateRow(c: StudioConfig, rowIndex: Int, transform: (StudioRow) -> StudioRow): StudioConfig =
        if (rowIndex !in c.rows.indices) c else c.copy(rows = c.rows.mapIndexed { i, r -> if (i == rowIndex) transform(r) else r })
}

/**
 * Konfiguracja widżetu; gdy launcher dodał go bez ekranu wyboru (konfiguracja opcjonalna), tworzy i wiąże układ
 * startowy — dzięki temu każdy widżet Studio widać w edytorze i można go zmienić.
 */
suspend fun StudioRepository.configOrStarter(appWidgetId: Int): StudioConfig {
    configFor(appWidgetId)?.let { return it }
    val starter = StudioConfig.starter("studio-widget-$appWidgetId", "Widżet na ekranie")
    save(starter)
    bind(appWidgetId, starter.id)
    return starter
}

/** Konfiguracje Widget Studio i powiązania `appWidgetId → configId` (DataStore). */
interface StudioRepository {
    val configs: Flow<List<StudioConfig>>
    suspend fun save(config: StudioConfig)
    /** Usuwa konfigurację i jej powiązania z widżetami. */
    suspend fun delete(configId: String)
    suspend fun bind(appWidgetId: Int, configId: String)
    suspend fun unbind(appWidgetId: Int)
    suspend fun configFor(appWidgetId: Int): StudioConfig?
    suspend fun widgetsUsing(configId: String): List<Int>
}
