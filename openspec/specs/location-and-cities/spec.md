# location-and-cities Specification

## Purpose

Umożliwia wyznaczanie bieżącej pozycji urządzenia, wyszukiwanie miejscowości (z poszanowaniem limitów Open-Meteo i Nominatim, w tym polskich kodów pocztowych), lokalne mapowanie współrzędnych na powiat TERYT oraz zarządzanie „Moją lokalizacją” i listą zapisanych miast.

## Requirements

### Requirement: Wyznaczanie bieżącej lokalizacji urządzenia i geokodowanie odwrotne
System SHALL obsługiwać określanie pozycji z GPS oraz lokalizacji sieciowej (z natychmiastowym użyciem ostatniej znanej lokalizacji jako podglądu), rozpoznawanie nazwy miejscowości przez geokodowanie odwrotne (systemowy `Geocoder` / Nominatim z limitem maks. 1 żądanie/s, własnym `User-Agent` i lokalnym cache) oraz lokalne wyznaczenie kodu TERYT powiatu w Polsce.

#### Scenario: Udzielona zgoda na lokalizację
- **WHEN** użytkownik wybiera pozycję „Moja lokalizacja” i aplikacja posiada uprawnienie lokalizacji
- **THEN** system ustala współrzędne, rozpoznaje nazwę miejscowości oraz kod TERYT powiatu (jeśli w Polsce) i ładuje dla nich prognozę

#### Scenario: Odmowa uprawnień lokalizacji lub wyłączony GPS
- **WHEN** użytkownik odmówi uprawnień lokalizacji albo usługi lokalizacji są wyłączone
- **THEN** system SHALL wyświetlić czytelny komunikat z bezpośrednim przyciskiem wyszukania miasta ręcznie lub przejścia do ustawień systemowych

### Requirement: Wyszukiwanie miejscowości po nazwie i polskim kodzie pocztowym
System SHALL wykonywać wyszukiwanie podczas pisania (z debounce) wyłącznie przez Open-Meteo Geocoding API (bez wysyłania zapytań autouzupełniania do Nominatim), a po rozpoznaniu polskiego kodu pocztowego w formacie `XX-XXX` dopasowywać miejscowość z Open-Meteo Geocoding z jednorazowym fallbackiem do Nominatim (po zatwierdzeniu zapytania, z limitem 1 req/s).

#### Scenario: Wyszukanie po nazwie miasta podczas pisania
- **WHEN** użytkownik wpisuje co najmniej 2 znaki nazwy miejscowości w wyszukiwarce
- **THEN** system wysyła zapytanie wyłącznie do Open-Meteo Geocoding i prezentuje listę dopasowanych miejscowości z województwem/krajem

#### Scenario: Wyszukanie po polskim kodzie pocztowym
- **WHEN** użytkownik wpisuje polski kod pocztowy w formacie `XX-XXX` (np. `30-001`) i zatwierdza wyszukiwanie
- **THEN** system zwraca pasującą miejscowość wraz ze współrzędnymi i kodem TERYT powiatu lub komunikat o braku dopasowania

### Requirement: Zarządzanie „Moją lokalizacją” oraz listą do 10 zapisanych miast
System SHALL utrzymywać osobną pozycję „Moja lokalizacja” (niewliczaną do limitu) oraz listę maksymalnie 10 ręcznie zapisanych miast z możliwością dodawania, zmiany kolejności, usuwania i cyklicznego przełączania między nimi w aplikacji i widżetach.

#### Scenario: Próba dodania 11. miasta do zapisanej listy
- **WHEN** użytkownik ma już 10 zapisanych miast (niezależnie od aktywnej „Mojej lokalizacji”) i próbuje dodać kolejne miasto
- **THEN** system MUST odrzucić dodanie 11. miasta i wyświetlić komunikat o limicie 10 zapisanych miast z opcją usunięcia jednego z istniejących
