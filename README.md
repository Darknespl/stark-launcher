# Stark HUD

Launcher w stylu J.A.R.V.I.S. dla Androida: HUD z głosem, Jarvis Live
z kamerą, „Jarvis widzi ekran”, centrum dnia z zadaniami, pamięć i nawyki,
terminal łączności (SMS), agent ułatwień dostępu, skaner dokumentów, tryb
hełmu z napisami na żywo, radar okolicy, hologram Pepper’s ghost, sterowanie
TV przez DIAL/Wake-on-LAN, automatyzacje, pamięć długoterminowa, briefing
poranny i wieczorny, tarcza antyoszustwowa, streszczanie powiadomień, własne
protokoły głosowe, widżety/foldery launchera, szyfrowane kopie ustawień
i motywy zbroi (J.A.R.V.I.S., Mark 42, War Machine, Stealth, Hulkbuster,
Mark III, F.R.I.D.A.Y.).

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

**Tryb TYLKO STARK** (panel kontrolny → „TYLKO STARK”, Ustawienia → Wygląd
albo komenda „tylko stark”) jest domyślnie wyłączony. Łączy pełny HUD,
immersive na wszystkich ekranach Stark HUD, pasek Starka nad aplikacjami,
konfigurowalne gesty lewej/prawej/dolnej krawędzi z wyjątkami aplikacji,
panel szybkich ustawień (latarka, DND, głośność, jasność, Wi-Fi/Bluetooth/
tryb samolotowy przez oficjalne panele), grupowane powiadomienia z akcjami
i wyciszaniem na godzinę, kafelek szybkich ustawień Androida, opcjonalny
ekran Starka po systemowym odblokowaniu (pokazuje się tylko raz na jedno
odblokowanie, dopiero po PIN-ie/odcisku Androida i nie wraca po wejściu do
HUD-a) oraz prawdziwą, minimalną
przeglądarkę Starka mogącą trzymać rolę domyślnej przeglądarki. Panel trybu
pokazuje checklistę launchera, powiadomień, agenta, administratora blokady,
przeglądarki, nakładki, kafelka, DND i jasności systemowej z przejściami do
oficjalnych ustawień. Stark HUD nie deklaruje roli telefonu, SMS ani
asystenta głosowego bez pełnych modułów dialera/SMS/VoiceInteraction.
Bez roota Android nadal kontroluje PIN/odcisk, ustawienia, instalator,
uprawnienia, połączenia i ostatnie aplikacje.

Klucz Gemini API jest przechowywany w postaci zaszyfrowanej kluczem z Android
Keystore i nie trafia do kopii zapasowej ani eksportu ustawień.

> **Status:** projekt osobisty, aktywnie rozwijany. Najnowsze wydanie buduje się
> automatycznie w GitHub Actions, ale aplikacja nie jest jeszcze wydaniem
> stabilnym w sensie produkcyjnym — testuj na własnym telefonie i trzymaj
> zapasowy launcher.

## Maksymalny pakiet po #56 — gdzie wejść

- **Jarvis na żywo:** panel kontrolny → „JARVIS LIVE”, Ustawienia → Jarvis
  na żywo albo komenda „jarvis live”. Prawdziwa sesja Gemini Live
  (`BidiGenerateContent`) przez WebSocket: mikrofon 16 kHz PCM, odpowiedź
  24 kHz PCM, transkrypcje, przerywanie Jarvisa w trakcie odpowiedzi
  (lokalna bramka echa chroni przed samoprzerywaniem na głośniku; czułość
  niska/normalna/wysoka i przycisk PRZERWIJ na ekranie Live), status
  połączenia/słuchania/mówienia i przycisk STOP. Kamera jest osobno
  włączana, pokazuje wyraźny wskaźnik i wysyła JPEG maks. 1 fps tylko podczas
  sesji; przyciski „Co widzisz?”, „Przeczytaj to” i „Przetłumacz napis”
  działają w tej samej sesji. Stark HUD nie zapisuje audio/wideo. Dostępność
  modelu Live zależy od klucza/projektu Gemini; model można zmienić
  w Ustawieniach (domyślnie `gemini-live-1`). Przy błędzie Live ekran oferuje
  fallback do dotychczasowego trybu komend.
