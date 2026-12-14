# Proposal

## Why

Aplikacja **Pogodnik** (`pl.pogodnik`) została pierwotnie zbudowana pod użytek osobisty i w obecnym stanie nie może zostać opublikowana w Google Play ani bezpiecznie wypchnięta jako publiczny projekt open-source (posiada m.in. uprawnienie `REQUEST_INSTALL_PACKAGES` i własny updater OTA, klienta niekomercyjnego/zamkniętego API ICM UW `devmgramapi.meteo.pl`, publiczny serwer demo OSRM `router.project-osrm.org`, osadzone mapy Windy/Airly w `WebView`, brak kontaktu w `User-Agent` dla MET Norway oraz prywatny dziennik `UWAGI-DO-PLANU.md` ze ścieżkami lokalnymi i adresem IP telefonu). Równocześnie użytkownik chce udostępnić projekt jako publiczne open-source na **GitHubie** (Apache License 2.0), przygotować czysty wariant do **Google Play** oraz rozszerzyć kluczową funkcję teł pogodowych `kie.ai` o **tła na zamówienie dla konkretnego miasta**.

## What Changes

- **Dwa warianty dystrybucji (Gradle `productFlavors`):**
  - `play`: 100% darmowy build bez reklam i IAP (warunek darmowego planu Open-Meteo CC BY 4.0), **BREAKING** usunięcie uprawnienia `REQUEST_INSTALL_PACKAGES`, modułu samoaktualizacji OTA oraz uprawnienia `SCHEDULE_EXACT_ALARM` (poranny skrót wyłącznie przez `WorkManager`).
  - `direct`: build do dystrybucji przez GitHub Releases / sideload z zachowaniem modułu OTA (HTTPS + SHA-256 + podpis) oraz opcjonalnego dokładnego alarmu.
- **Legalizacja źródeł danych i usług zewnętrznych (wspólna dla obu wariantów):**
  - **BREAKING** Usunięcie klienta **ICM UW** (`devmgramapi.meteo.pl`) i flagi `experimentalIcmEnabled` z kodu publicznego (z tolerancyjną migracją zapisanych ustawień/cache na `ICON_SEAMLESS`).
  - **BREAKING** Zastąpienie osadzonych map `WebView` (Windy / Airly) otwieraniem wybranych warstw w **Android Custom Tabs** (zastrzeżenia Airly wobec osadzania w aplikacjach; dla obu serwisów jednoznaczna zgodność i aplikacja bez WebView/WebGL).
  - **BREAKING** Usunięcie wywołań publicznego serwera demonstracyjnego OSRM (`router.project-osrm.org`); „Pogoda na trasie” przechodzi na konfigurowalny `RoutingProvider` (**OpenRouteService** z własnym darmowym kluczem użytkownika — BYOK — lub **własny serwer OSRM** pod adresem HTTPS użytkownika).
  - Przełączalny adres serwera geokodowania Nominatim (wymóg Nominatim Usage Policy) przy zachowaniu priorytetu systemowego `Geocoder` i Open-Meteo Geocoding.
  - Identyfikujący `User-Agent` z linkiem do publicznego repo GitHub, bez prywatnego e-maila (`Pogodnik/<versionName> (+https://github.com/<user>/<repo>)`; wymóg MET Norway i OSM), klikalne linki do licencji **CC BY 4.0** / **ODbL 1.0** w „O aplikacji” oraz plik `PRIVACY.md` (GitHub Pages) + dokumentacja odpowiedzi **Data Safety**.
- **Przeniesienie danych przy zmianie podpisu:** eksport/import ustawień, miast i Widget Studio do pliku JSON (SAF, bez kluczy API) — przejście z buildu `debug` na wydanie wymaga odinstalowania aplikacji.
- **Higiena open-source na GitHubie (Apache-2.0):**
  - Dodanie `LICENSE` (Apache License 2.0), `ASSETS-LICENSE.md`, weryfikacja licencji redystrybucji 144 wbudowanych teł WebP (ew. jednorazowa regeneracja modelem o jawnej otwartej licencji), konfiguracja GitHub Actions CI (testy, Roborazzi, lint, `assemblePlayRelease` z kontrolą obecności 144 WebP i braku zakazanych uprawnień) oraz procedura wypchnięcia **czystej historii Git** bez `UWAGI-DO-PLANU.md`.
