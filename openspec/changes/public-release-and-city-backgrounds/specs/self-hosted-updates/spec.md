# Spec Delta

## MODIFIED Requirements

### Requirement: Sprawdzanie aktualizacji wyłącznie przez HTTPS
W wariancie Direct system SHALL sprawdzać dostępność nowej wersji na podstawie manifestu `update.json` (pola: `versionCode`, `versionName`, `apkUrl`, `sha256`, `notes`) pobieranego wyłącznie przez HTTPS z GitHub Releases skonfigurowanego w aplikacji lub nadpisanego w ustawieniach. Wariant Google Play MUST NOT zawierać sprawdzania ani pobierania aktualizacji spoza sklepu.

#### Scenario: Dostępna nowsza wersja
- **WHEN** w wariancie Direct pobrany po HTTPS manifest `update.json` zawiera `versionCode` większy od zainstalowanej wersji oraz niepuste pole `sha256`
- **THEN** system wyświetla kartę lub baner aktualizacji z numerem wersji i notatkami wydania z pola `notes`

#### Scenario: Próba wpisania nieszyfrowanego adresu HTTP
- **WHEN** użytkownik wariantu Direct wprowadza adres manifestu zaczynający się od `http://`
- **THEN** system MUST odrzucić adres i wyświetlić komunikat o wymogu HTTPS

#### Scenario: Wariant Google Play
- **WHEN** użytkownik wariantu Google Play otwiera sekcję wersji aplikacji
- **THEN** system pokazuje wersję i historię zmian bez pola adresu manifestu i bez przycisku pobierania aktualizacji

### Requirement: Obowiązkowa weryfikacja SHA-256, certyfikatu podpisu oraz instalacja przez PackageInstaller
W wariancie Direct system SHALL pobierać plik `.apk` przez HTTPS (także po przekierowaniach), obowiązkowo weryfikować zgodność jego sumy SHA-256 z manifestem `update.json`, sprawdzać przed instalacją zgodność certyfikatu podpisującego pobrany APK z certyfikatem aktualnie zainstalowanej aplikacji oraz uruchamiać instalację przez sesję `PackageInstaller` (z obsługą uprawnienia `REQUEST_INSTALL_PACKAGES`, deklarowanego wyłącznie w wariancie Direct).

#### Scenario: Niezgodna suma SHA-256 lub niezgodny podpis APK
- **WHEN** pobrany plik APK jest pusty, ma niezgodną sumę SHA-256 albo jest podpisany innym certyfikatem niż zainstalowana wersja
- **THEN** system MUST usunąć pobrany plik z katalogu tymczasowego, zablokować uruchomienie instalatora i wyświetlić konkretny komunikat o przyczynie odrzucenia