- **Jarvis widzi ekran:** panel kontrolny → „WIDZI EKRAN” albo komendy
  „streść to”, „przetłumacz to”, „odpowiedz mu”. Po starcie masz 6 sekund na
  otwarcie docelowej aplikacji. Agent odczytuje tekst z ułatwień dostępu
  i przygotowuje opcjonalny zrzut (Android 11+; okna zabezpieczone mogą go
  blokować). Przed wysłaniem do Gemini zawsze widzisz zredagowany podgląd
  i wybierasz: tekst, tekst+zrzut albo anulowanie. Odpowiedź jest wyłącznie
  propozycją do edycji/skopiowania/udostępnienia — nigdy nie wysyła się sama.
  Historia trzyma maks. 10 krótkich wyników, bez zrzutów, i da się ją wyczyścić.
- **Pamięć i nawyki:** panel kontrolny → „PAMIĘĆ I NAWYKI”, komendy
  „zapamiętaj, że…”, „co pamiętasz?”, „zapomnij <fakt>”. Ekran pozwala
  dodawać/edytować/usuwać fakty, pokazuje lokalne podsumowanie i propozycje
  automatyzacji po co najmniej 3 użyciach bezpiecznej komendy o tej samej
  godzinie. Automatyzacja powstaje tylko po zatwierdzeniu. Uczenie można
  wyłączyć, a historię nawyków usunąć; połączenia, SMS-y, agent i zakupy
  nie są zapisywane jako nawyki.
- **Centrum dnia:** panel kontrolny → „CENTRUM DNIA” albo komenda
  „centrum dnia”. Łączy pogodę, kalendarz, zadania/przypomnienia lokalne,
  powiadomienia i baterię. Zadania dodasz dotykiem albo głosowo:
  „dodaj zadanie kupić mleko”, „przypomnij mi za 30 minut zadzwonić”.
  Brak zgody na kalendarz/powiadomienia pokazuje status i przejście do
  konfiguracji. Briefing poranny i wieczorny korzystają z centrum dnia.
- **Studio launchera:** panel kontrolny → „STUDIO LAUNCHERA” albo komenda
  „widżety”. Własne panele HUD, widżety Androida przez `AppWidgetHost`
  (zgoda systemowa na każdy widżet), foldery aplikacji, przypięte aplikacje,
  wyszukiwanie w szufladzie, porządkowanie orbity według użycia, style ikon
  (domyślnie HUD; do wyboru oryginalne/HUD/mono/kontur), tapeta Starka na
  ekran główny i/lub blokady,
  animacja startowa oraz tryb ograniczonych animacji. Przytrzymanie aplikacji
  w szufladzie: orbita, przypnij, folder, ukryj, informacje, odinstaluj.
- **Bezpieczeństwo:** panel kontrolny → „BEZPIECZEŃSTWO”. Opcjonalna blokada
  pamięci/tarczy/bezpieczeństwa biometrią lub PIN-em urządzenia (domyślnie
  wyłączona), automatyczne kopie szyfrowane Android Keystore, eksport/import
  kopii z hasłem (AES-GCM + PBKDF2; stare JSON nadal działają), ekran
  diagnostyki, ostatni błąd, eksport zredagowanego raportu i status podpisu.
  Własny klucz release nie jest generowany ani commitowany; ekran pokazuje
  bezpieczną ścieżkę migracji przez GitHub Secrets i jednorazową reinstalację.
