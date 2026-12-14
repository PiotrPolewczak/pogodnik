# Spec Delta

## Purpose

Definiuje możliwość personalizacji teł pogodowych dla konkretnych zapisanych miast użytkownika — zarówno przez generowanie na zamówienie w aplikacji przy użyciu własnego klucza API `kie.ai` (BYOK) z zamkniętym szablonem promptu, jak i przez bezpieczny import/eksport lokalnych paczek `.zip` — przy spójnym działaniu na ekranie głównym, w widżetach i w Widget Studio.

## ADDED Requirements

### Requirement: Bezpieczne zarządzanie własnym kluczem API generatora (BYOK)
Aplikacja MUST NOT zawierać w kodzie źródłowym ani w paczce APK żadnego wbudowanego klucza API usługi generującej obrazy. System SHALL umożliwiać użytkownikowi opcjonalne wprowadzenie, przetestowanie (odczyt salda kredytów) oraz usunięcie własnego klucza API `kie.ai`, przechowywanego wyłącznie lokalnie na urządzeniu w formie zaszyfrowanej (z użyciem sprzętowego/systemowego magazynu kluczy) i wyłączonego z kopii zapasowych w chmurze.

#### Scenario: Zapis i weryfikacja klucza API użytkownika
- **WHEN** użytkownik wprowadza własny klucz API `kie.ai` w ustawieniach teł miast i uruchamia test połączenia
- **THEN** system szyfruje klucz lokalnie (bez eksportu w backupie), odpytuje API wyłącznie po HTTPS w celu pobrania salda kredytów i wyświetla wynik bez logowania ani ujawniania klucza w diagnostyce

#### Scenario: Usunięcie klucza API
- **WHEN** użytkownik wybiera usunięcie zapisanego klucza API
- **THEN** system trwale kasuje klucz z pamięci urządzenia, zachowując już wygenerowane lokalnie obrazy teł miast

### Requirement: Zamknięty szablon promptu i zgodność z polityką treści AI
Podczas generowania teł miasta w aplikacji system MUST budować zapytanie wyłącznie z zamkniętego szablonu złożonego ze zweryfikowanej nazwy zapisanego miasta (z regionem/krajem), wybranego stylu i sceny pogodowej. System MUST NOT udostępniać wolnego pola promptu oraz SHALL pozwalać użytkownikowi usunąć lub wygenerować ponownie pojedynczy obraz albo cały zestaw miasta.

#### Scenario: Generowanie tła dla zapisanego miasta bez wolnego promptu
- **WHEN** użytkownik uruchamia generowanie teł dla miasta z listy zapisanych miast (np. Kraków, styl Miasto)
- **THEN** aplikacja tworzy zapytanie na podstawie zamkniętego szablonu dla nazwy miasta, stylu i sceny pogodowej bez możliwości wprowadzania dowolnego tekstu przez użytkownika

#### Scenario: Zgłoszenie obrazu AI bez wychodzenia z aplikacji
- **WHEN** użytkownik w pełnoekranowym podglądzie sceny wybiera „Zgłoś / usuń” i potwierdza zgłoszenie
- **THEN** system MUST usunąć tę scenę z telefonu (ekran główny i widżety przechodzą na inną scenę z kaskady) i SHALL otworzyć gotowe zgłoszenie z modelem, numerem zadania i sceną, bez obrazu i bez nazwy miasta

### Requirement: Podgląd próbki, wybór pakietu i generowanie w tle ze wznawianiem
Przed pełną serią system SHALL umożliwiać wygenerowanie 1 próbki (`clear_day`) z podglądem aplikacji i widżetu, a następnie wybór **pakietu podstawowego (6 scen)** lub **pełnego (18 scen)**. Generowanie serii SHALL działać w tle z postępem, możliwością anulowania, wznawiania bez powtarzania zapisanych scen oraz ponownego wygenerowania pojedynczej sceny.

#### Scenario: Akceptacja próbki i wygenerowanie pakietu podstawowego (6 scen)
- **WHEN** użytkownik generuje próbkę dla wybranego miasta, akceptuje jej wygląd i wybiera pakiet 6 scen
- **THEN** system zapisuje już wygenerowaną próbkę jako pierwszą scenę (`clear_day`), generuje pozostałe 5 scen w tle z raportowaniem postępu i zapisuje każdą scenę na dysku natychmiast po ukończeniu

