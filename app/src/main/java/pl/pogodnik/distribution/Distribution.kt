package pl.pogodnik.distribution

import androidx.compose.runtime.Composable
import pl.pogodnik.domain.model.AppSettings

/**
 * Różnice między wariantami dystrybucji (`productFlavors`): `direct` (GitHub Releases, aktualizacje OTA przez
 * `PackageInstaller`, opcjonalny dokładny alarm) i `play` (Google Play — bez samoaktualizacji i bez
 * `SCHEDULE_EXACT_ALARM`). Implementację tworzy `createDistribution(...)` z zestawu źródeł danego wariantu.
 */
interface Distribution {
    /** Czy wariant deklaruje `SCHEDULE_EXACT_ALARM` (przełącznik „Dokładna godzina” porannego skrótu). */
    val exactAlarmsSupported: Boolean

    /** Sekcja wersji w „O aplikacji”: aktualizacje (tylko `direct`) i historia zmian. */
    @Composable
    fun AboutSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit)
}
