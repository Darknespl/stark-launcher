package pl.darknespl.starkhud

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared full-screen Stark panel chrome used by shield, permissions and protocols. */
abstract class HudPanel(
    protected val a: MainActivity,
    private val host: FrameLayout,
    title: String,
    subtitle: String
) {
    protected val list: LinearLayout

    val isShown: Boolean
        get() = host.visibility == View.VISIBLE

    init {
        host.isClickable = true
        host.setBackgroundColor(Holo.PANEL)
        val scroll = ScrollView(a).apply { isFillViewport = true }
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(18), a.dp(20), a.dp(18), a.dp(24))
        }
        scroll.addView(root, ViewGroup.LayoutParams(Holo.MATCH, Holo.WRAP))

        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            Holo.label(a, title, 22f, Holo.WHITE, Fonts.display),
            LinearLayout.LayoutParams(0, Holo.WRAP, 1f)
        )
        head.addView(Holo.label(a, "[ X ]", 16f).apply {
            setPadding(a.dp(10), a.dp(8), a.dp(4), a.dp(8))
            contentDescription = "Zamknij panel"
            setOnClickListener { hide() }
        })
        root.addView(head)
        root.addView(Holo.label(a, subtitle, 11f, Holo.SOFT).apply {
            letterSpacing = 0.12f
            setPadding(0, a.dp(2), 0, a.dp(10))
        })

        list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        host.addView(scroll, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
    }

    protected fun section(title: String) {
        list.addView(Holo.label(a, "// $title", 11f, Holo.SOFT).apply {
            letterSpacing = 0.15f
            setPadding(a.dp(2), a.dp(18), 0, a.dp(6))
        })
    }

    protected fun row(title: String, value: String, action: () -> Unit) {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Holo.frame(a, 0x0C)
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            isClickable = true
            contentDescription = "$title, $value"
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                action()
            }
        }
        row.addView(Holo.label(a, title, 15f, Holo.WHITE), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        row.addView(Holo.label(a, value, 13f, Holo.CYAN, Fonts.mono))
        list.addView(row, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { bottomMargin = a.dp(6) })
    }

    protected fun info(text: String, color: Int = Holo.SOFT) {
        list.addView(Holo.label(a, text, 13f, color).apply {
            setPadding(a.dp(4), a.dp(6), a.dp(4), a.dp(8))
        })
    }

    abstract fun refresh()

    open fun onShow() {}
    open fun onHide() {}

    fun show() {
        onShow()
        refresh()
        host.visibility = View.VISIBLE
        if (a.prefs.reducedMotion) {
            host.alpha = 1f
            host.scaleX = 1f
            host.scaleY = 1f
            host.translationY = 0f
        } else {
            host.alpha = 0f
            host.translationY = 0f
            host.pivotX = host.width / 2f
            host.pivotY = host.height / 2f
            host.scaleX = 0.92f
            host.scaleY = 0.05f
            host.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                .setDuration(300).start()
        }
        a.onPanelVisibilityChanged()
    }

    fun hide() {
        if (host.visibility == View.VISIBLE) onHide()
        host.visibility = View.GONE
        a.onPanelVisibilityChanged()
    }
}

/** Anti-scam shield status, safe test and privacy-limited detection history. */
class ShieldPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "TARCZA", "J.A.R.V.I.S.  //  OCHRONA PRZED OSZUSTWAMI") {

    override fun refresh() {
        list.removeAllViews()
        val prefs = a.prefs
        val notifAccess = NotifService.enabled(a)
        val entries = PackageLogic.decodeScamHistory(prefs.scamHistory)

        section("STATUS")
        row("Tarcza antyoszustwowa", if (prefs.scamShield) "WŁ." else "WYŁ.") {
            prefs.scamShield = !prefs.scamShield
            refresh()
        }
        row("Dostęp do powiadomień", if (notifAccess) "AKTYWNY" else "WŁĄCZ ›") {
            if (!notifAccess) a.notifSetup()
        }
        row("Agent ułatwień dostępu", if (AgentService.instance != null) "AKTYWNY" else "OPCJONALNY ›") {
            if (AgentService.instance == null) a.agentSetup()
        }
        info(
            if (prefs.scamShield && notifAccess) {
                "Tarcza sprawdza treść powiadomień na telefonie i ostrzega głosem, gdy wiadomość wygląda na próbę wyłudzenia."
            } else {
                "Do pełnej ochrony włącz tarczę i dostęp Stark HUD do powiadomień. Bez dostępu tarcza nie widzi nowych SMS-ów ani komunikatów."
            }
        )

        section("TEST")
        row("Test tarczy", "URUCHOM ›") {
            a.testScamShield()
            refresh()
        }
        info("Test używa wymyślonej wiadomości. Nic nie jest wysyłane, a wynik trafia do historii jako wpis TEST.")

        section("HISTORIA WYKRYTYCH PRÓB")
        if (entries.isEmpty()) {
            info("Brak wykrytych prób. Historia zapisuje maksymalnie ${PackageLogic.MAX_SCAM_HISTORY} wpisów; linki i długie kody są ukrywane.")
        } else {
            val fmt = SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL"))
            for (entry in entries) {
                val title = (if (entry.test) "TEST · " else "") + entry.app.ifBlank { "Powiadomienie" }
                val detail = "${fmt.format(Date(entry.timeMs))} · ryzyko ${entry.score}/100\n${entry.snippet}"
                val card = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Holo.frame(a, 0x10, if (entry.score >= 60) Holo.WARN else Holo.LINE)
                    setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
                }
                card.addView(Holo.label(a, title, 14f, Holo.WHITE, Fonts.display))
                card.addView(Holo.label(a, detail, 13f, Holo.SOFT).apply { setPadding(0, a.dp(4), 0, 0) })
                list.addView(card, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { bottomMargin = a.dp(6) })
            }
            row("Wyczyść historię tarczy", "USUŃ ›") {
                a.clearScamHistory()
                refresh()
            }
        }
    }
}