#### Scenario: Przerwanie i wznowienie generowania serii
- **WHEN** podczas generowania pakietu 18 scen nastąpi utrata sieci lub anulowanie zadania przez użytkownika, a następnie użytkownik wybierze „Dokończ”
- **THEN** system wznawia pracę wyłącznie od brakujących scen bez ponownego zużywania kredytów na sceny już zapisane

#### Scenario: Ponowne wygenerowanie jednej nieudanej sceny
- **WHEN** użytkownik w podglądzie wygenerowanych teł miasta wybiera pojedynczą scenę i żąda jej ponownego wygenerowania
- **THEN** system zastępuje wyłącznie wybraną scenę (oraz jej kadr poziomy dla widżetów), pozostawiając pozostałe sceny miasta bez zmian

### Requirement: Lokalne przetwarzanie, kaskada wyboru tła i spójność z widżetami
Każdy obraz miasta SHALL zostać lokalnie przeskalowany (maks. 1440 px wysokości), zapisany jako WebP i skadrowany poziomo (`1,6:1` z dolnej części kadru) pod widżety. Wybór tła SHALL stosować kaskadę: (1) dokładna scena miasta i stylu, (2) najbliższa scena tego miasta (dla pakietu 6 scen), (3) wbudowany styl globalny — spójnie w aplikacji, widżetach i Widget Studio.

#### Scenario: Wyświetlenie tła miejskiego przy pakiecie 6 scen
- **WHEN** miasto ma wygenerowany pakiet podstawowy (6 scen) i aktualną pogodą jest mżawka w dzień (`DRIZZLE`)
- **THEN** ekran główny i widżety wyświetlają scenę `RAIN` (dzień) wygenerowaną dla tego miasta (z poziomym kadrem panoramy na widżetach), zamiast cofać się do ogólnego tła spoza miasta

#### Scenario: Przełączenie na inne miasto bez własnych teł
- **WHEN** użytkownik przełącza aktywne miasto z miasta posiadającego własne tła na miasto bez wygenerowanych teł
- **THEN** ekran główny i widżety natychmiast przełączają się na wbudowany styl globalny odpowiadający pogodzie nowo wybranego miasta

### Requirement: Bezpieczny import i eksport paczek `.zip` teł miasta
System SHALL umożliwiać eksport i import paczki `.zip` z tłami miasta (bez wymogu klucza API). Podczas importu system MUST walidować archiwum (ochrona przed *Zip Slip*, limity rozmiaru i liczby plików, wyłącznie `.webp` i `manifest.json`) oraz MUST zdekodować z limitem wymiarów i przekodować każdy obraz, zanim trafi do ekranu głównego lub launchera. Narzędzie `tools/backgrounds/generate.py` SHALL wspierać generowanie i pakowanie paczek dla wskazanego miasta (`--city`, `--pack`).

#### Scenario: Import poprawnej paczki `.zip` dla miasta
- **WHEN** użytkownik wskazuje poprawną paczkę `.zip` z tłami miasta dla wybranego zapisanego miasta
- **THEN** system waliduje archiwum, przekodowuje obrazy WebP (wys. ≤ 1440 px) do lokalnego katalogu tego miasta w miejsce poprzedniego zestawu, tworzy kadry poziome widżetów i odświeża ekran główny oraz widżety

#### Scenario: Odrzucenie uszkodzonej lub niebezpiecznej paczki `.zip`
- **WHEN** użytkownik wskazuje archiwum zawierające ścieżki względne `../`, pliki spoza dozwolonych formatów, obrazy nie do zdekodowania lub przekraczające limit rozmiaru
- **THEN** system MUST odrzucić import bez zapisu żadnych plików na dysk i wyświetlić czytelny komunikat błędu

### Requirement: Weryfikacja licencji wbudowanych zasobów teł przed publikacją
Przed udostępnieniem repozytorium na GitHubie oraz publikacją w Google Play wbudowane zestawy teł pogodowych MUST posiadać jednoznacznie udokumentowany status licencyjny zezwalający na ich publiczną redystrybucję (lub zostać jednorazowo wygenerowane modelem o jawnej otwartej licencji dopuszczającej redystrybucję).

#### Scenario: Kontrola dokumentacji licencyjnej zasobów przed wydaniem
- **WHEN** projekt jest przygotowywany do publikacji publicznej na GitHubie i w Google Play
- **THEN** repozytorium zawiera plik `ASSETS-LICENSE.md` jednoznacznie opisujący pochodzenie i licencję wszystkich wbudowanych zasobów (granice PRG GUGiK oraz wbudowane obrazy teł WebP)
