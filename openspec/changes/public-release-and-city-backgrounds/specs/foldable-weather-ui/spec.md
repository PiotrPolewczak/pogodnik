# Spec Delta

## REMOVED Requirements

### Requirement: Osadzone mapy pogodowe i radar
**Reason**: Mapy Windy i Airly nie są już osadzane w `WebView` — Airly zastrzega użycie mapy w aplikacjach zewnętrznych, a otwarcie obu serwisów w systemowej karcie przeglądarki daje jednoznaczną zgodność z ich warunkami, zachowuje ich oznaczenia i odciąża aplikację z WebView/WebGL.
**Migration**: Zastąpione wymaganiem „Mapy pogodowe i radar w systemowej karcie przeglądarki”; ekran „Mapa” zachowuje selektor warstw i ich kolejność.

## ADDED Requirements

### Requirement: Mapy pogodowe i radar w systemowej karcie przeglądarki
System SHALL udostępniać ekran „Mapa” z wyborem warstw Windy (radar opadów/burz, opad, chmury, wiatr, temperatura) oraz mapy jakości powietrza Airly i otwierać wybraną warstwę, wycentrowaną na współrzędnych aktywnego miasta, w systemowej karcie przeglądarki (Custom Tabs, kolor paska zgodny z motywem), z fallbackiem na domyślną przeglądarkę. System MUST NOT osadzać stron Windy ani Airly w `WebView`.

#### Scenario: Otwarcie warstwy radaru dla aktywnego miasta
- **WHEN** użytkownik na ekranie „Mapa” wybiera warstwę (np. Radar lub Smog Airly)
- **THEN** aplikacja otwiera adres HTTPS tej warstwy wycentrowany na współrzędnych aktywnego miasta w systemowej karcie przeglądarki z oryginalnymi oznaczeniami serwisu

#### Scenario: Brak przeglądarki obsługującej Custom Tabs
- **WHEN** na urządzeniu nie ma przeglądarki obsługującej Custom Tabs
- **THEN** aplikacja otwiera ten sam adres w domyślnej przeglądarce, a gdy i to jest niemożliwe — wyświetla czytelny komunikat