/** Step-by-step permission centre. Every row is granted separately. */
class PermissionsPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "UPRAWNIENIA", "J.A.R.V.I.S.  //  KONFIGURACJA KROK PO KROKU") {

    private data class Item(val id: String, val title: String, val why: String)

    private val items = listOf(
        Item("home", "Ekran główny (HOME)", "Pozwala Stark HUD zastąpić oryginalny launcher po odblokowaniu telefonu."),
        Item("notifications", "Dostęp do powiadomień", "Pasek Starka, panel powiadomień, streszczenia i tarcza antyoszustwowa."),
        Item("accessibility", "Ułatwienia dostępu / agent", "Pasek, gesty, zadania agenta oraz odczyt ekranu po twoim potwierdzeniu."),
        Item("mic", "Mikrofon", "Komendy głosowe, Jarvis Live, napisy w hełmie i opcjonalne „gdzie jest telefon”."),
        Item("camera", "Kamera", "Skaner, hełm, radar i kamera Jarvis Live po świadomym włączeniu."),
        Item("location", "Lokalizacja", "Pogoda, radar okolicy i funkcje oparte o położenie."),
        Item("contacts", "Kontakty", "Dzwonienie i wiadomości do osób po imieniu."),
        Item("phone", "Telefon", "Bezpośrednie wykonywanie połączeń po komendzie głosowej."),
        Item("sms", "SMS: odczyt i wysyłka", "Terminal łączności Stark HUD."),
        Item("calendar", "Kalendarz", "Najbliższe wydarzenia w HUD i porannym briefingu."),
        Item("post_notifications", "Powiadomienia aplikacji", "Komunikaty Jarvisa, gdy HUD nie jest na ekranie."),
        Item("activity", "Aktywność fizyczna", "Licznik kroków w HUD."),
        Item("bluetooth", "Bluetooth", "Automatyzacje po połączeniu słuchawek i urządzeń."),
        Item("lock_admin", "Administrator blokady", "Blokowanie ekranu podwójnym stuknięciem; tylko ta jedna funkcja."),
        Item("install", "Instalowanie aktualizacji", "Instalacja nowych wydań Stark HUD z GitHuba.")
    )

    override fun refresh() {
        list.removeAllViews()
        info("Włączaj tylko te uprawnienia, z których korzystasz. Każde otwierasz osobno i możesz je później cofnąć w ustawieniach Androida.")
        section("KROKI KONFIGURACJI")
        for (item in items) {
            val (granted, status) = a.permissionStatus(item.id)
            row(item.title, if (granted) "✓ $status" else "$status ›") {
                a.permissionAction(item.id)
            }
            info(item.why)
        }
        section("ODŚWIEŻENIE")
        row("Sprawdź status ponownie", "ODŚWIEŻ ›") { refresh() }
    }
}

/** Built-in and user-defined voice protocols. */
class ProtocolsPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "PROTOKOŁY", "J.A.R.V.I.S.  //  WŁASNE SEKWENCJE KOMEND") {

    override fun refresh() {
        list.removeAllViews()
        section("PROTOKOŁY WBUDOWANE")
        for (name in listOf("Dobranoc", "Dzień dobry", "Impreza", "Skupienie")) {
            row(name, "URUCHOM ›") {
                hide()
                a.runPublic("protokół $name")
            }
        }

        section("MOJE PROTOKOŁY")
        val custom = a.customProtocols()
        if (custom.isEmpty()) {
            info("Nie masz jeszcze własnych protokołów. Przykład: „Wyjście do pracy” → latarka off; tryb nocny off; pogoda; panel.")
        } else {
            for (protocol in custom) {
                row(protocol.name, "${protocol.commands.size} KOMEND ›") {
                    a.showCustomProtocolMenu(protocol.name)
                }
                info(protocol.commands.joinToString("  ·  "))
            }
        }
        row("Nowy protokół", "DODAJ ›") { a.createCustomProtocolDialog() }
        info("Własny protokół może łączyć bezpieczne komendy lokalne. Nie wykona dowolnego kodu ani działań takich jak wysyłka SMS, zakupy, usuwanie czy dzwonienie.")
    }
}
