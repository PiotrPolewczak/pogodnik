# Design

## Context

Projekt **Pogodnik** (`pl.pogodnik`) ma działającą implementację Etapów 0–6 z change'a `pogoda-fold6-app` (122 testy jednostkowe, 29 wzorców Roborazzi, 144 wbudowane tła WebP w 4 stylach, widżety ekranu startowego, Widget Studio, alerty, poranny skrót, trasa Google Maps i OTA). Zob. `proposal.md` (sekcja *Why*) dla uzasadnienia legalizacji pod **GitHub Open-Source (Apache-2.0)** i **Google Play** oraz dodania **teł na zamówienie z danego miasta**.

Zatwierdzone decyzje produktowe użytkownika (2026-11-25):
1. Licencja kodu: **Apache License 2.0**.
2. Mapy: **Android Custom Tabs** (Windy / Airly otwierane w nakładce przeglądarki).
3. Pogoda na trasie: **OpenRouteService (BYOK)** + opcja **własnego serwera OSRM** (usunięcie publicznego serwera demo OSRM).
4. GitHub: **czysta historia publikacyjna** bez roboczego `UWAGI-DO-PLANU.md`.

## Goals / Non-Goals

**Goals:**
- Dwa spójne warianty budowania (`play` i `direct`) ze wspólnym kodem rdzenia i automatyczną weryfikacją granic uprawnień w CI.
- 100% zgodności z regulaminami używanych API (Open-Meteo niekomercyjne CC BY 4.0, MET Norway CC BY 4.0 + kontakt w UA — tylko `direct`, IMGW-PIB, GIOŚ, GUGiK PRG, OpenRouteService/self-hosted OSRM, Nominatim z przełączalnym URL, Windy/Airly przez Custom Tabs).
- Bezpieczny, oszczędny kredytowo i odporny na przerwanie generator teł miast w aplikacji (`kie.ai` BYOK) z zamkniętym szablonem promptu, lokalnym kadrowaniem `*_w.webp` oraz importem/eksportem `.zip`.
- Pełne zachowanie obecnych zasad architektury: ręczne DI (`AppContainer`), brak Google Play Services, brak telemetrii, działanie offline.

**Non-Goals:**
- Monetyzacja (reklamy, subskrypcje, IAP) — wyłączona świadomie, aby pozostać na darmowym planie Open-Meteo (CC BY 4.0 non-commercial).
- Własny backend / serwer proxy do generowania teł `kie.ai` ani płatny hosting OSRM w tym etapie.
- Natywna mapa kafelkowa (OSM/WMS) — odłożona poza ten change (Custom Tabs wystarczy na start).
- Publiczna „Galeria gotowych paczek miast” w GitHub Releases — zaprojektowany format `.zip` pozwala dodać ją w kolejnym kroku bez zmian w formacie danych, ale samo hostowanie galerii nie wchodzi w zakres Fazy 1–2.

## Decisions

### 1. Podział `productFlavors`: `play` vs `direct`
- **Decyzja:** W `app/build.gradle.kts` dodajemy `flavorDimensions += "distribution"` oraz flavory `play` i `direct` (ten sam `applicationId = "pl.pogodnik"`, aby użytkownik mógł zachować jedną tożsamość aplikacji, albo opcjonalny `applicationIdSuffix = ".direct"` wyłącznie do równoległych testów — domyślnie bez sufiksu).
- **Podział źródeł:**
  - `src/main/`: cała logika domenowa, pogodowa, UI, widżety, tła miast; `AndroidManifest.xml` **bez** `REQUEST_INSTALL_PACKAGES` i **bez** `SCHEDULE_EXACT_ALARM`.
  - `src/direct/`: własny `AndroidManifest.xml` dokładający `REQUEST_INSTALL_PACKAGES` i `SCHEDULE_EXACT_ALARM`, implementacja `DistributionModule` dostarczająca `UpdateRepository`, `ApkInstaller`, `InstallStatusReceiver`, `UpdateSection` oraz przełącznik dokładnego alarmu w `AlertSettings` i obsługę `AlarmManager` w `MorningBriefScheduler`.
  - `src/play/`: `DistributionModule` bez OTA (sekcja „O aplikacji” pokazuje wyłącznie wersję, historię zmian z `changelog.json` i link do strony aplikacji/repozytorium) oraz `MorningBriefScheduler` korzystający wyłącznie z `WorkManager` (`exactAlarmSupported = false`).
