# Licencje zasobów i warunki usług

Kod źródłowy Pogodnika jest udostępniony na licencji **Apache License 2.0** (plik [`LICENSE`](LICENSE)).
Ten dokument opisuje pochodzenie i licencje zasobów **wbudowanych w aplikację** (obrazy, dane geograficzne) oraz
warunki usług zewnętrznych, z których aplikacja korzysta w czasie działania. Stan warunków sprawdzono **2026-11-25**.
Teksty regulaminów mogą się zmienić — przed każdym wydaniem warto sprawdzić linki ponownie.

> Ten opis nie jest poradą prawną. Zebrano w nim to, co usługodawcy publikują na swoich stronach.

## 1. Zasoby wbudowane w aplikację

### Tła pogodowe (`app/src/main/res/drawable-nodpi/bg_*.webp`)

| | |
|---|---|
| Liczba plików | 144 (4 style × 9 typów pogody × dzień/noc = 72 obrazy pionowe + 72 kadry poziome dla widżetów) |
| Model | **Z-Image** (Tongyi-MAI, Alibaba) — licencja **Apache-2.0** ([Hugging Face](https://huggingface.co/Tongyi-MAI/Z-Image-Turbo), [GitHub — LICENSE](https://github.com/Tongyi-MAI/Z-Image/blob/main/LICENSE)) |
| Usługa generowania | API [kie.ai](https://kie.ai/z-image) (model `z-image`) |
| Narzędzie | [`tools/backgrounds/generate.py`](tools/backgrounds/generate.py) |
| Prompty, daty, identyfikatory zadań | [`tools/backgrounds/manifest.json`](tools/backgrounds/manifest.json) (klucze `z-image/...`) |
| Obróbka | konwersja do WebP (jakość 80), zmniejszenie, kadr poziomy z dolnej części obrazu |
| Licencja plików w repozytorium | **CC0 1.0** — w zakresie, w jakim autorowi repozytorium przysługują do nich jakiekolwiek prawa ([tekst](https://creativecommons.org/publicdomain/zero/1.0/)) |

Uwagi:

- Licencja modelu Z-Image (Apache-2.0) nie nakłada ograniczeń na wygenerowane obrazy. Regulamin kie.ai
  ([terms of use](https://kie.ai/terms-of-use), aktualizacja 2026-10-26) nie określa praw do wyników generowania —
  nie przypisuje ich usługodawcy i nie wprowadza zakazu ich rozpowszechniania.
- Obrazy przedstawiają wyłącznie ogólne krajobrazy (pola, drzewa, wzgórza, sylwetki miasta) bez osób, znaków
  towarowych i napisów. W wielu jurysdykcjach obrazy wygenerowane maszynowo nie podlegają ochronie autorskiej;
  CC0 ma usunąć wątpliwości po stronie repozytorium.
- Wcześniejsza, prywatna wersja aplikacji używała modelu `nano-banana-2-lite` (Google Gemini przez kie.ai). Te obrazy
  **nie są** częścią publicznego repozytorium: regulamin kie.ai nie określa praw do wyników, a warunki Gemini API
  dodają ograniczenia (m.in. wiek 18+ i płatne API w EOG).

### Granice powiatów (`app/src/main/assets/poland_powiaty_teryt.geojson`)

- Źródło: **Państwowy Rejestr Granic (PRG)**, Główny Urząd Geodezji i Kartografii —
  [geoportal.gov.pl — PRG](https://www.geoportal.gov.pl/pl/dane/panstwowy-rejestr-granic-prg/).
- Warunki: GUGiK podaje, że dane PRG są dostępne bezpłatnie i do dowolnego wykorzystania (podstawa: rozporządzenie
  RM z 16 lipca 2021 r. w sprawie PRG, Dz.U. 2021 poz. 1373). [Regulamin Geoportalu](https://www.geoportal.gov.pl/pl/o-geoportalu/regulamin/)
  (w mocy od 2024-07-08) wymaga podania źródła — aplikacja pokazuje „Granice powiatów: Państwowy Rejestr Granic, źródło: GUGiK”.
- Obróbka: uproszczenie geometrii i pozostawienie kodów TERYT powiatów.

### Ikony i grafika interfejsu

Ikony pogody, ikona aplikacji i pozostałe grafiki wektorowe są oryginalnym dziełem projektu (Apache-2.0).

## 2. Usługi zewnętrzne używane w czasie działania

Aplikacja nie ma własnego serwera — każdy telefon łączy się bezpośrednio z poniższymi usługami.
Nagłówek `User-Agent` ma postać `Pogodnik/<wersja> (+https://github.com/PiotrPolewczak/pogodnik)`.

| Usługa | Do czego | Warunki (sprawdzone 2026-11-25) | Obowiązki, które aplikacja spełnia |
|---|---|---|---|
| **Open-Meteo** (`api.open-meteo.com`, `geocoding-api`, `air-quality-api`) | prognoza modeli ICON, ECMWF IFS, GFS; wyszukiwanie miast; jakość powietrza (zastępczo) | [Terms](https://open-meteo.com/en/terms), [Licence](https://open-meteo.com/en/licence) — darmowe API dla użytku niekomercyjnego (aplikacje bez reklam i subskrypcji); < 10 000 wywołań dziennie / 600 na minutę na IP; dane CC BY 4.0 | atrybucja „Weather data by Open-Meteo.com” z odnośnikiem pod prognozą i w „O aplikacji”; Pogodnik jest bezpłatny, bez reklam i subskrypcji |
| **IMGW-PIB** (`danepubliczne.imgw.pl`) | synop, ostrzeżenia meteorologiczne | [Regulamin udostępniania danych](https://danepubliczne.imgw.pl/) (§5) — dane bezpłatne; obowiązek podania źródła i informacji o przetworzeniu | noty: „Źródłem pochodzenia danych jest Instytut Meteorologii i Gospodarki Wodnej – Państwowy Instytut Badawczy” oraz „Dane … zostały przetworzone” |
| **GIOŚ** (`api.gios.gov.pl/pjp-api/v1`) | pomiary jakości powietrza z najbliższej stacji | [Regulamin](https://powietrze.gios.gov.pl/pjp/content/terms_of_service), [API](https://powietrze.gios.gov.pl/pjp/content/api) — CC BY 4.0; podanie źródła i czasu pomiaru; limity zapytań | „Źródło danych: GIOŚ - EKOINFONET”; lista stacji w pamięci 24 h, pomiary tylko przy odświeżeniu prognozy |
| **Nominatim / OpenStreetMap** (`nominatim.openstreetmap.org`, adres zmienialny) | nazwa miejscowości dla lokalizacji (gdy brak geokodera systemu), wyszukiwanie kodu pocztowego po zatwierdzeniu | [Usage Policy](https://operations.osmfoundation.org/policies/nominatim/), [Copyright](https://www.openstreetmap.org/copyright) — maks. 1 zapytanie/s, identyfikujący User-Agent, pamięć podręczna, bez autouzupełniania, możliwość zmiany serwera bez aktualizacji | „© OpenStreetMap contributors”, ODbL; zapytania tylko na działanie użytkownika, pamięć wyników; adres serwera w Ustawieniach → Zaawansowane |
| **OpenRouteService** (`api.heigit.org`) — opcjonalnie | trasy przejazdu („Pogoda na trasie”) z kluczem **użytkownika** | [Terms of Service](https://account.heigit.org/info/tos), [Plans](https://account.heigit.org/info/plans) — plan Standard bezpłatny dla każdego (Directions 2000/dzień, 40/min); wyniki na CC BY-SA 4.0 | „© openrouteservice by HeiGIT \| Data from OpenStreetMap” na ekranie trasy i w „O aplikacji”; klucz każdego użytkownika osobno, trasy nie są zapisywane ani rozpowszechniane |
| **OSRM** (serwer wskazany przez użytkownika) — opcjonalnie | trasy przejazdu | warunki serwera użytkownika; dane OSM (ODbL) | atrybucja OSM |
| **Windy.com**, **Airly** | mapy radaru, opadów, chmur, wiatru, temperatury i jakości powietrza | [Windy Terms of Use](https://account.windy.com/agreements/windy-terms-of-use) (aktualizacja 2023-09-01); [Airly — warunki mapy](https://airly.org/pl/nota-prawna/warunki-korzystania-mapa-airly/) (w mocy od 2025-07-14) | aplikacja tylko **otwiera stronę serwisu** w przeglądarce (Custom Tabs) ze współrzędnymi w adresie — nie osadza, nie kopiuje i nie przetwarza map; użytkownik korzysta z serwisu na jego warunkach |
| **MET Norway** (`api.met.no`) — tylko wariant `direct` | dodatkowy model prognozy | [Terms of Service](https://api.met.no/doc/TermsOfService) (rewizja 2026-11-05), [Licence](https://api.met.no/doc/License) — CC BY 4.0 / NLOD; aplikacje mobilne powinny łączyć się przez proxy | wariant Google Play (`play`) **nie łączy się** z `api.met.no`; wariant `direct` (pojedynczy użytkownik, sideload) z identyfikującym User-Agent, `Expires`/`If-Modified-Since` i współrzędnymi do 4 miejsc |
| **kie.ai** (`api.kie.ai`) — opcjonalnie, klucz **użytkownika** | tła dla zapisanych miast na zamówienie (modele `nano-banana-2` — domyślny, `nano-banana-2-lite`, `z-image`) | [Terms of use](https://kie.ai/terms-of-use) (aktualizacja 2026-10-26) — nie określa praw do wyników; modele `nano-banana*` (Google Gemini) podlegają też warunkom Gemini API (m.in. 18+), `z-image` — Apache-2.0 | zamknięty szablon promptu bez wolnego tekstu; obrazy zostają na telefonie użytkownika (poza kopią zapasową); „Zgłoś / usuń” przy każdej scenie; prawa i odpowiedzialność za udostępnianie eksportowanych paczek ZIP — po stronie użytkownika i jego konta kie.ai |
| **GitHub Releases** — tylko wariant `direct` | sprawdzanie i pobieranie aktualizacji | [GitHub Terms of Service](https://docs.github.com/site-policy/github-terms/github-terms-of-service) | — |

## 3. Biblioteki

Biblioteki AndroidX (Compose, Material 3, Lifecycle, DataStore, WorkManager, Window, Browser), Kotlin,
kotlinx.coroutines, kotlinx.serialization i OkHttp — wszystkie na licencji Apache License 2.0.
Pełna lista jest w aplikacji: *Ustawienia → O aplikacji*.
