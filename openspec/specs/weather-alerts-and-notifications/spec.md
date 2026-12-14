# weather-alerts-and-notifications Specification

## Purpose

Zapewnia konfigurowalne powiadomienia i alerty pogodowe działające w tle dla wybranego miasta (bez wymogu uprawnienia lokalizacji w tle), z obsługą cichych godzin, deduplikacją, uprawnieniem `POST_NOTIFICATIONS` oraz diagnostyką pracy w tle w Samsung One UI.

## Requirements

### Requirement: Lokalizacja dla alertów i uprawnienie powiadomień
System SHALL wykonywać okresowe sprawdzanie alertów dla wybranego przez użytkownika miasta z zapisanej listy (domyślnie pierwszego) lub ostatniej znanej pozycji zapisanej w aplikacji — bez żądania uprawnienia `ACCESS_BACKGROUND_LOCATION` — oraz obsługiwać prośbę i ścieżkę odmowy uprawnienia `POST_NOTIFICATIONS` (Android 13+).

#### Scenario: Odmowa uprawnienia `POST_NOTIFICATIONS`
- **WHEN** użytkownik włącza alerty pogodowe lub poranny skrót, lecz odmawia uprawnienia `POST_NOTIFICATIONS`
- **THEN** system informuje o braku uprawnień powiadomień i udostępnia bezpośredni przycisk otwierający ustawienia powiadomień aplikacji w systemie

### Requirement: Poranny skrót pogodowy (Morning Brief)
System SHALL umożliwiać włączenie codziennego porannego skrótu o wybranej godzinie z podsumowaniem dnia (temperatura min/max, odczuwalna, prognozowane opady, silny wiatr i aktywne ostrzeżenia IMGW), domyślnie planowanego przez WorkManager (`OneTimeWorkRequest` z tolerancją ±15 min) z opcjonalnym przełącznikiem „Dokładna godzina” korzystającym z dokładnych alarmów systemowych i przywracanym po restarcie (`BOOT_COMPLETED`).

#### Scenario: Wyzwolenie porannego skrótu
- **WHEN** nadchodzi zaplanowane okno porannego skrótu i funkcja jest włączona
- **THEN** system pobiera aktualne dane dnia dla monitorowanego miasta, wysyła podsumowanie na dedykowanym kanale i planuje uruchomienie na kolejny dzień

### Requirement: Alerty progowe (deszcz, burza, gołoledź) i ciche godziny
System SHALL wysyłać oddzielne alerty z deduplikacją i cichymi godzinami dla: deszczu (próg mm/h i wyprzedzenie), burzy (WMO 95–99 lub CAPE) oraz gołoledzi — gdy w oknie N h zachodzi którykolwiek z warunków: (a) WMO 56/57/66/67, (b) opad > 0 przy `temperature_2m ≤ 1°C` i `soil_temperature_0cm ≤ 0°C`, (c) spadek `temperature_2m ≤ 0°C` po opadzie (progi konfigurowalne).

#### Scenario: Wykrycie burzy (WMO 95–99) z deduplikacją
- **WHEN** w najbliższym oknie prognozy pojawia się kod WMO 95–99 (lub przekroczony próg CAPE) poza cichymi godzinami i alert dla tego okna nie był jeszcze wysłany
- **THEN** system wysyła powiadomienie o zbliżającej się burzy z orientacyjną godziną i nie wysyła duplikatu przy kolejnym sprawdzeniu dla tego samego okna

#### Scenario: Wstrzymanie alertu deszczu w cichych godzinach
- **WHEN** warunek alertu deszczu występuje w trakcie skonfigurowanych cichych godzin użytkownika
- **THEN** system MUST wstrzymać wysłanie powiadomienia deszczowego

### Requirement: Powiadomienie o nowym ostrzeżeniu IMGW
System SHALL porównywać pobrane aktywne ostrzeżenia IMGW dla powiatu (TERYT) monitorowanego miasta z wcześniej zarejestrowanymi identyfikatorami ostrzeżeń i wysyłać powiadomienie przy pojawieniu się nowego ostrzeżenia lub podniesieniu jego stopnia zagrożenia (1. → 2. / 3. stopień).

#### Scenario: Pojawienie się nowego ostrzeżenia IMGW 2. stopnia
- **WHEN** podczas sprawdzenia w tle pojawi się nowe ostrzeżenie IMGW dla powiatu monitorowanego miasta (lub wzrośnie stopień istniejącego ostrzeżenia)
- **THEN** system wysyła powiadomienie na dedykowanym kanale ostrzeżeń IMGW z nazwą zjawiska, stopniem i czasem obowiązywania

### Requirement: Diagnostyka pracy w tle w Samsung One UI (Deep Sleep)
System SHALL prezentować w ustawieniach sekcję diagnostyki pracy w tle zawierającą czas ostatniego udanego odświeżenia w tle, licznik pominiętych/nieudanych wykonań, informację o aktualnym statusie optymalizacji baterii oraz bezpośredni skrót do ustawień baterii aplikacji („Bez ograniczeń” w One UI).

#### Scenario: Wykrycie ograniczeń baterii One UI
- **WHEN** aplikacja nie znajduje się na liście wykluczeń z optymalizacji baterii
- **THEN** ekran diagnostyki wyświetla ostrzeżenie o możliwym wstrzymywaniu odświeżania przez Deep Sleep One UI wraz z przyciskiem otwarcia ustawień baterii dla aplikacji
