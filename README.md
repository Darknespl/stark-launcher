# Stark HUD

Launcher w stylu J.A.R.V.I.S. dla Androida: HUD z głosem, terminal łączności
(SMS), agent ułatwień dostępu, skaner dokumentów, tryb hełmu, automatyzacje,
pamięć długoterminowa, poranny briefing, tarcza antyoszustwowa z ekranem
i historią prób, streszczanie powiadomień, własne protokoły głosowe,
automatyczne kopie ustawień i motywy zbroi (J.A.R.V.I.S., Mark 42,
War Machine, Stealth, Hulkbuster, Mark III, F.R.I.D.A.Y.).

**Tryb pełnego HUD-a** (Ustawienia → Wygląd albo komenda „pełny hud włącz”)
robi ze Stark HUD dominujący interfejs po odblokowaniu telefonu:
pełnoekranowy ekran główny z własnym paskiem stanu, orbitalnymi aplikacjami
z etykietami, panelem powiadomień i centrum sterowania, paskiem Starka
w innych aplikacjach oraz opcjonalnymi gestami krawędziowymi (lewa krawędź:
aplikacje, prawa: panel kontrolny). Pierwsze włączenie wymaga potwierdzenia
i cofa się automatycznie po 15 sekundach bez decyzji; wyłączenie przywraca
poprzedni wygląd. Bez roota/custom ROM-u Android nadal odpowiada za ekran
blokady, ustawienia systemowe, połączenia, ostatnie aplikacje i okna
uprawnień — Stark HUD ich nie zastępuje, tylko otwiera je z własnego HUD-a,
gdy system na to pozwala.

Klucz Gemini API jest przechowywany w postaci zaszyfrowanej kluczem z Android
Keystore i nie trafia do kopii zapasowej ani eksportu ustawień.

> **Status:** projekt osobisty, aktywnie rozwijany. Najnowsze wydanie buduje się
> automatycznie w GitHub Actions, ale aplikacja nie jest jeszcze wydaniem
> stabilnym w sensie produkcyjnym — testuj na własnym telefonie i trzymaj
> zapasowy launcher.

## Wymagania

- Android 8.0 (API 26) lub nowszy, procesor ARM64 (`arm64-v8a`)
- Do funkcji AI w chmurze: własny klucz Gemini API (wpisywany w aplikacji)
- Część funkcji wymaga dodatkowych zgód systemowych (patrz niżej)

## Instalacja

1. Wejdź w zakładkę **Releases** i pobierz `StarkHUD.apk` z najnowszego wydania.
2. Zainstaluj APK. Android może zapytać o zgodę na instalowanie z tego źródła.
3. Ustaw Stark HUD jako domyślny ekran główny, jeśli chcesz używać go jako launchera.
4. Włączaj uprawnienia stopniowo, tylko dla funkcji, z których korzystasz.
   Pomaga w tym ekran **Ustawienia → Uprawnienia krok po kroku** (albo
   komenda „uprawnienia”): każde uprawnienie ma status, wyjaśnienie i osobny
   przycisk przejścia do właściwego ustawienia.

Aktualizacje: aplikacja sprawdza najnowsze wydanie na GitHubie i proponuje
instalację. Poprzednie wydania zostają w Releases, więc można wrócić do
starszej wersji.

## Uprawnienia — po co są

| Uprawnienie | Funkcja |
|---|---|
| Mikrofon | komendy głosowe, rozmowa z Jarvisem |
| Kamera | skaner, tryb hełmu, wizja AI |
| SMS (odczyt/wysyłka) | terminal łączności |
| Kontakty, telefon | dzwonienie i rozpoznawanie rozmówców |
| Kalendarz | poranny briefing |
| Lokalizacja | pogoda, parking |
| Powiadomienia (dostęp) | pasek powiadomień Starka |
| Ułatwienia dostępu (agent) | pasek w całym telefonie, automatyzacje |
| Administrator urządzenia | blokada ekranu komendą |
| Instalowanie aplikacji | aktualizacje z GitHuba |

Nie wyłączaj skanowania Play Protect ani innych zabezpieczeń tylko po to, żeby
aplikacja działała — jeśli telefon blokuje instalację lub agenta, najpierw
sprawdź, co dokładnie zgłasza.

## Prywatność

- Klucz Gemini API jest przechowywany lokalnie na telefonie i nie jest
  dołączany do eksportu ustawień ani automatycznych kopii.
- Automatyczne kopie ustawień zapisują się raz dziennie w prywatnym katalogu
  aplikacji, z rotacją do 7 kopii. Nie zawierają klucza Gemini, raportów
  awarii ani historii tarczy. Ostatnią kopię można przywrócić w Ustawieniach;
  przed przywróceniem zapisywana jest kopia bezpieczeństwa bieżącego stanu.
- Historia tarczy antyoszustwowej trzyma maksymalnie 30 wpisów, a linki
  i długie kody są w niej ukrywane. Komenda „test tarczy” pokazuje wynik
  na wymyślonej wiadomości i niczego nie wysyła.
- Własne protokoły głosowe łączą tylko bezpieczne komendy lokalne
  (np. latarka, budzik, minutnik, muzyka, motyw, otwarcie aplikacji).
  Nie wykonują dowolnego kodu, wysyłki SMS, zakupów, usuwania ani dzwonienia.
- Podstawowe komendy offline — latarka, budzik/alarm, minutnik, muzyka
  i dzwonienie do kontaktu lub numeru — działają bez Gemini i sieci.
  Połączenie bezpośrednie wymaga potwierdzenia na ekranie.
- Zapytania do Gemini (tekst, a przy wizji także zdjęcie) wysyłane są do
  Google tylko, gdy korzystasz z funkcji AI w chmurze.
- Pogoda pobierana jest z Open-Meteo.
- Kopia zapasowa aplikacji w chmurze jest wyłączona (`allowBackup=false`),
  żeby klucz API, notatki i pamięć Jarvisa nie trafiały do backupu.

## Budowanie ze źródeł

Wymagane: JDK 17 i Android SDK (platforma 36).

```bash
./gradlew testDebugUnitTest   # testy jednostkowe
./gradlew lintDebug           # raport lintu
./gradlew assembleDebug       # APK: app/build/outputs/apk/debug/
```

Fonty i model wykrywania dłoni pobiera workflow CI; lokalnie aplikacja działa
też bez nich (fonty systemowe, brak gestów w warsztacie).

## Znane ograniczenia

- APK jest budowany jako **debug** i podpisywany wspólnym kluczem debug
  z repozytorium — dzięki temu aktualizacje instalują się na poprzednią
  wersję, ale docelowo projekt powinien przejść na własny klucz release
  trzymany poza repozytorium (sekret CI).
- `targetSdk` to 35 przy `compileSdk` 36.
- Główny ekran (`MainActivity.kt`) jest duży; refaktoryzacja na mniejsze
  moduły jest w planie stabilizacji.

Plan dalszych prac: [ROADMAP.md](ROADMAP.md).
