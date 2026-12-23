# Stark HUD – lista pomysłów (roadmapa)

Stan: **Mark 50+ / maksymalny pakiet po #56** (Jarvis Live z kamerą, Jarvis widzi ekran, pamięć/nawyki, centrum dnia, studio launchera z widżetami/folderami, bezpieczeństwo z szyfrowanymi kopiami/biometrią/diagnostyką, radar, napisy w hełmie, hologram Pepper’s ghost, TV DIAL/WoL i „gdzie jest telefon”); wcześniej pakiet pełnego HUD-a (stabilizacja: normalne repo, CI z testami i lintem, targetSdk 35, szyfrowany klucz API, tarcza antyoszustwowa z ekranem i historią, poranny briefing, streszczanie powiadomień, motywy zbroi, tryb pełnego HUD-a z własnym paskiem/panelem/orbitą i gestami krawędziowymi, komendy offline, ekran uprawnień krok po kroku, własne protokoły głosowe oraz automatyczne kopie ustawień z rotacją); wcześniej Mark 35 (poprawki stabilności); wcześniej Mark 33 (pasek Starka z powiadomieniami, także eksperymentalnie w całym telefonie); wcześniej Mark 30 (realistyczny terminal łączności: deszyfrowanie, pełnoekranowa transmisja, kartoteka, dźwięki, paralaksa); wcześniej Mark 28 (wizja w hełmie, warsztat hologramów z gestami, agent, automatyzacje AI, pamięć długoterminowa).
Play Protect: skanowanie wyłączone przez użytkownika, żeby agent (ułatwienia dostępu) mógł działać.

## Do zrobienia – priorytet
1. ✅ **Jarvis na żywo** – Gemini Live przez WebSocket, przerywanie, transkrypcje, kamera 1 fps po włączeniu i fallback do trybu komend. Dostępność modelu zależy od klucza Gemini.
2. ✅ **Jarvis widzi ekran** – „streść to”, „przetłumacz to”, „odpowiedz mu”; podgląd po redakcji i potwierdzenie przed wysłaniem, odpowiedź tylko jako propozycja.
3. ✅ **Jarvis uczy się nawyków** – lokalne bezpieczne komendy + godzina, propozycje automatyzacji do zatwierdzenia, wyłączanie i czyszczenie historii.
4. ✅/częściowo **Centrum dnia** – kalendarz, pogoda, zadania, powiadomienia, bateria, briefing poranny/wieczorny. Bez funkcji samochodowych.
5. **Baza Stark Tower** – Galaxy S21 FE jako stała stacja Jarvisa w domu (nasłuch, kamera-strażnik, łączność z S26 przez Wi-Fi).
6. **Gesty nad ekranem** – machnięcie dłonią nad telefonem bez dotykania (panel, cisza, muzyka).

## Extra zaawansowane
7. ✅ **Hologram Pepper’s ghost** – cztery odbicia rdzenia na plastikową piramidę, jasność i bezpieczne wyjście.
8. **Protokół Research** – „Jarvis, zbadaj temat X na jutro”: Jarvis szuka w internecie (Gemini z Google Search) i przygotowuje raport w HUD.
9. ✅ **Tarcza antyoszustwowa** – Jarvis sprawdza SMS-y i linki (np. fałszywe „dopłaty do paczki”) i ostrzega.
10. ✅ **Napisy na żywo w hełmie** – rozpoznawanie mowy, wybór języka, tłumaczenie na polski i zatrzymanie mikrofonu.
11. ~~**Czarna skrzynka w aucie**~~ – skreślone: użytkownik nie ma samochodu, nie dodawać funkcji samochodowych.
12. **Skan 3D obiektów** – obejście przedmiotu kamerą i hologram w warsztacie (eksperymentalne).