- **`SCHEDULE_EXACT_ALARM` w `play`:** pominięte jako świadoma ostrożność pod recenzję aplikacji pogodowej — polityka Google Play twardo ogranicza `USE_EXACT_ALARM`, a `SCHEDULE_EXACT_ALARM` nadawane przez użytkownika jest dopuszczalne; w `play` poranny skrót działa przez WorkManager (±15 min).
- **Alternatywy odrzucone:** Jedna flaga `BuildConfig` bez rozdzielenia manifestów — nie usuwa uprawnień ze scalonego `AndroidManifest.xml` i nie przejdzie automatycznej kontroli Google Play.

### 2. Usunięcie ICM UW i bezpieczna migracja DataStore/cache
- **Decyzja:** Usuwamy `data/icm/IcmClient.kt`, fixtures `icm_*.json` oraz pozycję `ICM_UM` z `WeatherModelId` i UI. W `DataStoreSettingsRepository` i `DefaultWeatherRepository` (deserializacja JSON) `WeatherModelId` nadal parsuje się tolerancyjnie — nieznana wartość `ICM_UM` w starym DataStore / pliku migawki mapuje się na `ICON_SEAMLESS` (lub pomija nieznaną serię w `modelSeries`), dzięki czemu aktualizacja aplikacji nie wymaga czyszczenia danych.

### 3. Mapy przez Android Custom Tabs
- **Decyzja:** Dodajemy lekką zależność `androidx.browser:browser` (Apache-2.0, bez GMS). `MapScreen` zachowuje selektor warstw (`Radar`, `Opad`, `Chmury`, `Wiatr`, `Temperatura`, `Smog Airly`) oraz opis i atrybucję, ale zamiast `AndroidView(WebView)` otwiera `MapUrls.forLayer(layer, point)` przez `CustomTabsIntent` (z kolorem paska dopasowanym do motywu i bezpiecznym fallbackiem `Intent(ACTION_VIEW)` gdy na urządzeniu brak przeglądarki wspierającej Custom Tabs).
- **Weryfikacja URL:** dla Airly i Windy kierujemy użytkownika na standardowe adresy webowe (`https://www.windy.com/...` lub `embed2.html` otwarty w przeglądarce — lepiej standardowy `https://www.windy.com/?<overlay>,<lat>,<lon>,<zoom>` oraz `https://airly.org/map/pl/#<lat>,<lon>,<zoom>`, które w Custom Tabs mają pełny natywny interfejs mobilny).
- **Uzasadnienie:** Airly zastrzega użycie swojej mapy w aplikacjach zewnętrznych; Windy udostępnia oficjalny widżet do osadzania, ale otwarcie obu serwisów w Custom Tabs daje jednolitą, jednoznaczną zgodność z ich warunkami, zachowuje ich interfejs i oznaczenia, a aplikacja pozbywa się WebView/WebGL (pamięć, `destroy()`, ryzyko recenzji).
- **Alternatywy odrzucone:** Pozostawienie `WebView` dla Windy i Custom Tabs tylko dla Airly — dwa mechanizmy zamiast jednego, bez realnej korzyści dla użytkownika.