- **Efekty specjalne:** panel kontrolny → „EFEKTY SPECJALNE”.
  Radar okolicy pokazuje kompas i miejsca z OpenStreetMap/Overpass
  (© OpenStreetMap contributors, ODbL) tylko po zgodzie lokalizacji i kamery.
  Napisy w hełmie tłumaczą mowę na polski (język wybierasz w hełmie/panelu;
  mikrofon zatrzymuje się po wyłączeniu/wyjściu). Hologram Pepper’s ghost ma
  cztery odbicia rdzenia, regulację jasności i bezpieczne wyjście.
  Telewizor Hisense/VIDAA: wykrywanie SSDP, uruchamianie YouTube/Netflix
  przez DIAL i Wake-on-LAN; bez prywatnych protokołów VIDAA i zgadywania PIN-u.
  „Gdzie jest telefon” jest domyślnie wyłączone, wymaga podwójnego gwizdu
  lub klaśnięcia, pokazuje stałe powiadomienie, ma kalibrację/test i działa
  wyłącznie lokalnie.

## Jarvis Core na serwerze (ekran JARVIS)

Przycisk **„◉ J.A.R.V.I.S. CORE — ROZMOWA”** w doku na pierwszym ekranie HUD
otwiera rozmowę głosową i tekstową z Jarvis Core działającym na własnym
serwerze (panel `/jarvis/`, API `/jarvis/api/chat|stt|tts|history|status`):
nagrywanie z mikrofonu → rozpoznawanie mowy na serwerze → odpowiedź →
głos Gemini TTS z serwera (zapasowo głos telefonu). Ekran pokazuje stany
SŁUCHAM/MYŚLĘ/MÓWIĘ, historię rozmowy i szybkie komendy STATUS/BRIEFING/
BATERIA/MALINKA.

Autoryzacja: Jarvis Core ma **własne tokeny** — token urządzenia Stark
Control tu nie działa. Raz wygeneruj token w panelu Jarvisa na serwerze
(USTAWIENIA → „TOKEN DLA TELEFONU/MALINKI”) i wklej go na ekranie JARVIS.
Token zapisuje się tylko w telefonie, zaszyfrowany kluczem Android Keystore,
poza eksportem i kopiami ustawień; w kodzie aplikacji nie ma żadnych tokenów.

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

Aktualizacje: aplikacja sprawdza najpierw własny serwer **Stark Control**
(kanał `stable`, manifest
`https://193-31-28-67.sslip.io/updates/stark-hud/stable/manifest.json`)
i proponuje instalację nowszego builda. Pobrany APK jest weryfikowany
rozmiarem i sumą SHA256 z manifestu przed przekazaniem do instalatora.
Stark Control jest źródłem głównym zawsze, gdy manifest jest osiągalny
i prawidłowy — nawet jeśli zapasowe wydanie GitHuba ma wyższy numer
(numeracja GitHuba rośnie szybciej, bo liczy każde uruchomienie CI).
Dopiero gdy serwer Stark Control jest niedostępny albo manifest jest
nieprawidłowy, aplikacja przechodzi zapasowo na najnowsze wydanie
z GitHuba i pobiera asset `StarkHUD.apk` bezpośrednio w aplikacji.
Kliknięcie „Instaluj” nigdy nie otwiera przeglądarki ani strony wydania;
przy błędzie aplikacja pokazuje dokładny powód i pozwala spróbować
ponownie. Pobieranie APK ponawia się automatycznie do 3 prób, a urwany
transfer jest wznawiany przez Range + If-Range (ETag), gdy serwer to
obsługuje; przed instalacją rozmiar i SHA256 muszą zgadzać się
z manifestem, a komunikat błędu pokazuje prawdziwą liczbę pobranych
bajtów. Źródło
aktualizacji jest zawsze pokazane w dialogu i w **Ustawienia → System →
Źródło aktualizacji** (razem z serwerem, kanałem i ostatnim sprawdzeniem).
Poprzednie wydania zostają w GitHub Releases, więc można wrócić do
starszej wersji.

