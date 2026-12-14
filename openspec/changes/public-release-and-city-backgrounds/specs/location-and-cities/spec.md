# Spec Delta

## MODIFIED Requirements

### Requirement: Wyszukiwanie miejscowości po nazwie i polskim kodzie pocztowym
System SHALL wykonywać wyszukiwanie podczas pisania (z debounce) wyłącznie przez Open-Meteo Geocoding API (bez wysyłania zapytań autouzupełniania do Nominatim), a po rozpoznaniu polskiego kodu pocztowego w formacie `XX-XXX` dopasowywać miejscowość z Open-Meteo Geocoding z jednorazowym fallbackiem do Nominatim (po zatwierdzeniu zapytania, z limitem 1 req/s). Adres serwera Nominatim SHALL być zmienialny w ustawieniach (wyłącznie HTTPS).

#### Scenario: Wyszukanie po nazwie miasta podczas pisania
- **WHEN** użytkownik wpisuje co najmniej 2 znaki nazwy miejscowości w wyszukiwarce
- **THEN** system wysyła zapytanie wyłącznie do Open-Meteo Geocoding i prezentuje listę dopasowanych miejscowości z województwem/krajem

#### Scenario: Wyszukanie po polskim kodzie pocztowym
- **WHEN** użytkownik wpisuje polski kod pocztowy w formacie `XX-XXX` (np. `30-001`) i zatwierdza wyszukiwanie
- **THEN** system zwraca pasującą miejscowość wraz ze współrzędnymi i kodem TERYT powiatu lub komunikat o braku dopasowania

#### Scenario: Własny adres serwera Nominatim
- **WHEN** użytkownik ustawia w ustawieniach zaawansowanych własny adres serwera Nominatim
- **THEN** fallback kodów pocztowych i nazw punktów trasy korzysta z tego adresu zamiast domyślnego `https://nominatim.openstreetmap.org/` (zmiana bez aktualizacji aplikacji), a adres `http://` jest odrzucany z komunikatem o wymogu HTTPS
