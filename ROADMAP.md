# Stark HUD – lista pomysłów (roadmapa)

Stan: **Mark 50+** (stabilizacja: normalne repo, CI z testami i lintem, targetSdk 35, szyfrowany klucz API, tarcza antyoszustwowa, poranny briefing, streszczanie powiadomień, motywy zbroi); wcześniej Mark 35 (poprawki stabilności); wcześniej Mark 33 (pasek Starka z powiadomieniami, także eksperymentalnie w całym telefonie); wcześniej Mark 30 (realistyczny terminal łączności: deszyfrowanie, pełnoekranowa transmisja, kartoteka, dźwięki, paralaksa); wcześniej Mark 28 (wizja w hełmie, warsztat hologramów z gestami, agent, automatyzacje AI, pamięć długoterminowa, parking).
Play Protect: skanowanie wyłączone przez użytkownika, żeby agent (ułatwienia dostępu) mógł działać.

## Do zrobienia – priorytet
1. **Jarvis na żywo** – rozmowa w czasie rzeczywistym (Gemini Live), przerywanie w pół zdania, kamera na żywo.
2. **Jarvis widzi ekran** – w dowolnej aplikacji: „streść to”, „przetłumacz to”, „odpowiedz mu” (przez usługę agenta).
3. **Jarvis uczy się nawyków** – sam proponuje automatyzacje na podstawie statystyk użycia aplikacji.
4. **Jarvis działa sam** – czytanie i odpisywanie na wiadomości głosem w aucie, poranny plan dnia (kalendarz, pogoda, korki).
5. **Baza Stark Tower** – Galaxy S21 FE jako stała stacja Jarvisa w domu (nasłuch, kamera-strażnik, łączność z S26 przez Wi-Fi).
6. **Gesty nad ekranem** – machnięcie dłonią nad telefonem bez dotykania (panel, cisza, muzyka).

## Extra zaawansowane
7. **Prawdziwy hologram na biurku** – tryb do plastikowej piramidy (efekt Pepper's ghost): hologram 3D unosi się nad telefonem.
8. **Protokół Research** – „Jarvis, zbadaj temat X na jutro”: Jarvis szuka w internecie (Gemini z Google Search) i przygotowuje raport w HUD.
9. ✅ **Tarcza antyoszustwowa** – Jarvis sprawdza SMS-y i linki (np. fałszywe „dopłaty do paczki”) i ostrzega.
10. **Napisy na żywo w hełmie** – rozmowa z obcokrajowcem: jego mowa pojawia się przetłumaczona w widoku hełmu.
11. **Czarna skrzynka w aucie** – wykrycie mocnego uderzenia, odliczanie, a bez odpowiedzi SMS z lokalizacją do osoby awaryjnej.
12. **Skan 3D obiektów** – obejście przedmiotu kamerą i hologram w warsztacie (eksperymentalne).

## Jeszcze lepsze
13. **E.D.I.T.H. – prawdziwe okulary AR** – widok hełmu wyświetlany w okularach AR na USB-C (np. XREAL / VITURE), telefon w kieszeni.
14. **Nawigacja AR i radar** – strzałki i znaczniki miejsc (sklepy, stacje, przystanki z OpenStreetMap) unoszące się w obrazie z kamery; radar okolicy w HUD.
15. **Jarvis w uchu (Galaxy Buds)** – przytrzymanie słuchawki budzi Jarvisa, telefon zostaje w kieszeni.
16. **Skan biometryczny** – puls z palca przyłożonego do aparatu i lampy, animacja „skanu” jak u Starka (orientacyjnie, nie medycznie).
17. **Sterowanie telewizorem Hisense/VIDAA** – TV użytkownika ma system VIDAA (pilot: aplikacja VIDAA). Plan: (a) Wake-on-LAN = włączanie, (b) DIAL = „puść X na YouTube/Netflix na TV”, (c) wbudowany broker MQTT TV (port 36669, parowanie PIN-em z ekranu) = głośność, wyłączanie, źródła, klawisze; nowsze firmware mogą wymagać certyfikatu klienta – sprawdzić na modelu użytkownika, (d) awaryjnie agent klikający w aplikacji VIDAA. Potrzebny model TV i wersja oprogramowania.
18. **Protokół „Dom, słodki dom”** – po powrocie: telewizor, muzyka, powitanie, odczyt wiadomości z dnia.

19. ✅ (Mark 29) **Terminal łączności (wiadomości w stylu Starka)** – własny ekran SMS w HUD: lista rozmów jako hologramy, czytanie i odpisywanie (READ_SMS + SEND_SMS), Jarvis czyta i streszcza, dyktowanie odpowiedzi. Bez RCS (czaty RCS są widoczne tylko w Samsung Messages / Google Messages). Opcjonalnie: wygląd prawdziwej aplikacji przez Good Lock → Theme Park.

## Starsze z listy
- Kafelek i komendy na Galaxy Watch.
- Panele: dom (SmartThings), zdrowie (Samsung Health), zdjęcia, przeglądarka.
- J.A.R.V.I.S. na PC (gdy będzie komputer).

## Skreślone
- Drugi ekran z widżetami.