## Jeszcze lepsze
13. **E.D.I.T.H. – prawdziwe okulary AR** – widok hełmu wyświetlany w okularach AR na USB-C (np. XREAL / VITURE), telefon w kieszeni.
14. ✅/częściowo **Radar okolicy** – kompas i znaczniki miejsc OpenStreetMap w obrazie kamery; to podpowiedź, nie pełna nawigacja AR.
15. **Jarvis w uchu (Galaxy Buds)** – przytrzymanie słuchawki budzi Jarvisa, telefon zostaje w kieszeni.
16. **Skan biometryczny** – puls z palca przyłożonego do aparatu i lampy, animacja „skanu” jak u Starka (orientacyjnie, nie medycznie).
17. ✅/częściowo **Sterowanie telewizorem Hisense/VIDAA** – SSDP, DIAL YouTube/Netflix, test połączenia i Wake-on-LAN. Pełny pilot wymaga modelu/wersji oprogramowania i publicznego/bezpiecznego protokołu; nie używamy zgadywanego MQTT/PIN-u ani certyfikatów z aplikacji producenta.
18. **Protokół „Dom, słodki dom”** – po powrocie: telewizor, muzyka, powitanie, odczyt wiadomości z dnia.

19. ✅ (Mark 29) **Terminal łączności (wiadomości w stylu Starka)** – własny ekran SMS w HUD: lista rozmów jako hologramy, czytanie i odpisywanie (READ_SMS + SEND_SMS), Jarvis czyta i streszcza, dyktowanie odpowiedzi. Bez RCS (czaty RCS są widoczne tylko w Samsung Messages / Google Messages). Opcjonalnie: wygląd prawdziwej aplikacji przez Good Lock → Theme Park.

## Starsze z listy
- Kafelek i komendy na Galaxy Watch.
- Panele: dom (SmartThings), zdrowie (Samsung Health), zdjęcia, przeglądarka.
- J.A.R.V.I.S. na PC (gdy będzie komputer).

## Zrobione w pakiecie pełnego HUD-a
- ✅ Tryb pełnego HUD-a: immersyjny ekran główny, własny pasek stanu, panel powiadomień/centrum sterowania, orbitalne aplikacje z etykietami, pasek Starka w innych aplikacjach, opcjonalne gesty krawędziowe i bezpieczny powrót do poprzedniego wyglądu (w granicach Androida bez roota/custom ROM-u).
- ✅ Ekran tarczy antyoszustwowej z historią prób, statusem dostępu do powiadomień i komendą „test tarczy”.
- ✅ Komendy offline: latarka, budzik/alarm, minutnik, muzyka i dzwonienie z potwierdzeniem.
- ✅ Ekran uprawnień krok po kroku ze statusem i wyjaśnieniami.
- ✅ Własne protokoły głosowe: tworzenie, lista, uruchamianie, edycja i usuwanie bezpiecznych sekwencji komend.
- ✅ Automatyczne kopie ustawień raz dziennie, rotacja do 7 kopii i przywracanie ostatniej, bez klucza Gemini i historii tarczy.

## Zrobione w maksymalnym pakiecie po #56
- ✅ Jarvis Live, Jarvis widzi ekran, pamięć/nawyki, centrum dnia i zadania.
- ✅ Studio launchera: widżety HUD/Androida, foldery, przypięte, style ikon, tapety, ograniczone animacje.
- ✅ Bezpieczeństwo: kopie z hasłem i lokalne szyfrowane, biometria/PIN, diagnostyka, status podpisu i ścieżka migracji klucza release.
- ✅ Radar OpenStreetMap, napisy w hełmie, hologram Pepper’s ghost, TV SSDP/DIAL/WoL, „gdzie jest telefon” na podwójny gwizd/klaśnięcie.

## Aktualizacje z własnego serwera
- ✅ Aktualizacje Stark HUD ze Stark Control (kanał stable, manifest HTTPS, weryfikacja rozmiaru i SHA256 APK przed instalacją, status źródła w ustawieniach) z jawnym zapasowym GitHubem, gdy serwer jest niedostępny. Nowe APK publikuje się w panelu Stark Control jako `stark-hud` / `stable` / `build-N`. Serwer przeniesiony na nowy VPS DeinServerHost (`https://193-31-28-67.sslip.io`); adres `sslip.io` jest tymczasowy, docelowo własna domena i aktualizacja adresu serwera w aplikacji.

## Skreślone
- Funkcje samochodowe, w tym czarna skrzynka w aucie.