Publikowanie nowej wersji na własnym serwerze: po wydaniu builda w GitHub
Actions wgraj APK w panelu Stark Control jako wydanie projektu `stark-hud`,
kanał `stable`, wersja `build-N` (np. `build-76`) i opublikuj je. Bez tego
manifest będzie wskazywał poprzedni build. Uwaga: adres `sslip.io` jest
tymczasowy (serwer Stark Control działa na VPS DeinServerHost) — po
przepięciu na własną domenę trzeba zaktualizować adres serwera w aplikacji;
do tego czasu zapasowy GitHub chroni aktualizacje przed awarią serwera.

### Centrum serwera (połączenie ze Stark Control)

Opcjonalnie telefon może połączyć się z własnym serwerem Stark Control:
**panel kontrolny → „CENTRUM SERWERA”**, **Ustawienia → Centrum serwera**
albo komenda „serwer”. Parowanie jest dobrowolne — kod generujesz w panelu
Stark Control w zakładce **Urządzenia** i wpisujesz go w Centrum serwera.
Bez parowania aplikacja działa jak dotąd, a telefon niczego okresowo nie
wysyła. Po sparowaniu telefon wysyła tylko nazwę i model urządzenia,
wersję Stark HUD, poziom baterii i status aktualizacji (bez IMEI, numerów
seryjnych i lokalizacji); token urządzenia jest zaszyfrowany kluczem
Android Keystore i nie trafia do kopii ustawień.

W Centrum serwera zobaczysz monitoring VPS (CPU, RAM, dysk, usługi,
ważność VPS), ostatni build i kolejkę Stark Build, alerty, historię wersji
z rollbackiem, pliki serwera (pobieranie do Pobranych i wysyłka z telefonu,
limit 100 MB) oraz dziennik zdarzeń. Przyciski „Zbuduj aktualizację”,
„Backup serwera” i „Zweryfikuj backup” działają po potwierdzeniu; te same
akcje wywołują komendy „zbuduj aktualizację” i „backup serwera” (samo
„backup”/„kopia” nadal oznacza kopię ustawień telefonu). Komendy „sprawdź
serwer” i „ostatni build” odpowiadają danymi z serwera.

Po sparowaniu polecenia z panelu (powiadomienie, sprawdzenie aktualizacji,
status, prośba o kopię ustawień) docierają **szybkim kanałem
(long-polling), nie push FCM**: telefon trzyma połączenie
`GET /api/device/commands/wait?timeout=25` i dostaje polecenie od razu,
gdy aplikacja działa. Kanał pauzuje przy braku sieci, niskiej baterii
i trybie oszczędnym, a po błędzie wraca z backoff 5–60 s. Fallback bez
zmian: sprawdzanie co ok. 15 minut i przy otwarciu aplikacji oraz Centrum
serwera; po restarcie telefonu wszystko wraca po pierwszym otwarciu
Stark HUD. Starszy serwer bez endpointu kanału zostaje przy samym
fallbacku okresowym. Polecenia z kanału i z heartbeat idą tą samą
ścieżką, z potwierdzeniem (ack) i deduplikacją po id.

Telefon ma **stabilny ID instalacji**: losowy UUID generowany raz przez
aplikację i trzymany poza kopią ustawień, wysyłany jako `install_id`
przy parowaniu i heartbeat. Serwer trzyma tylko jego hash, więc ponowne
parowanie tego samego telefonu nie tworzy duplikatu urządzenia. To nie
jest IMEI ani numer seryjny; nowy ID powstaje dopiero po wyczyszczeniu
danych aplikacji albo reinstalacji.

Ekran **DIAGNOSTYKA / PROFESJONALIZACJA** otwierasz z **Centrum serwera**,
z **Ustawień → Diagnostyka / profesjonalizacja** albo komendą
„diagnostyka”. Pokazuje wersję HUD/build, sparowanie, ostatni heartbeat,
stan szybkiego kanału, kolejkę i błędy poleceń, baterię oraz lokalny
dziennik awarii (maks. 10 wpisów z 30 dni, tylko na telefonie).
Raport diagnostyki udostępnisz albo zapiszesz do Pobranych — bez
tokenów, haseł, kodów parowania i pełnego ID instalacji. Komenda
„stan zbroi” nadal pokazuje dotychczasową diagnostykę.

