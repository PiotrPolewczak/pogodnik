# home-and-lock-screen-widgets Specification

## Purpose

Zapewnia spójny, responsywny zestaw widżetów pogodowych dla osobnych ekranów startowych Samsung Galaxy Z Fold 6 (Cover Screen i Main Screen), edytor Widget Studio v1 oraz zweryfikowane na urządzeniu prezentację pogody na ekranie blokady One UI 9 / Android 17 przez opcjonalną kartę powiadomienia (natywny edytor blokady nie hostuje widżetów firm trzecich).

## Requirements

### Requirement: Spójny katalog responsywnych widżetów ekranu startowego (Fold 6)
System SHALL udostępniać 4 responsywne providery widżetów ekranu startowego: Mały (`1×1`/`2×2`), Szeroki pasek (`2×1`/`4×1`), Średni (`3×2`/`4×2`) i Duży (`4×4`/Fold Wide). Teksty SHALL być renderowane jako natywne `TextView` (TalkBack i skala czcionek), a bitmapy wyłącznie dla wykresów i ikon, z adaptacją do wymiarów zgłaszanych przez launcher.

#### Scenario: Dopasowanie widżetu do niezależnej siatki Cover Screen i Main Screen
- **WHEN** użytkownik umieszcza widżet na ekranie zewnętrznym lub rozłożonym ekranie głównym Fold 6 i zmienia jego rozmiar
- **THEN** widżet dobiera wariant układu odpowiadający rzeczywistym wymiarom w dp zgłaszanym przez launcher One UI bez przekraczania limitów pamięci `RemoteViews` i bez nieczytelnego ucinania wartości temperatury

#### Scenario: Interakcja z widżetem ekranu startowego
- **WHEN** użytkownik dotyka przycisku odświeżania lub przełącznika miasta na widżecie
- **THEN** widżet inicjuje odświeżenie danych w tle albo przełącza miasto na kolejne z zapisanej listy i aktualizuje swój widok bez otwierania pełnej aplikacji

### Requirement: Tło widżetu ilustrujące pogodę
System SHALL umożliwiać wyświetlanie w widżetach ekranu startowego ilustracji tła odpowiadającej bieżącej pogodzie i porze dnia (ta sama biblioteka ilustracji co w aplikacji), ustawianej jako zasób aplikacji bez przesyłania bitmapy w `RemoteViews`, z przyciemnieniem zapewniającym czytelność tekstu.

#### Scenario: Widżet z tłem pogodowym
- **WHEN** widżet z włączonym tłem pogodowym jest aktualizowany po odświeżeniu danych
- **THEN** tło widżetu odpowiada bieżącej kategorii pogody i porze dnia, tekst pozostaje czytelny, a rozmiar paczki `RemoteViews` nie rośnie o bitmapę tła

### Requirement: Widget Studio v1 — wierszowy edytor własnych widżetów
System SHALL udostępniać edytor Widget Studio v1 do komponowania widżetu jako listy wierszy (nagłówek, okna godzinowe, dni, wykres, wiatr, ciśnienie/UV, jakość powietrza, ostrzeżenie IMGW) z konfiguracją stylu, przezroczystości i podglądem proporcji (Cover/Main/Lock), obsługiwany przez pojedynczy provider `StudioWidgetProvider` mapujący `appWidgetId` na konfigurację.

#### Scenario: Zapis i przypięcie własnego widżetu z Widget Studio v1
- **WHEN** użytkownik komponuje wiersze w Widget Studio, zapisuje konfigurację i wybiera przypięcie widżetu
- **THEN** system utrwala konfigurację, przekazuje jej identyfikator podczas przypinania przez `requestPinAppWidget` (lub podpowiada ręczne dodanie, jeśli launcher blokuje przypinanie) i renderuje widżet według zapisanego zestawu wierszy

#### Scenario: Zabezpieczenie przed utratą niezapisanych zmian
- **WHEN** użytkownik próbuje wyjść z Widget Studio z niezapisanymi zmianami
- **THEN** system wyświetla dialog potwierdzenia z opcją pozostania lub porzucenia zmian

### Requirement: Ekran blokady bez widżetów firm trzecich (wynik weryfikacji One UI 9)
Weryfikacja na fizycznym Galaxy Z Fold 6 (Android 17, One UI 9.0) wykazała, że natywny edytor ekranu blokady nie udostępnia widżetów firm trzecich. System SHALL prezentować pogodę na ekranie blokady wyłącznie przez opcjonalną kartę powiadomienia. Responsywne providery widżetów MAY deklarować `home_screen|keyguard` dla zgodności z przyszłymi wersjami One UI, lecz SHALL NOT zawierać osobnego stylu ani konfiguracji ekranu blokady.

#### Scenario: Użytkownik szuka pogody na ekranie blokady One UI 9
- **WHEN** użytkownik chce widzieć pogodę na zablokowanym ekranie Fold 6
- **THEN** aplikacja w ustawieniach kieruje go do włączenia karty pogodowej na ekranie blokady (a nie do dodania widżetu), a widżety ekranu startowego działają bez zmian

### Requirement: Opcjonalna karta pogodowa na ekranie blokady (Lock Screen Weather Notification)
System SHALL oferować w ustawieniach ciche powiadomienie pogodowe o widoczności `VISIBILITY_PUBLIC` na kanale o priorytecie domyślnym bez dźwięku i wibracji (kanały o niskim priorytecie bywają ukrywane na blokadzie jako „ciche”), bez Foreground Service, pokazujące temperaturę, odczuwalną, najbliższe godziny i alert IMGW, wraz ze skrótem do ustawień powiadomień blokady One UI. Po odsunięciu karty gestem (Android 14+) system SHALL opublikować ją ponownie przy kolejnym odświeżeniu w tle.

#### Scenario: Włączenie i odświeżenie karty pogodowej na ekranie blokady
- **WHEN** użytkownik włącza kartę ekranu blokady przy nadanym uprawnieniu `POST_NOTIFICATIONS`
- **THEN** system publikuje ciche powiadomienie z widocznością publiczną i aktualizuje je przy każdym odświeżeniu pogody w tle (a jeśli użytkownik wcześniej je odsunął gestem, odtwarza je przy następnym cyklu odświeżania)

### Requirement: Odświeżanie widżetów w tle i diagnostyka
System SHALL okresowo odświeżać wszystkie aktywne widżety oraz opcjonalną kartę ekranu blokady zgodnie z wybranym interwałem (30 min, 1 h, 2 h, 3 h) z warunkiem dostępności sieci oraz rejestrować w lokalnej diagnostyce czas ostatniego udanego odświeżenia i liczbę pominiętych/nieudanych uruchomień.

#### Scenario: Automatyczny cykl odświeżania w tle
- **WHEN** upływa wybrany interwał odświeżania i urządzenie ma połączenie z siecią
- **THEN** zadanie w tle pobiera świeżą migawkę pogodową, aktualizuje wszystkie aktywne widżety i zapisuje znacznik czasu sukcesu w diagnostyce
