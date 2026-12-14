package pl.pogodnik.ui.home

import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.CardHeight
import pl.pogodnik.domain.model.CardLayout
import pl.pogodnik.domain.model.HomeCard

/** Polskie nazwy kafelków (edytor, ustawienia, TalkBack). */
val HOME_CARD_LABELS: Map<HomeCard, String> = mapOf(
    HomeCard.CURRENT to "Bieżące warunki", HomeCard.CHART to "Wykres temperatury i opadu", HomeCard.WIND to "Wiatr",
    HomeCard.PRESSURE_UV to "Ciśnienie i UV", HomeCard.AIR_QUALITY to "Jakość powietrza", HomeCard.DAILY to "Kolejne dni",
    HomeCard.MODELS to "Porównanie modeli",
)

/** Czysta logika edytora kafelków ekranu głównego (bez Compose — testowana jednostkowo). */
object Dashboard {
    /** Fold 6: ekran zewnętrzny (< 600 dp) → 1 kolumna, rozłożony → 2 kolumny. */
    fun columnsFor(widthDp: Int): Int = if (widthDp < 600) 1 else 2

    /** Dostępne wysokości: tylko tam, gdzie treść kafelka faktycznie się zmienia. */
    fun heightsFor(card: HomeCard): List<CardHeight> = when (card) {
        HomeCard.CHART -> listOf(CardHeight.COMPACT, CardHeight.NORMAL, CardHeight.TALL)
        HomeCard.CURRENT, HomeCard.DAILY -> listOf(CardHeight.COMPACT, CardHeight.NORMAL)
        else -> listOf(CardHeight.NORMAL)
    }

    fun layoutOf(settings: AppSettings, card: HomeCard): CardLayout = settings.cardLayouts[card] ?: CardLayout()

    fun canResize(card: HomeCard, columns: Int): Boolean = columns > 1 || heightsFor(card).size > 1

    /**
     * Krok zmiany rozmiaru z uchwytu ⤡: [dw] = ±1 poszerza/zwęża (tylko przy > 1 kolumnie),
     * [dh] = ±1 przechodzi na sąsiednią dozwoloną wysokość.
     */
    fun resize(layout: CardLayout, card: HomeCard, dw: Int, dh: Int, columns: Int): CardLayout {
        val wide = when {
            columns <= 1 -> layout.wide
            dw > 0 -> true
            dw < 0 -> false
            else -> layout.wide
        }
        val heights = heightsFor(card)
        val index = heights.indexOf(layout.height).takeIf { it >= 0 } ?: heights.indexOf(CardHeight.NORMAL).coerceAtLeast(0)
        val height = heights[(index + dh.coerceIn(-1, 1)).coerceIn(0, heights.lastIndex)]
        return CardLayout(wide, height)
    }

    /** Przenosi [from] na miejsce [to] (pozostałe przesuwają się), jak przy przeciąganiu ikon w launcherze. */
    fun move(order: List<HomeCard>, from: HomeCard, to: HomeCard): List<HomeCard> {
        val fromIndex = order.indexOf(from)
        val toIndex = order.indexOf(to)
        if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return order
        return order.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
    }

    /** Przesunięcie o jedno miejsce (akcje TalkBack „wcześniej/później”). */
    fun shift(order: List<HomeCard>, card: HomeCard, delta: Int): List<HomeCard> {
        val i = order.indexOf(card)
        if (i < 0) return order
        val j = (i + delta).coerceIn(0, order.lastIndex)
        return if (i == j) order else move(order, card, order[j])
    }

    /** Zapisuje nową kolejność widocznych kafelków, zachowując ukryte na końcu. */
    fun withVisibleOrder(settings: AppSettings, visible: List<HomeCard>): AppSettings {
        val rest = (settings.cardOrder + HomeCard.entries).distinct().filterNot { it in visible }
        return settings.copy(cardOrder = visible + rest)
    }

    fun reset(settings: AppSettings): AppSettings =
        settings.copy(cardOrder = HomeCard.entries.toList(), hiddenCards = emptySet(), cardLayouts = emptyMap())
}
