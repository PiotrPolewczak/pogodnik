# Spec Delta

## MODIFIED Requirements

### Requirement: Poranny skrót pogodowy (Morning Brief)
System SHALL umożliwiać włączenie codziennego porannego skrótu o wybranej godzinie z podsumowaniem dnia (temperatura min/max, odczuwalna, opady, silny wiatr, ostrzeżenia IMGW), planowanego przez WorkManager (tolerancja ±15 min) i przywracanego po restarcie oraz zmianie czasu lub strefy. Przełącznik „Dokładna godzina” (dokładne alarmy systemowe) SHALL być dostępny wyłącznie w wariancie Direct.

#### Scenario: Wyzwolenie porannego skrótu
- **WHEN** nadchodzi zaplanowane okno porannego skrótu i funkcja jest włączona
- **THEN** system pobiera aktualne dane dnia dla monitorowanego miasta, wysyła podsumowanie na dedykowanym kanale i planuje uruchomienie na kolejny dzień

#### Scenario: Poranny skrót w wariancie Google Play
- **WHEN** użytkownik wariantu Google Play włącza poranny skrót na określoną godzinę
- **THEN** system planuje go wyłącznie przez WorkManager (tolerancja ±15 min), nie wyświetla przełącznika dokładnej godziny i nie prosi o uprawnienie dokładnych alarmów