### 4. Routing trasy: `RoutingProvider` (OpenRouteService BYOK + własny OSRM)
- **Decyzja:** Zastępujemy twardą zależność `OsrmClient(baseUrl = "https://router.project-osrm.org/")` interfejsem `RoutingProvider` z dwiema implementacjami:
  1. **`OpenRouteServiceClient`:** POST `https://api.heigit.org/openrouteservice/v2/directions/driving-car/geojson` (dawny host `api.openrouteservice.org` zwraca 410 Gone) z nagłówkiem `Authorization: <userApiKey>` (geometria GeoJSON + kroki z `way_points` i czasami; darmowe konto ORS daje 2000 zapytań/dzień na użytkownika).
  2. **`OsrmClient` (self-hosted):** dotychczasowy klient, ale bez domyślnego serwera demo — przyjmuje wyłącznie adres HTTPS skonfigurowany przez użytkownika (walidacja `isHttps`).
- **Przechowywanie klucza ORS:** w tym samym zaszyfrowanym magazynie lokalnym (Android Keystore), co klucz `kie.ai`, wyłączonym z backupu (`data_extraction_rules.xml` / `backup_rules.xml`).
- **Atrybucja:** przy OpenRouteService ekran trasy i „O aplikacji” pokazują „© openrouteservice by HeiGIT | Data from OpenStreetMap”; darmowy plan ORS dopuszcza użycie komercyjne i niekomercyjne w limitach konta (do potwierdzenia linkiem z datą w `ASSETS-LICENSE.md`); geometria tras używana ulotnie, bez redystrybucji.
- **Brak konfiguracji:** `RoutePlanResult.Reason.ROUTING_NOT_CONFIGURED` z czytelnym przyciskiem otwierającym konfigurację w ustawieniach trasy.

### 5. Szyfrowany magazyn kluczy użytkownika (`SecretStore` na Android Keystore)
- **Decyzja:** Zamiast porzuconego `androidx.security:security-crypto` (deprecated), implementujemy prosty, ~60-liniowy, w pełni audytowalny `SecretStore` na standardowym API Androida: klucz symetryczny `AES/GCM/NoPadding` (256-bit) generowany w `AndroidKeyStore` (`KeyGenParameterSpec`), szyfrowane bajty (IV 12 B + ciphertext) zapisywane w osobnym pliku `filesDir/secrets/keys.bin` poza kopią zapasową: reguły `data_extraction_rules.xml` i `backup_rules.xml` są białą listą (`<include path="datastore/">`), a lint zabrania `<exclude>` dla ścieżek spoza `include` — test `SecretStoreTest` pilnuje, że `secrets/` i `city-backgrounds/` nigdy nie trafią na listę. Plik nieodszyfrowywalny (np. przywrócony na innym urządzeniu) jest traktowany jak pusty i usuwany.
- **Zaleta:** zero zewnętrznych bibliotek deprecated, pełna kontrola, działanie od API 33+, zero wycieku kluczy do backupu Google/Samsung Smart Switch.

### 6. Moduł „Tła na zamówienie z danego miasta” (`data/backgrounds/` + `work/CityBackgroundWorker.kt`)
- **Struktura plików na dysku:**
  ```
  filesDir/city-backgrounds/<safeCityId>/<style>/
    manifest.json        # cityId, cityName, style, packType (BASIC_6/FULL_18), createdAt, scenes: Map<sceneKey, SceneMeta>
    bg_clear_day.webp
    bg_clear_day_w.webp
    ...
  ```
  Katalog `city-backgrounds/` wykluczony z backupu chmurowego (duże binaria, można wyeksportować ręcznie jako `.zip`).
- **Zamknięty szablon promptu (`CityPromptBuilder`):**
  - Wyłącznie czyste funkcje deterministyczne (łatwe do testowania jednostkowego):
  - Wejście: `cityName`, `region`, `countryCode`, `style`, `category`, `isDay`.
  - Prompt: pozytywny opis (bez list zakazów, które w `nano-banana-2-lite` powodowały mozaikę na niebie — lekcja z zad. 3.5/3.7) wskazujący rozpoznawalną, charakterystyczną panoramę / sylwetkę wskazanego miasta na dolnej 1/3 kadru i czyste niebo w górnych 2/3 kadru.
  - Zero dowolnego tekstu od użytkownika → brak wektora prompt-injection i prostsza zgodność z Google Play *AI-Generated Content Policy*.
