# weather-data-aggregation Specification

## Purpose

Zapewnia niezawodne pobieranie, deterministyczne scalanie i lokalne buforowanie aktualnych danych pogodowych, prognoz wielomodelowych, oficjalnych ostrzeżeń IMGW (dopasowywanych po kodzie TERYT powiatu) oraz jakości powietrza z publicznych źródeł danych dla Polski i Europy, wraz z wymaganymi atrybucjami.

## Requirements

### Requirement: Wielomodelowe pobieranie prognozy pogody
System SHALL pobierać dane pogodowe z Open-Meteo jako głównego szkieletu wielomodelowego (`ecmwf_ifs025`, `icon_seamless`, `gfs_seamless`, z tolerancją braku kolumn dla dowolnego modelu), uzupełniane o stacje synoptyczne IMGW-PIB (`danepubliczne.imgw.pl/api/data/synop`) oraz opcjonalnie o MET Norway (`api.met.no`: 4 miejsca po przecinku, `User-Agent`, `Expires`/`If-Modified-Since`) i nieudokumentowane ICM `devmgramapi.meteo.pl` wyłącznie za feature flagą.

#### Scenario: Pomyślne pobranie danych z wielu modeli
- **WHEN** użytkownik otwiera aplikację lub odświeża pogodę dla lokalizacji w Polsce z dostępem do internetu
- **THEN** system pobiera prognozę godzinową i wielodniową (do 7 dni) ze skonfigurowanych źródeł, zapisuje migawkę w lokalnym cache i wyświetla godzinę ostatniej aktualizacji

#### Scenario: Brak kolumn wybranego modelu lub awaria pojedynczego źródła
- **WHEN** jedno ze źródeł danych nie odpowiada albo Open-Meteo pominie kolumny jednego z żądanych modeli dla danej lokalizacji
- **THEN** system SHALL ukończyć ładowanie na podstawie pozostałych dostępnych modeli bez błędu parsowania i wyświetlić etykietę źródła zastępczego (np. „Źródło: Open-Meteo (zastępcze)”) w nagłówku szczegółów prognozy

### Requirement: Deterministyczna semantyka scalania i porównanie modeli
System SHALL używać kodów WMO jako wspólnego modelu warunków (z mapowaniem symboli MET Norway → WMO) i w trybie scalonym wyznaczać wspólne godziny prognozy deterministycznie: temperatura/wiatr jako mediana, opad/szansa opadu jako maksimum, a ikona z modelu priorytetowego (`icon_seamless` ≤48 h, `ecmwf_ifs025` >48 h, z fallbackiem na następny dostępny model). System SHALL oferować wybór pojedynczego modelu oraz widok porównania modeli.

#### Scenario: Wyznaczenie prognozy w trybie scalonym
- **WHEN** dla danej godziny dostępne są prognozy z co najmniej 2 modeli (np. `ecmwf_ifs025` i `icon_seamless`)
- **THEN** system oblicza temperaturę jako medianę, opad jako maksimum oraz wybiera ikonę zjawiska z modelu priorytetowego (lub kolejnego dostępnego przy braku kolumn), bez interpolacji między skokami 6-godzinnymi

#### Scenario: Podgląd porównania modeli i zmiana źródła preferowanego
- **WHEN** użytkownik otwiera widok porównania modeli albo wybiera konkretny model (np. ECMWF IFS, ICON (seamless), MET Norway) w ustawieniach
- **THEN** system prezentuje zestawienie wartości z poszczególnych modeli dla tych samych godzin oraz po zmianie preferowanego źródła przelicza główny ekran i widżety z zapisanych danych

### Requirement: Pobieranie oficjalnych ostrzeżeń IMGW z dopasowaniem po kodzie TERYT
System SHALL pobierać oficjalne ostrzeżenia meteorologiczne IMGW z `danepubliczne.imgw.pl/api/data/warningsmeteo` (a opcjonalnie komunikaty OSMET z `meteo.imgw.pl` wyłącznie po włączeniu eksperymentalnej flagi) i dopasowywać je do lokalizacji na podstawie kodu TERYT powiatu wyznaczanego lokalnie (offline) z wbudowanych uproszczonych granic powiatów Polski.