Powiadomienia Androida z kanału „Serwer Stark” informują m.in.
o nowym i padniętym buildzie, niedostępności i powrocie serwera oraz małym
miejscu na dysku.

Kanał aktualizacji (stable/beta) wybierasz w Centrum serwera; domyślnie
jest stable jak dotąd. Kanał beta pobiera manifest beta z serwera i przy
jego braku zgłasza błąd zamiast instalować wersję stable albo z GitHuba.
Rollback wydania zmienia opublikowaną wersję na serwerze, ale Android
zwykle odmawia instalacji starszego `versionCode` na nowszy, więc telefon
z nowszym buildem może nie przyjąć cofniętej wersji jako aktualizacji.

Kopia ustawień na serwerze jest szyfrowana Twoim hasłem (PBKDF2 + AES-GCM)
jeszcze na telefonie — serwer przechowuje tylko szyfrogram, a hasło nie
jest zapisywane i podajesz je przy każdej wysyłce/pobraniu. Kopia nie
zawiera klucza Gemini ani tokenu serwera. Przy konflikcie rewizji
aplikacja nie nadpisuje kopii po cichu, tylko prosi o pobranie nowszej
wersji najpierw. Urządzenie odłączysz w Centrum serwera (token kasowany
lokalnie) albo w panelu Stark Control.

### Automatyzacje Jarvisa

Ekran **AUTOMATYZACJE JARVISA** otwierasz z **Ustawień → Automatyzacje
Jarvisa**, z **Centrum serwera → Automatyzacje Jarvisa** albo komendą
„automatyzacje” (głosowo lub tekstowo). W jednym miejscu są reguły
telefonu, powiadomienia i polecenia z serwera, lista reguł z serwera
(jeśli Stark Control przysyła ją w heartbeat jako `automations`) oraz
własne reguły głosowe (dodawanie, włączanie/wyłączanie, test, usuwanie).

Nowe reguły telefonu są **domyślnie wyłączone** i działają też bez
parowania z serwerem:

- **Poranny briefing o godzinie** (domyślnie 07:30) — powiadomienie HUD
  z baterią, zadaniami, a po sparowaniu też podsumowaniem serwera. To
  osobna reguła od briefingu po porannym odblokowaniu telefonu.
- **Wieczorne przypomnienie o kopii ustawień** (domyślnie 21:30) — tylko
  przypomnienie. Zaszyfrowaną kopię wysyłasz sam w Centrum serwera,
  podając hasło kopii; hasło nie jest przechowywane na telefonie, więc
  automatyzacja sama kopii nie wyśle.
- **Niska bateria: propozycja oszczędzania** (domyślnie próg 20%) — tylko
  powiadomienie z propozycją trybu oszczędnego i przyciskiem do ustawień
  baterii Androida. Aplikacja sama niczego nie zmienia w telefonie, a
  propozycja nie powtarza się w tym samym cyklu rozładowania.

Każda reguła ma włącz/wyłącz, ustawienie godziny albo progu i akcję
testową oznaczoną jako TEST (nic nie jest wtedy wysyłane). Komenda „test
automatyzacji” wysyła próbne powiadomienie HUD. Godziny alarmów są
niedokładne (Android może je przesunąć o kilka minut), a po restarcie
telefonu reguły wracają po pierwszym otwarciu Stark HUD.

