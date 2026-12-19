package pl.darknespl.starkhud

import android.app.AlertDialog
import android.app.NotificationManager
import android.app.StatusBarManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.Toast
import java.util.Locale

/**
 * Visible control room for the opt-in "TYLKO STARK" shell mode. Every missing
 * permission or role has a direct route to the official Android setting and a
 * plain-language explanation of what it unlocks.
 */
class TylkoStarkPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "TYLKO STARK", "J.A.R.V.I.S.  //  MAKSYMALNA NAKŁADKA BEZ ROOTA") {

    override fun refresh() {
        list.removeAllViews()
        val p = a.prefs
        val items = checklist()
        val progress = TylkoStarkLogic.checklistProgress(items)

        section("TRYB")
        row("TYLKO STARK", if (p.tylkoStark) "AKTYWNY" else "WYŁĄCZONY") {
            a.setTylkoStark(!p.tylkoStark)
            refresh()
        }
        info(
            "Gotowość checklisty: ${progress.done}/${progress.total} (${progress.percent}%). " +
                "Tryb jest domyślnie wyłączony i nie zmienia wyglądu po aktualizacji. Po włączeniu ukrywa paski Androida " +
                "na ekranach Starka, włącza pasek Starka i gesty, ale nie wyłącza SystemUI ani nie wymaga roota."
        )
        row("Panel kontrolny i powiadomienia Starka", "OTWÓRZ ›") {
            hide()
            a.openShadePanel()
        }
        row("Przeglądarka Starka", "OTWÓRZ ›") {
            hide()
            StarkBrowserActivity.open(a, "https://www.google.com")
        }

        section("CHECKLISTA")
        for (item in items) {
            row(
                (if (item.done) "✓ " else "○ ") + item.title,
                when {
                    item.done -> "GOTOWE"
                    item.required -> "USTAW ›"
                    else -> "OPCJONALNE ›"
                }
            ) {
                if (!item.done) openChecklistAction(item.id)
                refresh()
            }
            info(item.benefit)
        }

        section("EKRAN PO ODBLOKOWANIU")
        row("Ekran Starka po odblokowaniu Androida", if (p.starkLockScreen) "WŁ." else "WYŁ.") {
            p.starkLockScreen = !p.starkLockScreen
            refresh()
        }
        info(
            "Domyślnie wyłączony. Najpierw działa PIN/odcisk Androida, dopiero potem pokazuje się zegar, powiadomienia, " +
                "Jarvis, latarka i aparat Starka. To nie jest zabezpieczenie i nie zastępuje ekranu blokady systemu."
        )
        row("Test ekranu Starka", "POKAŻ ›") {
            hide()
            a.startActivity(Intent(a, StarkLockActivity::class.java))
        }

        section("GESTY STARKA")
        row(
            "Gesty krawędziowe i dolne",
            when {
                AgentService.instance == null -> "WYMAGA AGENTA ›"
                p.edgeGestures -> "WŁ."
                else -> "WYŁ."
            }
        ) {
            if (AgentService.instance == null) a.agentSetup() else a.setEdgeGestures(!p.edgeGestures)
            refresh()
        }
        info(
            "Gesty działają tylko po świadomym włączeniu i tylko w aplikacjach spoza listy wyjątków. " +
                "Stukaj wiersz strefy, aby zmieniać jej akcję."
        )
        for (zone in TylkoStarkLogic.GestureZone.values()) {
            val action = p.gestureAction(zone)
            row(zone.label, action.label.uppercase(Locale("pl", "PL")) + " ›") {
                val next = TylkoStarkLogic.nextGestureAction(action)
                p.setGestureAction(zone, next)
                AgentService.instance?.refreshOverlays()
                refresh()
            }
        }
        row("Wyjątki gestów", "${p.gestureExceptions.size} aplikacji ›") {
            showGestureExceptions()
        }
        info("Dodaj gry, banki i aplikacje z własnymi gestami krawędziowymi. W wyjątkach paski gestów Starka nie pojawiają się wcale.")

        section("ROLE, KTÓRYCH NIE UDAJEMY")
        info(
            "Stark HUD ma prawdziwą rolę launchera i przeglądarki. Nie deklaruje jeszcze roli telefonu, SMS ani asystenta głosowego, " +
                "bo wymagałoby to pełnego dialera z połączeniami przychodzącymi, aplikacji SMS/MMS i usługi VoiceInteraction. " +
                "To osobny pakiet, a nie atrapa w manifeście."
        )
        info(
            "Bez roota Android nadal kontroluje: ekran blokady z PIN-em, ustawienia systemowe, instalator, okna uprawnień, " +
                "ekran połączenia i ostatnie aplikacje. Stark przejmuje wszystko, co publiczne API pozwala przejąć bezpiecznie."
        )
    }