#### Scenario: Aktywne ostrzeżenie IMGW dla powiatu lokalizacji
- **WHEN** współrzędne wybranej lokalizacji leżą w powiecie (TERYT), dla którego obowiązuje aktywne ostrzeżenie IMGW 1., 2. lub 3. stopnia
- **THEN** system wyświetla baner ostrzeżenia z najwyższym stopniem zagrożenia, nazwą zjawiska i oknem ważności na górze ekranu głównego oraz w kompatybilnych widżetach

#### Scenario: Lokalizacja poza granicami Polski
- **WHEN** współrzędne wybranej lokalizacji znajdują się poza granicami powiatów Polski
- **THEN** system pomija dopasowanie ostrzeżeń IMGW bez zgłaszania błędu

### Requirement: Pobieranie jakości powietrza GIOŚ (z indeksem) i Open-Meteo Air Quality
System SHALL pobierać listę stacji GIOŚ z lokalnym buforowaniem na 24 godziny, wyszukiwać najbliższą aktywną stację w promieniu maksymalnie 25 km, pobierać jej odczyty (PM2.5, PM10) oraz oficjalny indeks jakości powietrza (`aqindex/getIndex/{stationId}`), a także łączyć je z prognozą godzinową Open-Meteo Air Quality.

#### Scenario: Aktywna stacja GIOŚ w odległości do 25 km
- **WHEN** w promieniu ≤25 km od lokalizacji istnieje stacja GIOŚ z aktualnymi pomiarami i indeksem
- **THEN** system wyświetla zmierzone stężenia PM2.5/PM10, kategorię indeksu GIOŚ, odległość do stacji oraz prognozę godzinową Open-Meteo AQ

#### Scenario: Brak stacji GIOŚ w promieniu 25 km lub błąd API GIOŚ
- **WHEN** najbliższa stacja GIOŚ znajduje się dalej niż 25 km albo API GIOŚ nie zwraca aktualnych pomiarów
- **THEN** system MUST automatycznie użyć prognozy jakości powietrza Open-Meteo Air Quality i jawnie oznaczyć źródło „Open-Meteo (prognoza)”

### Requirement: Buforowanie offline i polityka świeżości
System SHALL zapisywać ostatnią poprawną migawkę pogodową w lokalnym pliku JSON osobno dla każdej zapisanej lokalizacji z czasem ważności (TTL) 30 minut i wyświetlać ją przed zakończeniem żądania sieciowego.

#### Scenario: Uruchomienie aplikacji offline lub przy wolnej sieci
- **WHEN** urządzenie jest w trybie offline albo żądanie sieciowe trwa lub kończy się błędem
- **THEN** system wyświetla zbuforowane dane przed zakończeniem wywołania sieciowego wraz z czytelnym znacznikiem czasu ostatniej aktualizacji i przyciskiem ponowienia próby

### Requirement: Atrybucje źródeł danych i licencje
System SHALL udostępniać w ustawieniach ekran *O aplikacji / Źródła danych* zawierający wymagane prawnie atrybucje dla IMGW-PIB („Źródłem pochodzenia danych jest Instytut Meteorologii i Gospodarki Wodnej – Państwowy Instytut Badawczy”), Open-Meteo (CC BY 4.0), MET Norway (CC BY 4.0), GIOŚ, granic powiatów z Państwowego Rejestru Granic (źródło: GUGiK) oraz OpenStreetMap / Nominatim („© OpenStreetMap contributors”, ODbL), a także licencje użytych bibliotek open-source.

#### Scenario: Podgląd atrybucji w ustawieniach
- **WHEN** użytkownik otwiera sekcję *O aplikacji / Źródła danych*
- **THEN** system wyświetla pełne wymagane noty atrybucyjne dla wszystkich aktywnych źródeł danych oraz listę licencji bibliotek