Po sparowaniu powiadomienia z serwera są domyślnie włączone (przełącznik
w Centrum serwera i na ekranie automatyzacji): nowy i padnięty build,
niedostępność i powrót serwera, mało dysku oraz alerty serwera/buildów
jako powiadomienia HUD, bez duplikatów przy kolejnych sprawdzeniach.
Polecenia automatyzacji z panelu Stark Control docierają szybkim kanałem
(long-polling, nie push FCM) po sparowaniu, a w fallbacku przy okresowym
sprawdzeniu co ok. 15 minut. Silnik reguł serwera
wysyła je jako powiadomienia `notify` z gotową treścią (poranny briefing,
wieczorne przypomnienie o kopii, alerty i buildy) — telefon rozpoznaje je
i pokazuje z właściwym tytułem oraz panelem po kliknięciu, a przełącznik
powiadomień z serwera je wstrzymuje. Telefon obsługuje też bezpośrednie
typy poleceń `morning_briefing`, `evening_backup_reminder` i
`server_alert` (z aliasami i prefiksem `automation_`).
Reguły zdefiniowane na serwerze włączasz i wyłączasz w Stark Control
(panel WWW albo aplikacja → Automatyzacje); na serwerze powiadomienia o
buildach i alertach są domyślnie włączone, a briefing i przypomnienie o
kopii domyślnie wyłączone. Włącz briefing i przypomnienie tylko w jednym
miejscu — na telefonie albo na serwerze — żeby nie przychodziły
podwójnie. Gdy serwer przyśle listę reguł w heartbeat (`automations`),
telefon pokazuje ich stan na ekranie automatyzacji.

### Stały podpis APK i jednorazowa migracja

Każdy build Stark HUD — z GitHub Actions, ze Stark Build na VPS i lokalny —
jest podpisywany tym samym wspólnym certyfikatem z pliku
`keystore/debug.keystore` w repozytorium (jawny `signingConfig` w
`app/build.gradle.kts`). To ważne, bo Android instaluje aktualizację tylko
wtedy, gdy jej podpis zgadza się z podpisem zainstalowanej wersji; inny
certyfikat kończy się komunikatem „Nie zainstalowano aplikacji”.

Wcześniejsze buildy z GitHub Actions były podpisywane losowym certyfikatem
generowanym na maszynie CI, więc wersja zainstalowana z GitHuba (np. 1.0.70)
nie przyjmie aktualizacji podpisanej wspólnym kluczem. Potrzebna jest
jednorazowa migracja z zachowaniem ustawień:

1. W starej wersji wyeksportuj kopię ustawień z hasłem (panel
   **BEZPIECZEŃSTWO** → eksport kopii z hasłem) i zapisz plik poza
   aplikacją, np. w folderze Pobrane. Zapamiętaj hasło kopii.
2. Pobierz nowy APK podpisany wspólnym kluczem (build-77 lub nowszy ze
   Stark Control) i miej go pod ręką przed odinstalowaniem.
3. Odinstaluj starą wersję Stark HUD. Ustawienia launchera domyślnego
   wrócą tymczasowo do systemowego launchera — to normalne.
4. Zainstaluj pobrany APK i otwórz Stark HUD.
5. Zaimportuj kopię ustawień z hasłem (panel **BEZPIECZEŃSTWO** → import),
   aby odzyskać ustawienia i protokoły.
6. Ustaw Stark HUD ponownie jako domyślny ekran główny i nadaj od nowa
   uprawnienia dla funkcji, z których korzystasz (**Ustawienia →
   Uprawnienia krok po kroku**). Klucz Gemini API nie jest w kopii —
   wpisz go ponownie w aplikacji.

Po tej migracji kolejne aktualizacje — ze Stark Control i zapasowo
z GitHuba — będą instalować się normalnie, bez odinstalowywania
i bez utraty ustawień, bo wszystkie buildy mają ten sam podpis.

## Uprawnienia — po co są

| Uprawnienie | Funkcja |
|---|---|
| Mikrofon | komendy, Jarvis Live, napisy w hełmie, opcjonalne wykrywanie gwizdu/klaskania |
| Kamera | skaner, hełm, radar, kamera Jarvis Live po włączeniu |
| SMS (odczyt/wysyłka) | terminal łączności |
| Kontakty, telefon | dzwonienie i rozpoznawanie rozmówców |
| Kalendarz | centrum dnia i briefingi |
| Lokalizacja | pogoda, radar okolicy |
| Powiadomienia (dostęp) | pasek Starka, streszczenia, tarcza |
| Ułatwienia dostępu (agent) | pasek, gesty, agent, odczyt ekranu po potwierdzeniu |
| Biometria | opcjonalna blokada wrażliwych paneli |
| Wi-Fi multicast | wykrywanie telewizora SSDP/DIAL w sieci lokalnej |
| Administrator urządzenia | blokada ekranu komendą |
| Instalowanie aplikacji | aktualizacje ze Stark Control (zapasowo GitHub) |

