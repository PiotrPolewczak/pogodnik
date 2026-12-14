# foldable-weather-ui Specification

## Purpose

Definiuje adaptacyjny, polskojęzyczny interfejs aplikacji pogodowej zaprojektowany z myślą o ekranie zewnętrznym i rozłożonym Samsung Galaxy Z Fold 6, obejmujący obsługę edge-to-edge, konfigurowalne karty, wykresy, mapy pogodowe, motywy, dostępność oraz diagnostykę.

## Requirements

### Requirement: Adaptacyjny układ na Samsung Galaxy Z Fold 6 (Cover ~360 dp, Main pion ~700 dp, Main poziom ~820 dp)
System SHALL dostosowywać układ interfejsu do klas szerokości okna Samsung Galaxy Z Fold 6 (w tym trybu podzielonego ekranu Multi-Window) z pełną obsługą krawędzi ekranu (*edge-to-edge*: wcięcia kamery na obu ekranach, pasek gestów oraz pasek zadań One UI na ekranie głównym) oraz zachowywać stan aplikacji (aktywne miasto, otwarta zakładka/ekran, rozwinięte sekcje, wczytane dane) przy składaniu i rozkładaniu bez ponownego żądania sieciowego.

#### Scenario: Korzystanie na ekranie zewnętrznym (Compact ~360 dp)
- **WHEN** aplikacja działa na złożonym ekranie zewnętrznym Fold 6
- **THEN** interfejs wyświetla jednokolumnowy układ przystosowany do obsługi jedną ręką z poprawnymi marginesami dla wcięcia kamery i paska gestów

#### Scenario: Korzystanie na rozłożonym ekranie głównym (Medium ~700 dp / Expanded ~820 dp)
- **WHEN** użytkownik rozkłada Samsung Galaxy Z Fold 6 (w pionie lub poziomie)
- **THEN** interfejs SHALL przełączyć się na dwukolumnowy układ kafelków (domyślnie lewa kolumna z główną kartą pogody i prognozą dni, prawa z wykresami, wiatrem, ciśnieniem i jakością powietrza; ostrzeżenia na całą szerokość u góry; kafelki mogą zajmować całą szerokość), z proporcjami zapewniającymi minimalną szerokość lewego panelu bez ciasnego łamania wartości temperatury oraz z poszanowaniem paska zadań One UI

#### Scenario: Składanie i rozkładanie ekranu bez utraty stanu
- **WHEN** użytkownik składa lub rozkłada urządzenie (lub następuje odtworzenie aktywności po zmianie konfiguracji)
- **THEN** aplikacja MUST zachować aktywne miasto, otwarty ekran/zakładkę oraz rozwinięte sekcje i nie wykonać dodatkowego żądania sieciowego dla już wczytanych danych

### Requirement: Konfigurowalne karty i wykresy ekranu głównego
System SHALL wyświetlać modułowe karty pogodowe: bieżące warunki (temperatura, odczuwalna, zakres dnia, wschód/zachód słońca), baner ostrzeżeń IMGW, wykres temperatury i opadów (styl słupkowy lub liniowy, krok 1h lub 3h), banery wiatru/porywów, ciśnienia, UV, jakości powietrza (PM2.5/PM10 + indeks GIOŚ) oraz listę kolejnych 7 dni z rozwijanymi godzinami; użytkownik SHALL móc przełączać widoczność wybranych kart i zmieniać ich kolejność.

#### Scenario: Edytor kafelków (przytrzymanie, przestawianie, rozciąganie)
- **WHEN** użytkownik przytrzymuje dowolny kafelek ekranu głównego
- **THEN** aplikacja SHALL przejść w tryb edycji, w którym kafelki można przeciągać na nowe miejsca, rozciągać uchwytem (szerokość 1 lub 2 kolumny na rozłożonym ekranie, wysokość tam, gdzie treść to obsługuje), ukrywać i przywracać, a po „Gotowe” lub cofnięciu systemowym układ MUST zostać zapisany i odtworzony przy kolejnym uruchomieniu

#### Scenario: Personalizacja kart i wykresów
- **WHEN** użytkownik zmienia kolejność kart, przełącza styl wykresu (liniowy/słupkowy) lub krok czasowy (1h/3h)
- **THEN** ekran główny aktualizuje układ i zapisuje preferencje w lokalnych ustawieniach między uruchomieniami

### Requirement: Tło ilustrujące bieżącą pogodę
System SHALL wyświetlać pod treścią ekranu głównego ilustrację odpowiadającą bieżącej kategorii pogody i porze dnia (dzień/noc) aktywnego miasta, z kartami jako półprzezroczystą powierzchnią nad tłem. Ilustracje MUST być dołączone do aplikacji (bez pobierania w czasie działania i bez klucza API w aplikacji), a tekst nad tłem MUST zachować kontrast WCAG AA. Użytkownik SHALL móc wyłączyć tło w ustawieniach.

#### Scenario: Zmiana pogody lub pory dnia
- **WHEN** po odświeżeniu danych zmienia się kategoria pogody (np. z „pochmurno” na „śnieg”) lub zapada noc
- **THEN** tło ekranu głównego płynnie przechodzi na ilustrację odpowiadającą nowym warunkom, a karty pozostają czytelne

#### Scenario: Wyłączenie tła lub motyw OLED
- **WHEN** użytkownik wyłącza „Tło pogodowe” albo wybiera motyw OLED
- **THEN** aplikacja wyświetla jednolite tło motywu (dla OLED czarne `#000000`) albo przyciemniony wariant ilustracji, zgodnie z ustawieniem

### Requirement: Osadzone mapy pogodowe i radar
System SHALL udostępniać widok map pogodowych z warstwami Windy (radar opadów/burz, opad, chmury, wiatr, temperatura) oraz mapę jakości powietrza Airly wycentrowanych na współrzędnych aktywnego miasta, z obsługą błędów ładowania i przyciskiem ponowienia.

#### Scenario: Przełączanie warstw mapy pogodowej
- **WHEN** użytkownik otwiera mapę i wybiera warstwę (np. radar burz, wiatr, smog Airly)
- **THEN** mapa ładuje wybraną warstwę wycentrowaną na aktywnej lokalizacji, a w razie braku sieci wyświetla komunikat błędu z możliwością ponowienia

### Requirement: Motywy, autorskie ikony, dostępność (TalkBack) i prywatność
System SHALL udostępniać motywy (Jasny, Ciemny, OLED `#000000`, Niebieski, Mono/Szary), styl kolorów wykresów, autorskie ikony wektorowe (Wypełniony, Kreskowy, Monochromatyczny) i tryb wysokiej czytelności. Interfejs SHALL działać w języku polskim z opisami TalkBack (`contentDescription`) oraz zerową zewnętrzną telemetrią.

#### Scenario: Przełączenie na motyw OLED i dostępność ikon
- **WHEN** użytkownik aktywuje motyw OLED oraz korzysta z czytnika ekranu TalkBack
- **THEN** tło ekranów i kart używa czystej czerni `#000000`, ikony warunków atmosferycznych odczytują czytelne polskie opisy stanu pogody, a błędy diagnostyczne zapisywane są wyłącznie lokalnie
