# Pogodnik

[![CI](https://github.com/PiotrPolewczak/pogodnik/actions/workflows/ci.yml/badge.svg)](https://github.com/PiotrPolewczak/pogodnik/actions/workflows/ci.yml)

Polska aplikacja pogodowa na Androida (13+), projektowana pod składane telefony — od wąskiego ekranu zewnętrznego
po szeroki ekran główny Galaxy Z Fold. Bezpłatna, bez reklam, kont i analityki; prognozy pochodzą z otwartych,
publicznych źródeł danych. Usługi wymagające klucza (trasy OpenRouteService, tła miast z kie.ai) są opcjonalne
i działają wyłącznie z własnym kluczem użytkownika.

## Zrzuty ekranu

Ekran główny rozłożonego telefonu (Kraków) i ekran zewnętrzny:

<p>
  <img src="docs/screenshots/ekran-glowny-rozlozony.png" alt="Ekran główny na rozłożonym telefonie: bieżąca pogoda, 24 godziny, kolejne dni, wiatr, ciśnienie i jakość powietrza" width="62%">
  <img src="docs/screenshots/ekran-zewnetrzny.png" alt="Ekran główny na wąskim ekranie zewnętrznym" width="30%">
</p>

| Ostrzeżenie IMGW | Porównanie modeli |
|---|---|
| ![Ostrzeżenie IMGW przed opadami marznącymi we Wrocławiu](docs/screenshots/ostrzezenie-imgw.png) | ![Porównanie prognoz ICON, ECMWF, GFS i MET Norway z rozrzutem](docs/screenshots/porownanie-modeli.png) |

| Pogoda na trasie | Ustawienia |
|---|---|
| ![Pogoda na trasie Kraków → Zakopane z prognozą na godzinę przejazdu](docs/screenshots/pogoda-na-trasie.png) | ![Ustawienia wyglądu: motywy, ikony i tła pogodowe](docs/screenshots/ustawienia.png) |

## Funkcje

- Prognoza godzinowa i na 7 dni z modeli **ICON, ECMWF IFS i GFS** (Open-Meteo) z trybem scalonym i porównaniem modeli;
  obserwacje ze stacji synoptycznych **IMGW-PIB**.
- **Ostrzeżenia meteorologiczne IMGW** dopasowane do powiatu, z powiadomieniami; poranny skrót pogody.
- **Jakość powietrza** z najbliższej stacji GIOŚ (zastępczo Open-Meteo Air Quality).
- Widżety (4 rozmiary + układy z **Widget Studio**), karta pogody na ekranie blokady.
- **Pogoda na trasie** — prognoza wzdłuż przejazdu (OpenRouteService z własnym darmowym kluczem albo własny serwer OSRM).
- Mapy radaru, opadów, chmur, wiatru, temperatury i jakości powietrza (Windy.com, Airly) w karcie przeglądarki.
- Motywy (jasny, ciemny, OLED, niebieski, mono), zestawy ikon, ilustrowane tła pogodowe w 4 stylach,
  tryb wysokiej czytelności; eksport i import ustawień.
- **Tła dla zapisanych miast** (opcjonalnie): obrazy AI generowane przez kie.ai na koncie i z kluczem użytkownika
  (zamknięty opis sceny, bez wolnego tekstu), import i eksport paczek `.zip`, zgłaszanie i usuwanie obrazu w aplikacji.

## Warianty

| Wariant | Dystrybucja | Różnice |
|---|---|---|
| `play` | Google Play | aktualizacje przez sklep; bez `SCHEDULE_EXACT_ALARM`; bez MET Norway (regulamin api.met.no wymaga proxy dla aplikacji mobilnych) |
| `direct` | [GitHub Releases](https://github.com/PiotrPolewczak/pogodnik/releases) | aktualizacje w aplikacji (`update.json` z wydania), opcjonalnie dokładne alarmy, dodatkowy model MET Norway |

## Budowanie i testy

Wymagania: JDK 17+ (CI używa 21), Android SDK z platformą 37.

```sh
./gradlew :app:assembleDirectDebug                                  # APK do testów
./gradlew :app:testPlayDebugUnitTest :app:testDirectDebugUnitTest   # testy jednostkowe (JVM, Robolectric)
./gradlew :app:verifyRoborazziPlayDebug                             # zrzuty ekranów (wzorce w app/src/test/screenshots/)
./gradlew :app:recordRoborazziDirectDebug                           # ponowne nagranie wzorców po zmianie UI
./gradlew :app:lintPlayDebug
./gradlew :app:assemblePlayRelease   # + kontrole: zakazane uprawnienia, komplet teł WebP, brak klucza deweloperskiego
```

To samo uruchamia [CI](.github/workflows/ci.yml) przy każdym pushu i pull requeście.

- **Podpis wydań:** skopiuj `keystore.properties.example` do `keystore.properties` (plik w `.gitignore`); bez niego
  powstaje niepodpisany APK.
- **Klucz OpenRouteService dewelopera (opcjonalnie):** plik `.ors_api_key` w katalogu głównym (w `.gitignore`) trafia
  wyłącznie do buildów **debug** jako domyślny klucz tras; zadania `verify<Wariant>HasNoDevKeys` przerywają build
  wydania, który by go zawierał. Użytkownicy wpisują własny klucz w *Ustawienia › Trasy*.
- **Tła pogodowe** generuje narzędzie deweloperskie [`tools/backgrounds/generate.py`](tools/backgrounds/generate.py)
  (model Z-Image przez API kie.ai, klucz w `.kei_api_key` / `KIE_API_KEY`) — klucz dewelopera nie trafia do aplikacji.
  Aplikacja łączy się z kie.ai tylko przy tłach dla miast, z kluczem wpisanym przez użytkownika.

## Struktura

- `app/src/main/java/pl/pogodnik/` — `data/<źródło>` (klienci API z wstrzykiwanym adresem bazowym), `domain`,
  `ui/<ekran>`, `widget`, `work`, `distribution` (różnice wariantów), kod OTA w `app/src/direct/`.
- `openspec/specs/` — wymagania (OpenSpec); `openspec/changes/` — zmiany w toku.

## Dane, licencje i prywatność

- Kod: [Apache License 2.0](LICENSE).
- Źródła danych, warunki usług i pochodzenie wbudowanych zasobów: [`ASSETS-LICENSE.md`](ASSETS-LICENSE.md).
  Atrybucje są też w aplikacji: *Ustawienia › O aplikacji*.
- [Polityka prywatności](PRIVACY.md) — aplikacja nie ma serwera i nie zbiera danych o użytkownikach.

## Pogoda na ekranie blokady (Fold 6, One UI 9)

Natywny edytor ekranu blokady One UI 9 nie pozwala dodać widżetów aplikacji firm trzecich (sprawdzone na urządzeniu).
Pogodę na blokadzie pokazuje więc **cicha karta powiadomienia**:

1. W aplikacji: **Ustawienia › Ekran blokady › Karta pogody na ekranie blokady** — włącz i zezwól na powiadomienia.
2. Karta jest cicha (bez dźwięku i wibracji), widoczna publicznie na blokadzie i odświeżana razem z prognozą
   (aplikacja, widżety, praca w tle). Odsunięta gestem wraca przy kolejnym odświeżeniu.
3. Aby na blokadzie była widoczna treść, a nie tylko ikona: **Ustawienia telefonu › Ekran blokady i AOD ›
   Powiadomienia** — wybierz styl ze **szczegółami** i upewnij się, że powiadomienia Pogodnika nie są ukryte.
4. Przycisk **Ustawienia powiadomienia karty** w aplikacji otwiera ustawienia kanału „Karta pogody”
   (np. wyłączenie plakietki albo zmiana sposobu wyświetlania).

Karta zawiera: miasto, temperaturę i opis, zakres dnia, temperaturę odczuwalną, ostrzeżenie IMGW, najbliższe godziny
i kolejne dni. Dotknięcie otwiera aplikację.