Nie wyłączaj skanowania Play Protect ani innych zabezpieczeń tylko po to, żeby
aplikacja działała — jeśli telefon blokuje instalację lub agenta, najpierw
sprawdź, co dokładnie zgłasza.

## Prywatność

- Klucz Gemini API jest przechowywany lokalnie na telefonie i nie jest
  dołączany do eksportu ustawień ani automatycznych kopii.
- Automatyczne kopie ustawień zapisują się raz dziennie w prywatnym katalogu
  aplikacji, są szyfrowane kluczem Android Keystore i mają rotację do 7 kopii.
  Nie zawierają klucza Gemini, raportów awarii, historii tarczy/ekranu/nawyków
  ani danych TV/widżetów. Kopie lokalne nie zadziałają po reinstalacji; do
  przeniesienia ustawień służy eksport z hasłem. Stare kopie JSON są nadal
  obsługiwane przy imporcie/przywracaniu.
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
  Google tylko, gdy korzystasz z funkcji AI w chmurze. Jarvis Live strumieniuje
  mikrofon, a po włączeniu kamery także klatki obrazu, wyłącznie podczas sesji.
  „Jarvis widzi ekran” wymaga potwierdzenia podglądu przed każdym wysłaniem.
- Pogoda pobierana jest z Open-Meteo. Radar pobiera miejsca z Overpass/
  OpenStreetMap tylko po otwarciu radaru; wyniki są cache’owane w pamięci
  procesu i ograniczone promieniem, bez ciągłego śledzenia.
- Wykrywanie gwizdu/klaskania przetwarza dźwięk lokalnie i nie zapisuje PCM.
- Sterowanie TV komunikuje się tylko z prywatnymi adresami IP w sieci lokalnej
  przez SSDP/DIAL/Wake-on-LAN.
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
też bez nich (fonty systemowe, brak gestów w warsztacie). Do podpisania APK
wymagany jest plik `keystore/debug.keystore` z repozytorium — bez niego
build kończy się błędem podpisu (świadomie, żeby nie powstał APK z innym
certyfikatem niż wydania).

## Znane ograniczenia

- APK jest budowany jako **debug** i podpisywany wspólnym kluczem debug
  z repozytorium (`keystore/debug.keystore`, jawny `signingConfig`
  w `app/build.gradle.kts`) — ten sam certyfikat mają buildy z GitHub
  Actions, ze Stark Build i lokalne, więc aktualizacje instalują się na
  poprzednią wersję. Build bez tego pliku keystore celowo kończy się
  błędem podpisu, zamiast po cichu użyć innego klucza. Gradle ma
  przygotowaną opcjonalną konfigurację release czytaną z sekretów
  środowiskowych, ale workflow nadal buduje debug; aktywacja własnego
  klucza wymaga sekretów GitHub Actions, zmiany workflow i jednorazowej
  reinstalacji po eksporcie kopii z hasłem.
- Gemini Live jest usługą preview i zależy od modelu/limitów klucza Gemini.
  Sesja może zostać zakończona przez serwer; aplikacja pokazuje błąd po polsku
  i oferuje tryb komend.
- Pełny pilot Hisense/VIDAA nie jest obiecany: bez publicznego API i bez
  modelu/wersji oprogramowania TV dostępne są tylko SSDP/DIAL/Wake-on-LAN.
- `targetSdk` to 35 przy `compileSdk` 36.
- Główny ekran (`MainActivity.kt`) jest duży; refaktoryzacja na mniejsze
  moduły jest w planie stabilizacji.

Plan dalszych prac: [ROADMAP.md](ROADMAP.md).
