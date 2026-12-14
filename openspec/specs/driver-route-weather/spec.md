# driver-route-weather Specification

## Purpose

Umożliwia kierowcy zaplanowanie i sprawdzenie prognozy pogody wzdłuż trasy samochodowej na podstawie linku udostępnionego z Google Maps z uwzględnieniem planowanego czasu wyjazdu, przerw w podróży oraz uwarunkowań publicznych usług routingu i geokodowania.

## Requirements

### Requirement: Przyjmowanie i parsowanie trasy z Google Maps (Udostępnij lub wklejenie)
System SHALL odbierać linki z Google Maps poprzez systemowe udostępnianie (`ACTION_SEND`) oraz ręczne wklejenie URL, rozwijać przekierowania skróconych linków `maps.app.goo.gl`, wyciągać punkty trasy w kolejności: (1) współrzędne z parametru `data=` jeśli obecne, (2) geokodowanie nazw miejsc z segmentów `/maps/dir/...` przez Open-Meteo Geocoding, a w przypadku niejednoznacznego dopasowania nazwy SHALL umożliwić użytkownikowi wybór właściwej miejscowości.

#### Scenario: Udostępnienie skróconego linku Google Maps z nazwami miast
- **WHEN** użytkownik udostępnia link `https://maps.app.goo.gl/...` rozwijający się do `/maps/dir/Kraków/Warszawa/` bez jawnych współrzędnych w `data=`
- **THEN** system rozpoznaje nazwy punktów, geokoduje je (lub pokazuje wybór przy niejednoznaczności) i uruchamia wyznaczanie pogody wzdłuż trasy

### Requirement: Wyznaczanie punktów czasowych i zbiorcze pobieranie pogody na trasie
System SHALL wyznaczać przebieg i orientacyjny czas przejazdu przez OSRM (z zastrzeżeniem w UI o braku korków na żywo), próbkować punkty kontrolne co maks. 1 h jazdy (z wyjazdem do 7 dni naprzód i przerwami postojowymi) oraz pobierać pogodę dla wszystkich punktów jednym zbiorczym zapytaniem Open-Meteo.

#### Scenario: Zaplanowanie trasy z przerwą i przyszłym wyjazdem
- **WHEN** użytkownik ustawia wyjazd na następny dzień rano oraz dodaje 30-minutową przerwę po 2 godzinach jazdy
- **THEN** system przesuwa przewidywane godziny dotarcia dla kolejnych punktów o 30 minut, rozpoznaje nazwy miejscowości (systemowy `Geocoder` z kolejkowanym fallbackiem Nominatim ≤1 req/s i cache) oraz prezentuje temperaturę, zjawisko, opad i wiatr z jednego zbiorczego zapytania Open-Meteo

#### Scenario: Niedostępność serwera demo OSRM lub niepoprawny link
- **WHEN** serwer OSRM nie odpowiada albo wklejony tekst nie zawiera rozpoznawalnej trasy
- **THEN** system wyświetla jasny komunikat („Usługa trasowania niedostępna” / „Nie rozpoznano trasy”) i pozwala skorygować dane wejściowe bez zawieszania widoku
