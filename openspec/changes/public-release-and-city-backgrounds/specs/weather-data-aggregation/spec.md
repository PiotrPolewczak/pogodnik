# Spec Delta

## MODIFIED Requirements

### Requirement: Wielomodelowe pobieranie prognozy pogody
System SHALL pobierać dane pogodowe z Open-Meteo jako głównego szkieletu wielomodelowego (`ecmwf_ifs025`, `icon_seamless`, `gfs_seamless`, z tolerancją braku kolumn), uzupełniane o synop IMGW-PIB oraz — wyłącznie w wariancie `direct` — MET Norway (4 miejsca, `Expires`), z identyfikującym `User-Agent` bez prywatnego e-maila. Wariant `play` MUST NOT łączyć się z `api.met.no`. System MUST NOT zawierać klienta ani opcji nieudokumentowanego API ICM UW (`devmgramapi.meteo.pl`).

#### Scenario: Pomyślne pobranie danych z wielu modeli
- **WHEN** użytkownik otwiera aplikację lub odświeża pogodę dla lokalizacji w Polsce z dostępem do internetu
- **THEN** system pobiera prognozę godzinową i wielodniową (do 7 dni) ze skonfigurowanych źródeł, zapisuje migawkę w lokalnym cache i wyświetla godzinę ostatniej aktualizacji

#### Scenario: Brak kolumn wybranego modelu lub awaria pojedynczego źródła
- **WHEN** jedno ze źródeł danych nie odpowiada albo Open-Meteo pominie kolumny jednego z żądanych modeli dla danej lokalizacji
- **THEN** system SHALL ukończyć ładowanie na podstawie pozostałych dostępnych modeli bez błędu parsowania i wyświetlić etykietę źródła zastępczego (np. „Źródło: Open-Meteo (zastępcze)”) w nagłówku szczegółów prognozy

#### Scenario: Identyfikujący User-Agent
- **WHEN** aplikacja wysyła dowolne żądanie HTTP do źródła danych
- **THEN** nagłówek `User-Agent` ma postać `Pogodnik/<versionName> (+<adres publicznego repozytorium>)` i nie zawiera adresu e-mail

#### Scenario: MET Norway niedostępne w wariancie Google Play
- **WHEN** użytkownik wariantu `play` ma zapisany preferowany model MET Norway (np. z importu ustawień) albo przegląda listę modeli
- **THEN** aplikacja nie wysyła żądań do `api.met.no`, nie pokazuje MET Norway na liście modeli ani w atrybucjach i używa modelu ICON bez etykiety źródła zastępczego

#### Scenario: Migracja zapisanych ustawień i cache po usunięciu ICM
- **WHEN** aplikacja uruchamia się z zapisanymi ustawieniami wskazującymi ICM jako preferowany model, z włączoną dawną flagą ICM albo z migawką zawierającą serię ICM
- **THEN** aplikacja wczytuje dane bez błędu deserializacji, przełącza preferowany model na ICON i pomija serię ICM w migawce

### Requirement: Atrybucje źródeł danych i licencje
System SHALL udostępniać w ustawieniach ekran *O aplikacji / Źródła danych* z wymaganymi atrybucjami wszystkich aktywnych źródeł danych i klikalnymi linkami do tekstów licencji, licencją aplikacji (Apache License 2.0), licencjami bibliotek open-source oraz linkiem do polityki prywatności.

#### Scenario: Podgląd atrybucji w ustawieniach
- **WHEN** użytkownik otwiera sekcję *O aplikacji / Źródła danych*
- **THEN** system wyświetla noty dla IMGW-PIB („Źródłem pochodzenia danych jest Instytut Meteorologii i Gospodarki Wodnej – Państwowy Instytut Badawczy”), Open-Meteo (CC BY 4.0, z dostawcami modeli ECMWF, DWD, NOAA), MET Norway (CC BY 4.0), GIOŚ, PRG (źródło: GUGiK), OpenStreetMap / Nominatim („© OpenStreetMap contributors”, ODbL) oraz — gdy skonfigurowano — OpenRouteService („© openrouteservice by HeiGIT | Data from OpenStreetMap”), listę licencji bibliotek i licencję aplikacji

#### Scenario: Otwarcie tekstu licencji lub polityki prywatności
- **WHEN** użytkownik wybiera odnośnik licencji (np. CC BY 4.0, ODbL 1.0, Apache-2.0) lub polityki prywatności
- **THEN** aplikacja otwiera wskazany dokument w przeglądarce
