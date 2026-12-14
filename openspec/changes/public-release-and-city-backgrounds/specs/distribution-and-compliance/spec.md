# Spec Delta

## ADDED Requirements

### Requirement: Rozdzielenie wariantów dystrybucji (Google Play vs Direct)
System SHALL budować z jednego kodu dwa warianty dystrybucji: **Google Play** (darmowy, bez reklam i płatności, bez `REQUEST_INSTALL_PACKAGES`, samoaktualizacji APK i `SCHEDULE_EXACT_ALARM`) oraz **Direct** (GitHub Releases / sideload, z aktualizacjami z capability `self-hosted-updates`). Pominięcie `SCHEDULE_EXACT_ALARM` w Google Play to świadoma ostrożność pod recenzję (twardo ograniczone jest `USE_EXACT_ALARM`), a nie wymóg sklepu.

#### Scenario: Weryfikacja uprawnień wariantu Google Play
- **WHEN** budowana jest paczka wydaniowa wariantu Google Play
- **THEN** scalony manifest aplikacji MUST NOT zawierać uprawnień `REQUEST_INSTALL_PACKAGES` ani `SCHEDULE_EXACT_ALARM`, a sekcja „O aplikacji” nie udostępnia pobierania ani instalowania plików APK spoza Sklepu Play

#### Scenario: Wspólne dane i format plików w obu wariantach
- **WHEN** ten sam użytkownik korzysta kolejno z wariantu Direct i Google Play
- **THEN** oba warianty używają tego samego `applicationId`, formatu ustawień, migawek pogody i stanu Widget Studio, różniąc się wyłącznie modułem aktualizacji i trybem planowania porannego skrótu

### Requirement: Przeniesienie ustawień, miast i Widget Studio przy zmianie podpisu
System SHALL umożliwiać eksport do pliku JSON (przez systemowy wybór pliku, SAF) oraz import z takiego pliku: ustawień aplikacji, listy zapisanych miast z kolejnością i aktywnym miastem oraz definicji Widget Studio. Eksport MUST NOT zawierać kluczy API użytkownika ani danych z magazynu sekretów. Import SHALL walidować wersję formatu i pomijać nieznane lub wycofane wartości (np. model ICM) z bezpiecznym zastępnikiem.

#### Scenario: Przejście z buildu podpisanego kluczem debug na wydanie
- **WHEN** użytkownik eksportuje dane w zainstalowanej wersji, odinstalowuje ją (zmiana certyfikatu podpisu uniemożliwia aktualizację) i importuje plik w wersji Direct lub Google Play
- **THEN** aplikacja odtwarza ustawienia, miasta z aktywnym miastem i definicje Widget Studio bez kluczy API, a widżety po ponownym dodaniu korzystają z odtworzonych definicji

#### Scenario: Import pliku z nieznaną lub wycofaną wartością
- **WHEN** plik importu zawiera nieobsługiwaną wartość (np. `preferredModel = ICM_UM`) lub nieznane pola
- **THEN** system importuje pozostałe dane, zastępuje nieobsługiwaną wartość domyślną i informuje użytkownika o pominiętych elementach

### Requirement: Higiena publicznego repozytorium Open-Source i automatyczna kontrola wydania
Publiczne repozytorium na GitHubie SHALL zawierać licencję **Apache License 2.0**, `ASSETS-LICENSE.md` (pochodzenie i licencje zasobów z linkami do warunków usług i datą sprawdzenia), `PRIVACY.md`, czystą historię bez prywatnych plików roboczych i danych osobowych oraz potok CI weryfikujący testy, Roborazzi, lint i build wydaniowy wariantu Google Play.

#### Scenario: Automatyczna kontrola wydania w CI
- **WHEN** powstaje commit lub Pull Request w publicznym repozytorium GitHub
- **THEN** potok CI uruchamia testy jednostkowe, weryfikację Roborazzi, lint oraz buduje wydanie wariantu Google Play i potwierdza obecność kompletu wbudowanych teł WebP oraz brak uprawnień `REQUEST_INSTALL_PACKAGES` i `SCHEDULE_EXACT_ALARM`

#### Scenario: Kontrola prywatności przed pierwszym pushem
- **WHEN** przygotowywana jest publikacyjna historia repozytorium
- **THEN** `git log` i `git ls-files` nie zawierają `UWAGI-DO-PLANU.md`, sekretów, plików `.apk`/`.jks`, lokalnych ścieżek użytkownika, prywatnego IP ani prywatnego adresu e-mail, a autor commitów ma publiczny adres (np. GitHub `noreply`)