- **Nowa funkcjonalność: tła pogodowe na zamówienie dla konkretnego miasta (`kie.ai` BYOK + paczki `.zip`):**
  - Własny klucz API `kie.ai` użytkownika (BYOK) przechowywany wyłącznie lokalnie w szyfrowanym magazynie (Android Keystore) — brak zaszytego klucza w APK i repozytorium.
  - Zamknięty szablon promptu (zweryfikowane miasto z listy + wybrany styl + scena pogodowa; brak wolnego pola tekstowego) dla pełnej zgodności z polityką *AI-Generated Content* Google Play.
  - Podgląd **1 próbki (`clear_day`)** przed generowaniem serii, wybór **pakietu 6 scen** (z inteligentnym fallbackiem kategorii) lub **18 scen**, kolejka w tle `WorkManager` z postępem, wznawianiem i ponowieniem pojedynczej sceny.
  - Lokalne skalowanie, konwersja do WebP i kadrowanie poziome `*_w.webp` na urządzeniu; kaskada wyboru tła (miasto → najbliższa scena miasta → styl globalny) spójna dla aplikacji, widżetów i Widget Studio.
  - Bezpieczny import/eksport paczek `.zip` miasta (SAF, ochrona przed Zip Slip) oraz rozszerzenie narzędzia deweloperskiego `tools/backgrounds/generate.py` o `--city` i `--pack`.

## Capabilities

### New Capabilities
- `distribution-and-compliance`: warianty budowania (`play` vs `direct`), zgodność z regulaminami źródeł danych (usunięcie ICM i OSRM demo, konfiguracja OpenRouteService/własnego OSRM, otwieranie map przez Custom Tabs, przełączalny Nominatim, kontaktowy `User-Agent`, atrybucje i linki licencji, polityka prywatności), wymagania Google Play oraz standardy publicznego repozytorium Apache-2.0 i CI.
- `city-custom-backgrounds`: niestandardowe tła pogodowe dla wybranych miast — generowanie na zamówienie w aplikacji przez `kie.ai` (BYOK + Android Keystore, zamknięty szablon promptu, próbka, pakiety 6/18 scen, `WorkManager`, lokalne kadrowanie `*_w.webp`), kaskada wyboru tła dla ekranu głównego i widżetów, import/eksport paczek `.zip` oraz wsparcie w `tools/backgrounds/generate.py`.

### Modified Capabilities
- `weather-data-aggregation`: usunięcie ICM UW (z migracją ustawień i cache), identyfikujący `User-Agent` bez e-maila, atrybucje z linkami licencji, OpenRouteService i licencją Apache-2.0.
- `foldable-weather-ui`: usunięcie osadzonych map WebView na rzecz map w systemowej karcie przeglądarki (Custom Tabs).
- `driver-route-weather`: trasowanie wyłącznie przez dostawcę skonfigurowanego przez użytkownika (OpenRouteService BYOK lub własny OSRM) zamiast serwera demo OSRM.
- `location-and-cities`: zmienialny adres serwera Nominatim.
- `self-hosted-updates`: aktualizacje OTA wyłącznie w wariancie Direct.
- `weather-alerts-and-notifications`: dokładna godzina porannego skrótu wyłącznie w wariancie Direct.

## Impact

- **Konfiguracja budowania i manifesty:** `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, nowe zestawy źródeł `app/src/play/` i `app/src/direct/`, nowa zależność `androidx.browser:browser` (Custom Tabs) oraz szyfrowanie klucza (Android Keystore).
- **Warstwa danych i sieci:** usunięcie `data/icm/IcmClient.kt`; refaktor `data/route/` (`RoutingProvider`: `OpenRouteServiceClient` + konfigurowalny `OsrmClient`); aktualizacja `HttpJsonClient` (`User-Agent`), `NominatimClient` (konfigurowalny URL), `DefaultWeatherRepository` (usunięcie ICM z modelu).
- **Warstwa UI i widżetów:** refaktor `ui/map/MapScreen.kt` (Custom Tabs), rozszerzenie `ui/route/RouteScreen.kt` i `ui/settings/` (konfiguracja dostawcy tras, zarządzanie tłami miast i kluczem `kie.ai`), aktualizacja `ui/about/` (klikalne linki licencji, warunkowa sekcja OTA tylko w `direct`), nowy moduł `data/backgrounds/` + `work/CityBackgroundWorker.kt` + integracja kaskady teł w `WeatherBackdrop`, `WeatherWidgetRenderer` i `StudioRenderer`.
- **Narzędzia i repozytorium:** `tools/backgrounds/generate.py` (`--city`, `--pack`), `LICENSE` (Apache-2.0), `ASSETS-LICENSE.md`, `PRIVACY.md`, `.github/workflows/ci.yml`, aktualizacja `README.md`.