    private fun checklist(): List<TylkoStarkLogic.ChecklistItem> {
        val p = a.prefs
        return listOf(
            TylkoStarkLogic.ChecklistItem(
                "home",
                "Domyślny launcher",
                "Przycisk Home i gest powrotu prowadzą do Stark HUD zamiast nakładki producenta.",
                isHomeHeld()
            ),
            TylkoStarkLogic.ChecklistItem(
                "notifications",
                "Dostęp do powiadomień",
                "Panel Starka pokazuje powiadomienia z akcjami, grupowaniem, odrzucaniem i wyciszaniem na godzinę.",
                NotifService.enabled(a)
            ),
            TylkoStarkLogic.ChecklistItem(
                "accessibility",
                "Agent ułatwień dostępu",
                "Pasek Starka nad aplikacjami, gesty oraz akcje dom/wstecz/ostatnie/blokada/zrzut/menu zasilania.",
                AgentService.instance != null
            ),
            TylkoStarkLogic.ChecklistItem(
                "admin",
                "Administrator blokady",
                "Podwójne stuknięcie i gest blokady mogą wygasić ekran bez przycisku zasilania.",
                isDeviceAdminActive()
            ),
            TylkoStarkLogic.ChecklistItem(
                "browser",
                "Domyślna przeglądarka Starka",
                "Linki z innych aplikacji otwierają się w przeglądarce Starka. Bez synchronizacji kont i haseł.",
                isBrowserHeld(),
                required = false
            ),
            TylkoStarkLogic.ChecklistItem(
                "overlay",
                "Wyświetlanie nad aplikacjami",
                "Opcjonalne uprawnienie dla nakładek. Pasek i gesty używają bezpieczniejszej nakładki ułatwień dostępu.",
                Settings.canDrawOverlays(a),
                required = false
            ),
            TylkoStarkLogic.ChecklistItem(
                "tile",
                "Kafelek szybkich ustawień",
                "Kafelek Stark HUD w panelu Androida otwiera panel kontrolny Starka jednym stuknięciem.",
                false,
                required = false
            ),
            TylkoStarkLogic.ChecklistItem(
                "dnd",
                "Dostęp do trybu Nie przeszkadzać",
                "Panel Starka może włączać i wyłączać DND bez wchodzenia w ustawienia Androida.",
                isDndAccessGranted(),
                required = false
            ),
            TylkoStarkLogic.ChecklistItem(
                "write_settings",
                "Jasność systemowa",
                "Suwak w panelu Starka może zmieniać jasność całego telefonu, nie tylko okna HUD.",
                Settings.System.canWrite(a),
                required = false
            ),
            TylkoStarkLogic.ChecklistItem(
                "mode",
                "Tryb TYLKO STARK włączony",
                "Immersive na wszystkich ekranach Starka, pasek nad aplikacjami i gesty w jednym świadomym trybie.",
                p.tylkoStark
            )
        )
    }

    private fun openChecklistAction(id: String) {
        when (id) {
            "home" -> a.requestStarkRole("home")
            "browser" -> a.requestStarkRole("browser")
            "notifications" -> a.notifSetup()
            "accessibility" -> a.agentSetup()
            "admin" -> a.requestLockAdminPublic()
            "overlay" -> a.safeStart(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${a.packageName}")
                )
            )
            "tile" -> requestTile()
            "dnd" -> a.safeStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            "write_settings" -> a.safeStart(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:${a.packageName}")
                )
            )
            "mode" -> a.setTylkoStark(true)
        }
    }

    private fun requestTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                val manager = a.getSystemService(StatusBarManager::class.java)
                manager?.requestAddTileService(
                    ComponentName(a, StarkTileService::class.java),
                    "Stark HUD",
                    android.graphics.drawable.Icon.createWithResource(a, R.drawable.ic_launcher),
                    java.util.concurrent.Executor { command -> Handler(Looper.getMainLooper()).post(command) }
                ) { result ->
                    val message = when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Kafelek Stark HUD dodany."
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Kafelek Stark HUD jest już dodany."
                        else -> "Android nie dodał kafelka. Dodaj go ręcznie w edycji szybkich ustawień."
                    }
                    Toast.makeText(a, message, Toast.LENGTH_LONG).show()
                }
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(
            a,
            "Otwórz szybkie ustawienia Androida → Edytuj → dodaj kafelek Stark HUD.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun showGestureExceptions() {
        val apps = a.apps
            .distinctBy { it.pkg }
            .filter { it.pkg != a.packageName }
            .sortedBy { it.label.lowercase(Locale("pl", "PL")) }
        if (apps.isEmpty()) {
            Toast.makeText(a, "Lista aplikacji jeszcze się ładuje.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = apps.map { "${it.label}\n${it.pkg}" }.toTypedArray()
        val checked = apps.map { it.pkg.lowercase() in a.prefs.gestureExceptions }.toBooleanArray()
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Wyjątki gestów Starka")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Zapisz") { _, _ ->
                a.prefs.gestureExceptions = apps
                    .filterIndexed { index, _ -> checked[index] }
                    .map { it.pkg }
                    .toSet()
                AgentService.instance?.refreshOverlays()
                refresh()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun isHomeHeld(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = a.getSystemService(RoleManager::class.java)
            if (rm?.isRoleHeld(RoleManager.ROLE_HOME) == true) return true
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = a.packageManager.resolveActivity(intent, 0)
        return resolved?.activityInfo?.packageName == a.packageName
    }

    private fun isBrowserHeld(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = a.getSystemService(RoleManager::class.java)
            if (rm?.isRoleHeld(RoleManager.ROLE_BROWSER) == true) return true
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val resolved = a.packageManager.resolveActivity(intent, 0)
        return resolved?.activityInfo?.packageName == a.packageName
    }

    private fun isDeviceAdminActive(): Boolean = try {
        val dpm = a.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        dpm.isAdminActive(ComponentName(a, AdminReceiver::class.java))
    } catch (_: Exception) {
        false
    }

    private fun isDndAccessGranted(): Boolean = try {
        val nm = a.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.isNotificationPolicyAccessGranted
    } catch (_: Exception) {
        false
    }
}
