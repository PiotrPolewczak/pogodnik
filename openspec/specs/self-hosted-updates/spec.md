# self-hosted-updates Specification

## Purpose

Zapewnia bezpieczny, opcjonalny mechanizm sprawdzania, weryfikacji kryptograficznej i instalowania nowszych wersji APK z własnego repozytorium GitHub użytkownika bez udziału Google Play, wraz z lokalną i zdalną historią zmian.

## Requirements

### Requirement: Sprawdzanie aktualizacji wyłącznie przez HTTPS
System SHALL sprawdzać dostępność nowej wersji na podstawie manifestu `update.json` (pola: `versionCode`, `versionName`, `apkUrl`, `sha256`, `notes`) pobieranego wyłącznie przez HTTPS z repozytorium GitHub skonfigurowanego w aplikacji lub nadpisanego w ustawieniach.

#### Scenario: Dostępna nowsza wersja
- **WHEN** pobrany po HTTPS manifest `update.json` zawiera `versionCode` większy od zainstalowanej wersji oraz niepuste pole `sha256`
- **THEN** system wyświetla kartę lub baner aktualizacji z numerem wersji i notatkami wydania z pola `notes`

#### Scenario: Próba wpisania nieszyfrowanego adresu HTTP
- **WHEN** użytkownik wprowadza adres manifestu zaczynający się od `http://`
- **THEN** system MUST odrzucić adres i wyświetlić komunikat o wymogu HTTPS

### Requirement: Obowiązkowa weryfikacja SHA-256, certyfikatu podpisu oraz instalacja przez PackageInstaller
System SHALL pobierać plik `.apk` przez HTTPS, obowiązkowo weryfikować zgodność jego sumy SHA-256 z manifestem `update.json`, sprawdzać przed instalacją zgodność certyfikatu podpisującego pobrany APK z certyfikatem aktualnie zainstalowanej aplikacji oraz uruchamiać instalację przez sesję `PackageInstaller` (z obsługą uprawnienia `REQUEST_INSTALL_PACKAGES`).

#### Scenario: Niezgodna suma SHA-256 lub niezgodny podpis APK
- **WHEN** pobrany plik APK jest pusty, ma niezgodną sumę SHA-256 albo jest podpisany innym certyfikatem niż zainstalowana wersja
- **THEN** system MUST usunąć pobrany plik z katalogu tymczasowego, zablokować uruchomienie instalatora i wyświetlić konkretny komunikat o przyczynie odrzucenia

### Requirement: Historia zmian (wbudowany Changelog i notatki zdalne)
System SHALL wyświetlać w ustawieniach informacje o zainstalowanej wersji, dacie kompilacji oraz pełnej historii poprzednich wydań odczytywanej z wbudowanego pliku `assets/changelog.json`, uzupełnianej o notatki nadchodzącego wydania z `update.json`.

#### Scenario: Podgląd historii zmian w ustawieniach
- **WHEN** użytkownik otwiera widok historii zmian w sekcji wersji aplikacji
- **THEN** system prezentuje listę wydań z `assets/changelog.json`, a jeśli dostępna jest nowsza wersja na GitHubie — wyróżnia jej zmiany z pola `notes`
