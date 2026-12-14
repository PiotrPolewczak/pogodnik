# Spec Delta

## REMOVED Requirements

### Requirement: Wyznaczanie punktów czasowych i zbiorcze pobieranie pogody na trasie
**Reason**: Wymaganie opierało się na publicznym serwerze demonstracyjnym OSRM (`router.project-osrm.org`) — usłudze demonstracyjnej bez gwarancji i z polityką użycia nieprzewidzianą dla ruchu publicznej aplikacji.
**Migration**: Zastąpione wymaganiem „Wyznaczanie trasy przez skonfigurowanego dostawcę i zbiorcze pobieranie pogody” (ta sama logika punktów i pogody, inny dostawca tras).

## ADDED Requirements

### Requirement: Wyznaczanie trasy przez skonfigurowanego dostawcę i zbiorcze pobieranie pogody
System SHALL wyznaczać przebieg i orientacyjny czas przejazdu wyłącznie przez dostawcę tras skonfigurowanego przez użytkownika (z zastrzeżeniem w UI o braku korków na żywo), próbkować punkty kontrolne co maks. 1 h jazdy (wyjazd do 7 dni naprzód, przerwy postojowe) i pobierać pogodę dla wszystkich punktów jednym zbiorczym zapytaniem Open-Meteo. System MUST NOT kierować żądań do publicznego serwera demonstracyjnego OSRM.

#### Scenario: Zaplanowanie trasy z przerwą i przyszłym wyjazdem
- **WHEN** użytkownik ze skonfigurowanym dostawcą tras ustawia wyjazd na następny dzień rano oraz dodaje 30-minutową przerwę po 2 godzinach jazdy
- **THEN** system przesuwa przewidywane godziny dotarcia dla kolejnych punktów o 30 minut, rozpoznaje nazwy miejscowości (systemowy `Geocoder` z kolejkowanym fallbackiem Nominatim ≤1 req/s i cache) oraz prezentuje temperaturę, zjawisko, opad i wiatr z jednego zbiorczego zapytania Open-Meteo

#### Scenario: Niedostępność dostawcy tras lub niepoprawny link
- **WHEN** skonfigurowany dostawca tras nie odpowiada, odrzuca klucz albo wklejony tekst nie zawiera rozpoznawalnej trasy
- **THEN** system wyświetla jasny komunikat („Usługa trasowania niedostępna” / „Nieprawidłowy klucz” / „Nie rozpoznano trasy”) i pozwala skorygować dane wejściowe bez zawieszania widoku

### Requirement: Konfiguracja dostawcy tras (OpenRouteService lub własny OSRM)
System SHALL umożliwiać wybór dostawcy tras: **OpenRouteService** z własnym darmowym kluczem użytkownika (przechowywanym lokalnie w zaszyfrowanym magazynie sekretów, wyłączonym z kopii zapasowych i z eksportu ustawień) albo **własny serwer OSRM** (wyłącznie adres HTTPS). Przy OpenRouteService ekran trasy SHALL wyświetlać atrybucję „© openrouteservice by HeiGIT | Data from OpenStreetMap”.

#### Scenario: Próba zaplanowania trasy bez skonfigurowanego dostawcy
- **WHEN** użytkownik otwiera „Pogodę na trasie” lub udostępnia link z Google Maps przed skonfigurowaniem klucza OpenRouteService albo adresu własnego OSRM
- **THEN** system nie wysyła żadnego żądania trasowania, wyświetla czytelny komunikat i prowadzi bezpośrednio do konfiguracji dostawcy tras

#### Scenario: Odrzucenie nieszyfrowanego adresu własnego OSRM
- **WHEN** użytkownik wpisuje adres serwera OSRM zaczynający się od `http://`
- **THEN** system MUST odrzucić adres i wyświetlić komunikat o wymogu HTTPS