- **Klient `KieAiClient` (`data/backgrounds/KieAiClient.kt`):**
  - Ten sam protokół HTTPS co w `tools/backgrounds/generate.py`: `GET /api/v1/chat/credit`, `POST /api/v1/jobs/createTask` (`aspect_ratio = "9:16"`), polling `GET /api/v1/jobs/recordInfo?taskId=...` z backoffem 3 s → 10 s (limit ~3 min/obraz), pobranie obrazu wynikowego z weryfikacją HTTPS.
  - Lokalne przetwarzanie na `Dispatchers.IO`: dekodowanie `BitmapFactory` z `inSampleSize` (bez OOM), skalowanie do wys. ≤ 1440 px, zapis `WEBP_LOSSY` (q=80), wycięcie kadru `*_w.webp` (`cropH = round(w / 1.6)`, `bottom = round(h * 0.94)`), natychmiastowe `bitmap.recycle()`.
- **Kaskada wyboru tła (`BackgroundResolver`):**
  - Zwraca `sealed interface ResolvedBackground { data class Resource(@DrawableRes val id: Int); data class LocalFile(val file: File) }`.
  - Kolejność:
    1. Plik dla `(cityId, style, category, isDay)` (lub `*_w.webp` gdy `wide = true`),
    2. Jeśli brak w katalogu miasta, ale miasto ma przynajmniej 1 scenę w tym stylu → tabela najbliższego zastępnika (np. `PARTLY_CLOUDY`/`FOG` → `OVERCAST`, `DRIZZLE`/`THUNDERSTORM` → `RAIN`, `FREEZING_PRECIP` → `SNOW`, a przy braku pory dnia → odpowiednik przeciwnej pory dnia tylko w ostateczności, lepiej zachować porę dnia: `*_day` → `overcast_day`/`clear_day`, `*_night` → `overcast_night`/`clear_night`),
    3. Fallback na wbudowane `BackgroundStyles.resource(context, style, category, isDay, wide)`.
- **Wyświetlanie tła z dysku w aplikacji i widżetach:**
  - **Compose (`WeatherBackdrop`):** dla `LocalFile` asynchroniczne dekodowanie `ImageBitmap` na `Dispatchers.IO` z małym LRU cache w pamięci (np. 4 ostatnie obrazy), z tym samym `Crossfade`, `Alignment.BottomCenter` i gradientem kontrastu.
  - **Widżety (`WeatherWidgetRenderer` / `StudioRenderer`):** przed pełną implementacją wykonujemy krótki **Spike widżetowy na Fold 6 (One UI 9)** porównujący:
    - opcję A: `FileProvider` (`setImageViewUri(R.id.widget_bg, contentUri)` + `grantUriPermission` dla pakietu domyślnego launchera) — zero bitmapy w paczce Bindera,
    - opcję B: przeskalowana bitmapa `RGB_565` (np. `512×320 px` = ~328 KB, jedna współdzielona instancja w `BitmapPool` dla wszystkich wariantów rozmiaru w `RemoteViews(Map<SizeF, RemoteViews>)`) — działa na każdym launcherze bez problemów z uprawnieniami URI po restarcie!
    - *Pomiar w spike'u:* rozmiar `Parcel` całego `RemoteViews(Map<SizeF, RemoteViews>)` z tłem — czy bitmapa jest współdzielona między wariantami rozmiaru (wspólny `BitmapCache`), czy kopiowana per `SizeF` (wtedy budżet ×liczba rozmiarów).
    - *Wstępna rekomendacja:* opcja B (`RGB_565`, ≤ 512×320 px ≈ 328 KB w `BitmapPool`) jest znacznie bardziej niezawodna na One UI 9 i innych launcherach (brak wygasających uprawnień `FileProvider` po restarcie launchera), a `328 KB` + ikony (< 200 KB) nadal daje < 600 KB (bezpiecznie poniżej limitu pamięci bitmap `RemoteViews`). Spike na Fold 6 zweryfikuje to ostatecznie.
