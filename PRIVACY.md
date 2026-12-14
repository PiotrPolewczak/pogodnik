# Polityka prywatności — Pogodnik

*Obowiązuje od: 2026-11-25 · aplikacja: Pogodnik (`pl.pogodnik`) · kod źródłowy: <https://github.com/PiotrPolewczak/pogodnik>*

Pogodnik to bezpłatna aplikacja pogodowa o otwartym kodzie. **Nie ma kont użytkowników, reklam, analityki,
raportowania awarii ani własnego serwera.** Autor aplikacji nie otrzymuje żadnych danych o użytkownikach.

## Jakie dane opuszczają telefon i dokąd trafiają

Aplikacja łączy się bezpośrednio (szyfrowanym HTTPS) z publicznymi usługami danych. Każda z nich otrzymuje adres IP
telefonu i nagłówek `User-Agent` z nazwą i wersją aplikacji oraz dodatkowo:

| Usługa | Co otrzymuje | Kiedy |
|---|---|---|
| Open-Meteo (Szwajcaria) | współrzędne miejsca prognozy; tekst wpisany w wyszukiwarkę miast | przy odświeżaniu prognozy i wyszukiwaniu miasta |
| IMGW-PIB (Polska) | nic poza zapytaniem o publiczne dane (bez współrzędnych) | przy odświeżaniu prognozy |
| GIOŚ (Polska) | numer najbliższej stacji pomiarowej (bez współrzędnych) | przy odświeżaniu jakości powietrza |
| Nominatim / OpenStreetMap (lub serwer wskazany w ustawieniach) | współrzędne zaokrąglone do ok. 100 m; wpisany kod pocztowy | gdy system nie poda nazwy miejscowości dla lokalizacji; przy wyszukiwaniu kodu pocztowego |
| Geokoder systemu Android (np. usługi Google) | współrzędne lokalizacji | przy ustalaniu nazwy miejscowości |
| OpenRouteService (HeiGIT, Niemcy) lub własny serwer OSRM — **tylko gdy włączysz trasy** | współrzędne punktów trasy; Twój klucz API OpenRouteService | przy wyznaczaniu trasy |
| Windy.com, Airly — **tylko gdy otworzysz mapę** | współrzędne widoku mapy (w adresie strony otwieranej w przeglądarce) | po dotknięciu warstwy mapy; dalej obowiązuje polityka prywatności serwisu |
| MET Norway — **tylko wariant spoza Google Play** | współrzędne zaokrąglone do 4 miejsc po przecinku | przy odświeżaniu prognozy |
| GitHub — **tylko wariant spoza Google Play** | zapytanie o plik z informacją o nowej wersji | przy sprawdzaniu aktualizacji |
| kie.ai — **tylko gdy sam podasz klucz i zlecisz tła dla miast** | nazwa zapisanego miasta z regionem i krajem w gotowym opisie sceny (bez współrzędnych); Twój klucz API kie.ai | przy sprawdzaniu salda i generowaniu teł; obrazy powstają na Twoim koncie kie.ai według [regulaminu kie.ai](https://kie.ai/terms-of-use) i warunków wybranego modelu |

Usługi te przetwarzają dane według własnych polityk prywatności (linki: [`ASSETS-LICENSE.md`](ASSETS-LICENSE.md)).
Pogodnik nie wysyła im identyfikatorów urządzenia, kontaktów, plików ani innych danych osobowych.

## Lokalizacja

- Uprawnienie do lokalizacji jest **opcjonalne** — bez niego możesz dodać miasta ręcznie.
- Lokalizacja jest odczytywana tylko wtedy, gdy aplikacja jej potrzebuje do pokazania pogody „w miejscu, gdzie
  jesteś”. Aplikacja **nie prosi o dostęp do lokalizacji w tle**.
- Współrzędne służą wyłącznie do pobrania prognozy, nazwy miejscowości i ostrzeżeń dla powiatu. Nie są nigdzie
  gromadzone poza telefonem.

## Dane zapisane na telefonie

- Ustawienia, lista miast, układy widżetów i pamięć podręczna prognoz są zapisane wyłącznie w pamięci aplikacji.
- Klucze API OpenRouteService i kie.ai (jeśli je podasz) są zaszyfrowane kluczem z systemowego magazynu Android Keystore,
  nie trafia do kopii zapasowej i nie da się go odczytać na innym urządzeniu.
- Systemowa kopia zapasowa Androida (jeśli ją włączysz) obejmuje tylko ustawienia, listę miast i układy widżetów Widget Studio.
- Eksport ustawień tworzy plik JSON w miejscu, które sam wskażesz; nie zawiera kluczy API.
- Tła miast (wygenerowane lub zaimportowane) leżą w pamięci aplikacji, poza kopią zapasową; eksport ZIP zapisuje je
  tylko tam, gdzie wskażesz. Launcher i ekran blokady dostają do nich wyłącznie prawo odczytu, by pokazać je w widżecie.
- Odinstalowanie aplikacji lub „Wyczyść dane” w ustawieniach systemu usuwa wszystkie te dane.

## Powiadomienia

Powiadomienia (ostrzeżenia IMGW, poranny skrót, karta na ekranie blokady) są tworzone lokalnie na telefonie.
Aplikacja nie korzysta z usług powiadomień push.

## Dzieci

Aplikacja nie jest skierowana do dzieci i nie zbiera świadomie żadnych danych o dzieciach.

## Zmiany i kontakt

Zmiany tej polityki są publikowane w tym pliku (historia zmian w repozytorium). Pytania i zgłoszenia:
[GitHub Issues](https://github.com/PiotrPolewczak/pogodnik/issues).

---

## In English (summary)

Pogodnik has no accounts, ads, analytics, crash reporting or developer-operated servers; the developer receives no user
data. The app sends location coordinates and search text directly over HTTPS to public weather/geocoding services
(Open-Meteo, Nominatim/OpenStreetMap, the Android system geocoder, and — only if enabled by the user — OpenRouteService
or a user-provided OSRM server) solely to show forecasts, place names and routes. Only if the user enters their own kie.ai
API key and requests city backgrounds, the saved city name (with region and country) is sent to kie.ai inside a fixed
image prompt. Location permission is optional and
foreground-only. Settings stay on the device; an optional OpenRouteService and kie.ai API keys are encrypted with Android Keystore
and excluded from backups. Contact: GitHub Issues.

---

## Odpowiedzi do formularza Google Play „Bezpieczeństwo danych” (wariant `play`)

| Pytanie | Odpowiedź |
|---|---|
| Czy aplikacja zbiera lub udostępnia wymagane typy danych? | **Tak** — lokalizacja (przybliżona i dokładna) jest przesyłana poza urządzenie do usług pogodowych |
| Czy wszystkie dane są szyfrowane podczas przesyłania? | **Tak** (wyłącznie HTTPS) |
| Czy użytkownik może poprosić o usunięcie danych? | Deweloper nie przechowuje danych; dane lokalne usuwa odinstalowanie / „Wyczyść dane” |
| **Lokalizacja → Przybliżona i Dokładna** | Zbierana: **tak**; udostępniana: **tak** (Open-Meteo, Nominatim, opcjonalnie OpenRouteService i — jako nazwa zapisanego miasta — kie.ai; w celu działania funkcji); przetwarzana **efemerycznie**: tak; wymagana: **nie** (opcjonalna); cel: **Działanie aplikacji** |
| **Aktywność w aplikacji → Historia wyszukiwania w aplikacji** | Tekst wyszukiwania miasta/kodu pocztowego trafia do Open-Meteo / Nominatim: zbierana **tak**, udostępniana **tak**, efemerycznie, opcjonalna, cel: Działanie aplikacji |
| Dane osobowe, finansowe, zdrowotne, wiadomości, zdjęcia, pliki, kalendarz, kontakty | **Nie** (obrazy teł miast powstają na koncie kie.ai użytkownika i zostają na telefonie — aplikacja nie przesyła zdjęć użytkownika) |
| Identyfikatory urządzenia lub inne, informacje o aplikacji i wydajności (dzienniki awarii, diagnostyka) | **Nie** |
| Reklamy / analityka / marketing | **Nie** |
| Polityka prywatności (URL) | adres GitHub Pages tego pliku (ustawiany przy publikacji, zad. 3.4) |

Uwaga: odpowiedzi są celowo zachowawcze — przesłanie współrzędnych do zewnętrznej usługi pogodowej oznaczamy jako
„udostępnianie”, bo usługodawcy (Open-Meteo, OSMF, HeiGIT, kie.ai) nie działają na zlecenie autora aplikacji.