- **Kolejka `WorkManager` (`CityBackgroundWorker`):**
  - Unikalna praca per `(cityId, style)` (`ExistingWorkPolicy.KEEP`), `NetworkType.CONNECTED`, `ForegroundInfo` z powiadomieniem postępu (`Wygenerowano X z Y`), dane postępu przez `setProgressAsync`.
  - Każda ukończona scena jest atomowo dopisywana do `manifest.json` — po przerwaniu wznowienie pomija sceny już obecne na dysku.
- **Import / eksport `.zip` (`CityBackgroundArchive`):**
  - Bezpieczne rozpakowanie: sprawdzenie `canonicalPath.startsWith(targetDir.canonicalPath + File.separator)` (ochrona przed *Zip Slip*), limit maks. 40 plików i 15 MB po rozpakowaniu, akceptacja wyłącznie nazw pasujących do `^bg_[a-z_]+_(day|night)(_w)?\.webp$` oraz `manifest.json`. Jeśli paczka nie zawiera `*_w.webp`, importer dogeneruje je lokalnie z plików pionowych.

### 7. Publikacja na GitHubie (czysta historia) i weryfikacja licencji bazowych teł
- **Licencja wbudowanych 144 teł WebP (rozstrzygnięte 2026-11-25):** regulamin `kie.ai` (aktualizacja 2026-10-26) nie określa praw do wygenerowanych obrazów, a warunki Gemini API (model `nano-banana`) dokładają ograniczenia (18+, użycie „profesjonalne”, płatne API w EOG). `FLUX.1 [schnell]` nie jest dostępny w `kie.ai`, więc bazowe 4 style (72 obrazy + 72 kadry widżetów) regenerujemy modelem **`z-image`** (Tongyi-MAI Z-Image, Apache-2.0 — sprawdzone w repozytorium źródłowym i na Hugging Face) skryptem `tools/backgrounds/generate.py --model z-image`; pochodzenie i prompty opisuje `ASSETS-LICENSE.md` + `tools/backgrounds/manifest.json`. Z-Image wymaga promptu bez frazy o „tle aplikacji” (rysował ramkę telefonu), ze sceną na początku i jawnym „not a photograph” dla stylów ilustracyjnych.
- **MET Norway tylko w `direct` (2026-11-25):** regulamin `api.met.no` (rewizja 2026-11-05) zaleca, by aplikacje mobilne nie łączyły się z API bezpośrednio, lecz przez własne proxy. Publiczna wersja nie ma serwera, więc `BuildConfig.MET_NORWAY_ENABLED = false` w `play` usuwa klienta z `AppContainer`, model z listy wyboru i atrybucję; zapisany wybór MET (np. z importu) działa jak ICON. Wariant `direct` (sideload, pojedynczy użytkownik) zachowuje MET.
- **Czysta historia Git:** w lokalnym repo roboczym można zachować pełną historię deweloperską; do wypchnięcia na publiczny GitHub tworzymy gałąź publikacyjną (orphan commit lub oczyszczona kopia) bez `UWAGI-DO-PLANU.md`, bez `PLAN-PUBLICZNA-WERSJA.md` (opcjonalnie) i z docelowym `git user.name` / `git user.email`.

### 8. Eksport/import ustawień (`SettingsArchive`)
- **Decyzja:** plik JSON z polem `formatVersion`, zawierający `AppSettings`, listę miast (z kolejnością i aktywnym miastem) oraz stan Widget Studio (definicje + przypisanie `appWidgetId` pomijane, bo identyfikatory widżetów nie przetrwają reinstalacji). Zapis/odczyt przez SAF (`CreateDocument`/`OpenDocument`), bez nowych uprawnień. Dekodowanie tolerancyjne (`ignoreUnknownKeys`, nieznane enumy → wartości domyślne), wynik importu raportuje pominięte elementy. Klucze z `SecretStore` nigdy nie trafiają do pliku.
- **Dlaczego przed flavorami:** obecna instalacja na Foldzie jest podpisana kluczem debug; wydania `play`/`direct` z kluczem release nie zaktualizują jej — eksport musi być dostępny w wersji instalowanej jeszcze przed przejściem.

## Risks / Trade-offs

- **[Risk] Odrzucenie w Google Play przez pozostałości uprawnień lub `WebView`/AI policy** → **Mitigation:** automatyczny test weryfikujący scalony manifest `playRelease` (zakaz `REQUEST_INSTALL_PACKAGES` i `SCHEDULE_EXACT_ALARM`), pełne usunięcie `WebView` i ICM, zamknięty szablon promptu bez wolnego pola tekstowego oraz przycisk usuwania/zgłaszania obrazów AI.
- **[Risk] Rozmiar bitmapy tła miasta w `RemoteViews` na One UI 9** → **Mitigation:** krótki spike na Fold 6 przed wyborem między `RGB_565` w `BitmapPool` a `FileProvider`, plus test jednostkowy budżetu pamięci bitmap w `WidgetTest`.
- **[Risk] Koszt kredytów użytkownika w `kie.ai` przy błędach sieci lub niezadowalającym stylu** → **Mitigation:** obowiązkowy krok 1 próbki (`clear_day`, ~4 kr.) z podglądem przed serią, domyślny pakiet 6 scen (~24 kr.), zapisywanie każdej sceny od razu i wznawianie tylko brakujących scen.
- **[Risk] Zmiana modelu bazowego w `kie.ai` / chwilowa niedostępność API** → **Mitigation:** model konfigurowalny w jednym miejscu w `KieAiClient`, czytelne błędy (brak kredytów, niepoprawny klucz, timeout) bez utraty już pobranych obrazów.
- **[Risk] Open-Meteo CC BY 4.0 zabrania monetyzacji na darmowym planie** → **Mitigation:** twarda zasada w `proposal.md` i `README.md`: brak reklam, IAP i opłat w wydaniu Google Play; gdyby kiedyś pojawiła się monetyzacja, wymagany jest najpierw zakup planu komercyjnego Open-Meteo.

## Migration Plan

1. **Kolejność względem `pogoda-fold6-app`:** po domknięciu i zarchiwizowaniu `pogoda-fold6-app` (zad. `10.1`) lub niezależnie na nowej gałęzi roboczej wdrażamy **Fazę 1 (Etap A + B: legalizacja + GitHub)**, a następnie **Fazę 2 (Etap C: tła miast)**.
2. **Migracja danych na telefonie użytkownika:** obecny build `debug` (klucz debug) nie może zostać zaktualizowany do `direct`/`play` (klucz release) — Android odrzuci aktualizację z innym certyfikatem. Procedura: w wersji `debug` z zadaniem eksportu (1.1) wyeksportować dane → odinstalować → zainstalować wydanie → zaimportować plik → ponownie dodać widżety. Nieobsługiwany `ICM_UM` przechodzi na `ICON_SEAMLESS` (w imporcie i w odczycie istniejących danych); `SecretStore` tworzy nowy katalog `filesDir/secrets/`.
3. **Rollback:** warianty `play` i `direct` nie naruszają formatu `weather-cache` ani `studio_state_json`; w razie problemu z lokalnym tłem miasta `BackgroundResolver` natychmiast cofa się do wbudowanego stylu WebP.
