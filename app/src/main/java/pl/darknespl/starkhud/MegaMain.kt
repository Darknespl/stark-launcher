package pl.darknespl.starkhud

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Task reminder notifications. Inexact alarms avoid SCHEDULE_EXACT_ALARM. */
class TaskReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title")?.take(140) ?: "Zadanie Stark HUD"
        val id = intent.getLongExtra("id", System.currentTimeMillis())
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("stark_tasks", "Zadania Stark HUD", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            context, id.toInt(),
            Intent(context, MainActivity::class.java).putExtra("open_panel", "day"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, "stark_tasks")
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.apply {
            setSmallIcon(android.R.drawable.ic_dialog_info)
            setContentTitle("J.A.R.V.I.S. przypomina")
            setContentText(title)
            setContentIntent(open)
            setAutoCancel(true)
        }.build()
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            manager.notify((id % Int.MAX_VALUE).toInt(), notification)
        } catch (_: SecurityException) {
        }
    }
}

fun MainActivity.confirmDialog(title: String, message: String, action: () -> Unit) {
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton("Tak") { _, _ -> action() }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.askTextDialog(
    title: String,
    preset: String = "",
    hint: String = "",
    password: Boolean = false,
    done: (String) -> Unit
) {
    val input = EditText(this).apply {
        setText(preset)
        setSelection(text.length)
        setHint(hint)
        setTextColor(Holo.WHITE)
        setHintTextColor(Holo.LINE)
        isSingleLine = !password
        inputType = if (password) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(title)
        .setView(input)
        .setPositiveButton("Zapisz") { _, _ -> done(input.text.toString().trim()) }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.recordHabit(command: String) {
    if (!prefs.habitLearning) return
    val clean = MegaLogic.cleanHabitCommand(command) ?: return
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val events = MegaLogic.decodeHabitEvents(prefs.habitEvents) +
        MegaLogic.HabitEvent(clean, hour, System.currentTimeMillis())
    prefs.habitEvents = MegaLogic.encodeHabitEvents(events)
}

// ---------- command router ----------

fun MainActivity.handleMegaCommand(cmd: String, low: String, rest: String, voice: Boolean): Boolean {
    MegaLogic.screenActionFor(cmd)?.let {
        startScreenAction(it)
        return true
    }
    val task = MegaLogic.parseTaskCommand(cmd)
    if (task != null && (low.startsWith("dodaj zadanie") || low.startsWith("nowe zadanie") ||
            low.startsWith("zadanie ") || low.startsWith("dodaj do listy") ||
            (low.startsWith("przypomnij") && !low.startsWith("przypomnij mi co")))
    ) {
        // Existing reminder parser handles clock reminders as notifications;
        // task parser is used for list tasks and relative reminders.
        if (low.startsWith("przypomnij") && Regex("(?i)\\bo\\s+\\d{1,2}[:.]\\d{2}\\b").containsMatchIn(low)) {
            return false
        }
        addTask(task, voice)
        return true
    }
    when {
        low in setOf("jarvis live", "live", "rozmowa live", "jarvis na żywo", "jarvis na zywo", "rozmowa na żywo", "rozmowa na zywo") -> openLive()
        low in setOf("centrum dnia", "plan dnia", "mój dzień", "moj dzien", "dzień", "dzien") -> openDayCenterPanel()
        low in setOf("zadania", "lista zadań", "lista zadan", "moje zadania") -> openDayCenterPanel()
        low.startsWith("ukończ zadanie") || low.startsWith("ukoncz zadanie") || low.startsWith("odhacz") -> {
            val query = cmd.substringAfter("zadanie", "").ifBlank { rest }.trim()
            completeTaskByQuery(query, voice)
        }
        low in setOf("pamięć jarvisa", "pamiec jarvisa", "ekran pamięci", "ekran pamieci") -> openMemoryPanel()
        low == "nawyki" || low == "propozycje automatyzacji" -> openMemoryPanel()
        low.startsWith("zapomnij ") -> {
            val query = cmd.substringAfter(' ').trim()
            val (after, removed) = MegaLogic.removeMemoryFact(prefs.memory, query)
            if (removed == null) {
                say("Nie znalazłem takiego faktu w pamięci, sir. Powiedz „zapomnij wszystko”, jeśli mam wyczyścić całość.", voice)
            } else {
                prefs.memory = after
                say("Zapomniałem: $removed", voice)
            }
        }
        low in setOf("zapomnij", "zapomnij wszystko", "wyczyść pamięć", "wyczysc pamiec") -> {
            confirmDialog("Wyczyścić pamięć Jarvisa?", "Usunę ${prefs.memory.size} faktów. Historia rozmowy i dziennik zostaną.") {
                prefs.memory = emptyList()
                say("Pamięć faktów wyczyszczona, sir.", voice)
            }
        }
        low in setOf("studio launchera", "widżety", "widzety", "foldery", "foldery aplikacji") -> openLauncherPanel()
        low in setOf("bezpieczeństwo", "bezpieczenstwo", "kopie szyfrowane", "blokada biometryczna") -> openSecurityPanel()
        low in setOf("efekty", "efekty specjalne") -> openEffectsPanel()
        low in setOf("jarvis widzi ekran", "widzi ekran", "ekran jarvisa") -> openScreenPanel()
        low == "radar" || low == "radar okolicy" -> openRadar()
        low in setOf("hologram pepper", "hologram peppers ghost", "pepper ghost", "piramida", "hologram piramida") -> openHologram()
        low in setOf("telewizor", "tv", "hisense", "vidaa", "sterowanie tv") -> openTvPanel()
        low.startsWith("youtube na tv") || low.startsWith("youtube na telewizor") -> launchTvApp("YouTube")
        low.startsWith("netflix na tv") || low.startsWith("netflix na telewizor") -> launchTvApp("Netflix")
        low in setOf("obudź telewizor", "obudz telewizor", "wake on lan", "wol") -> wakeTv()
        low in setOf("gdzie jest telefon", "znajdź telefon", "znajdz telefon", "nasłuch gwizdu", "nasluch gwizdu") -> openFindPhonePanel()
        low in setOf("napisy w hełmie", "napisy w helmie", "napisy na żywo", "napisy na zywo") -> {
            prefs.helmetCaptions = !prefs.helmetCaptions
            say(if (prefs.helmetCaptions) "Napisy w hełmie włączone, sir." else "Napisy w hełmie wyłączone, sir.", voice)
            if (prefs.helmetCaptions) openHelmet()
        }
        low in setOf("raport wieczorny", "wieczorny briefing", "podsumowanie dnia") -> sayEveningBriefing(voice)
        low in setOf("streszczenie powiadomień", "streszczenie powiadomien") -> sayNotificationSummary()
        else -> return false
    }
    return true
}

// ---------- day centre / tasks ----------

fun MainActivity.dayWidgetSummary(): String {
    val tasks = MegaLogic.decodeTasks(prefs.tasks).count { !it.done }
    val event = dayEvents().firstOrNull()?.let { Cal.short(it) } ?: "brak wydarzeń"
    return "${dayWeatherLabel()} · $tasks zadań · $event"
}

fun MainActivity.sayNotificationSummary() {
    if (!NotifService.enabled(this)) notifSetup()
    else say(Helpers.notificationSummary(NotifService.items.map { it.app }), true)
}

fun MainActivity.sayDayBriefing(voice: Boolean) {
    val parts = ArrayList<String>()
    parts.add("Plan dnia, sir.")
    if (dayWeatherLabel() != "BRAK DANYCH") parts.add("${prefs.city}: ${dayWeatherLabel()}.")
    val event = dayEvents().firstOrNull()
    if (event != null) parts.add("Najbliższe wydarzenie: ${Cal.spoken(event)}.")
    else if (!hasPerm(Manifest.permission.READ_CALENDAR)) parts.add("Kalendarz nie jest udostępniony.")
    parts.add(MegaLogic.taskSummary(MegaLogic.decodeTasks(prefs.tasks)))
    if (NotifService.enabled(this) && NotifService.items.isNotEmpty()) {
        parts.add(Helpers.notificationSummary(NotifService.items.map { it.app }))
    }
    parts.add("Bateria ${batteryLabel()}.")
    say(parts.joinToString(" "), voice)
}

fun MainActivity.sayEveningBriefing(voice: Boolean) {
    val tasks = MegaLogic.decodeTasks(prefs.tasks)
    val done = tasks.count { it.done }
    val open = tasks.filter { !it.done }
    val tomorrowEvent = dayEvents().firstOrNull { Cal.dayLabel(it.begin) == "JUTRO" }
    val parts = ArrayList<String>()
    parts.add("Raport wieczorny, sir.")
    parts.add("Ukończone zadania: $done. Otwarte: ${open.size}.")
    if (open.isNotEmpty()) parts.add("Na jutro zostaje: ${open.take(3).joinToString(", ") { it.title }}.")
    if (tomorrowEvent != null) parts.add("Jutro: ${Cal.spoken(tomorrowEvent)}.")
    if (NotifService.enabled(this) && NotifService.items.isNotEmpty()) {
        parts.add(Helpers.notificationSummary(NotifService.items.map { it.app }))
    }
    parts.add("Bateria ${batteryLabel()}.")
    say(parts.joinToString(" "), voice)
}

fun MainActivity.maybeEveningBriefing() {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    if (!prefs.eveningBriefing || hour !in 19..23 || prefs.eveningBriefDay == today) return
    prefs.eveningBriefDay = today
    Handler(Looper.getMainLooper()).postDelayed({ sayEveningBriefing(true) }, 4_000)
}

fun MainActivity.addTask(task: MegaLogic.HudTask, voice: Boolean = true) {
    val tasks = (MegaLogic.decodeTasks(prefs.tasks) + task).takeLast(MegaLogic.MAX_TASKS)
    prefs.tasks = MegaLogic.encodeTasks(tasks)
    scheduleTaskReminder(task)
    val due = if (task.dueMs > 0) {
        " Przypomnę ${SimpleDateFormat("d.MM o HH:mm", Locale("pl", "PL")).format(Date(task.dueMs))}."
    } else ""
    say("Dodałem zadanie: ${task.title}.$due", voice)
}

fun MainActivity.addTaskDialog(done: () -> Unit) {
    askTextDialog("Nowe zadanie", hint = "np. kupić mleko / za 30 minut zadzwonić") { text ->
        if (text.isBlank()) return@askTextDialog
        val parsed = MegaLogic.parseTaskCommand("dodaj zadanie $text")
            ?: MegaLogic.HudTask(System.currentTimeMillis(), MegaLogic.cleanTaskTitle(text))
        addTask(parsed)
        done()
    }
}

fun MainActivity.taskMenu(id: Long, done: () -> Unit) {
    val tasks = MegaLogic.decodeTasks(prefs.tasks)
    val task = tasks.firstOrNull { it.id == id } ?: return
    val options = arrayOf(
        if (task.done) "Oznacz jako otwarte" else "Odhacz jako gotowe",
        "Edytuj tytuł",
        "Usuń zadanie"
    )
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(task.title)
        .setItems(options) { _, which ->
            when (which) {
                0 -> {
                    val updated = tasks.map { if (it.id == id) it.copy(done = !it.done) else it }
                    prefs.tasks = MegaLogic.encodeTasks(updated)
                    if (!task.done) cancelTaskReminder(id) else scheduleTaskReminder(task.copy(done = false))
                    done()
                }
                1 -> askTextDialog("Edytuj zadanie", task.title) { title ->
                    if (title.isNotBlank()) {
                        prefs.tasks = MegaLogic.encodeTasks(tasks.map {
                            if (it.id == id) it.copy(title = MegaLogic.cleanTaskTitle(title)) else it
                        })
                    }
                    done()
                }
                2 -> {
                    prefs.tasks = MegaLogic.encodeTasks(tasks.filterNot { it.id == id })
                    cancelTaskReminder(id)
                    done()
                }
            }
        }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.clearDoneTasks() {
    val tasks = MegaLogic.decodeTasks(prefs.tasks)
    tasks.filter { it.done }.forEach { cancelTaskReminder(it.id) }
    prefs.tasks = MegaLogic.encodeTasks(tasks.filterNot { it.done })
    say("Ukończone zadania usunięte, sir.", true)
}

fun MainActivity.completeTaskByQuery(query: String, voice: Boolean) {
    val q = query.lowercase(Locale.ROOT).trim()
    val tasks = MegaLogic.decodeTasks(prefs.tasks)
    val hit = tasks.firstOrNull { !it.done && it.title.lowercase(Locale.ROOT).contains(q) }
    if (hit == null) {
        say("Nie znalazłem otwartego zadania „$query”, sir.", voice)
        return
    }
    prefs.tasks = MegaLogic.encodeTasks(tasks.map { if (it.id == hit.id) it.copy(done = true) else it })
    cancelTaskReminder(hit.id)
    say("Odhaczyłem: ${hit.title}. Dobra robota, sir.", voice)
}

private fun MainActivity.taskPendingIntent(task: MegaLogic.HudTask): PendingIntent {
    val intent = Intent(this, TaskReminderReceiver::class.java)
        .putExtra("id", task.id)
        .putExtra("title", task.title)
    return PendingIntent.getBroadcast(
        this, (task.id % Int.MAX_VALUE).toInt(), intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

fun MainActivity.scheduleTaskReminder(task: MegaLogic.HudTask) {
    if (task.done || task.dueMs <= System.currentTimeMillis()) return
    try {
        val alarm = getSystemService(AlarmManager::class.java) ?: return
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, task.dueMs, taskPendingIntent(task))
    } catch (_: Exception) {
    }
}

fun MainActivity.cancelTaskReminder(id: Long) {
    try {
        val alarm = getSystemService(AlarmManager::class.java) ?: return
        alarm.cancel(taskPendingIntent(MegaLogic.HudTask(id, "")))
    } catch (_: Exception) {
    }
}

// ---------- memory / habits ----------

fun MainActivity.addMemoryDialog(done: () -> Unit) {
    askTextDialog("Zapamiętaj fakt", hint = "np. trening mam we wtorki") { text ->
        if (text.isNotBlank()) {
            prefs.memory = MegaLogic.addMemoryFact(prefs.memory, text)
            say("Zapamiętałem: ${MegaLogic.cleanMemoryFact(text)}", true)
        }
        done()
    }
}

fun MainActivity.memoryFactMenu(index: Int, done: () -> Unit) {
    val facts = prefs.memory
    val fact = facts.getOrNull(index) ?: return
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(fact)
        .setItems(arrayOf("Edytuj", "Usuń")) { _, which ->
            if (which == 0) {
                askTextDialog("Edytuj fakt", fact) { text ->
                    if (text.isNotBlank()) {
                        prefs.memory = facts.mapIndexed { i, old ->
                            if (i == index) MegaLogic.cleanMemoryFact(text) else old
                        }.distinct()
                    }
                    done()
                }
            } else {
                prefs.memory = facts.filterIndexed { i, _ -> i != index }
                say("Zapomniałem: $fact", true)
                done()
            }
        }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.showMemorySummary() {
    val facts = prefs.memory
    val tasks = MegaLogic.decodeTasks(prefs.tasks).filter { !it.done }
    val habits = MegaLogic.habitSuggestions(MegaLogic.decodeHabitEvents(prefs.habitEvents))
    val summary = buildString {
        if (facts.isEmpty()) append("Nie mam jeszcze zapisanych faktów o tobie, sir.\n\n")
        else {
            append("Pamiętam ${facts.size} faktów:\n")
            facts.takeLast(15).forEach { append("• ").append(it).append('\n') }
            append('\n')
        }
        append(MegaLogic.taskSummary(tasks)).append('\n')
        if (habits.isNotEmpty()) {
            append("\nPropozycje nawyków:\n")
            habits.forEach { append("• ").append(it.text).append('\n') }
        }
        append("\nPodsumowanie powstało lokalnie, bez wysyłania pamięci do Gemini.")
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Podsumowanie pamięci")
        .setMessage(summary)
        .setPositiveButton("Zamknij", null)
        .show()
}

fun MainActivity.acceptHabitSuggestion(suggestion: MegaLogic.HabitSuggestion, done: () -> Unit) {
    confirmDialog(
        "Utworzyć automatyzację?",
        "Codziennie o ${suggestion.hour}:00 wykonam komendę „${suggestion.command}”. Możesz ją później wyłączyć w Automatyzacjach."
    ) {
        addRulePublic(
            Rule(
                System.currentTimeMillis(), Auto.TIME,
                String.format(Locale.US, "%02d:00", suggestion.hour),
                suggestion.command, true
            )
        )
        // Do not propose the same habit repeatedly after acceptance.
        val events = MegaLogic.decodeHabitEvents(prefs.habitEvents)
            .filterNot { it.command == suggestion.command && it.hour == suggestion.hour }
        prefs.habitEvents = MegaLogic.encodeHabitEvents(events)
        done()
    }
}

// ---------- launcher studio ----------

fun MainActivity.togglePinnedApp(app: AppEntry) {
    val pinned = prefs.pinnedApps.toMutableList()
    if (pinned.contains(app.key)) {
        pinned.remove(app.key)
        say("Odpiąłem ${app.label}, sir.", true)
    } else {
        pinned.add(0, app.key)
        say("Przypiąłem ${app.label}. Znajdziesz ją w szufladzie i Studiu launchera.", true)
    }
    prefs.pinnedApps = pinned
}

fun MainActivity.showPinnedApps() {
    val pinned = prefs.pinnedApps.mapNotNull { key -> apps.firstOrNull { it.key == key } }
    if (pinned.isEmpty()) {
        say("Brak przypiętych aplikacji. Przytrzymaj aplikację w szufladzie i wybierz „Przypnij”.", true)
        return
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Przypięte aplikacje")
        .setItems(pinned.map { it.label }.toTypedArray()) { _, which -> launch(pinned[which]) }
        .setNegativeButton("Zamknij", null)
        .show()
}

fun MainActivity.addAppToFolderDialog(app: AppEntry) {
    val folders = MegaLogic.decodeFolders(prefs.folders)
    val options = (folders.map { it.name } + "Nowy folder…").toTypedArray()
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Dodaj ${app.label} do folderu")
        .setItems(options) { _, which ->
            if (which < folders.size) {
                prefs.folders = MegaLogic.encodeFolders(MegaLogic.upsertFolder(folders, folders[which].name, app.key))
                say("Dodano ${app.label} do folderu ${folders[which].name}, sir.", true)
            } else {
                askTextDialog("Nazwa folderu", hint = "np. Praca") { name ->
                    if (name.isNotBlank()) {
                        prefs.folders = MegaLogic.encodeFolders(MegaLogic.upsertFolder(folders, name, app.key))
                        say("Utworzyłem folder ${MegaLogic.cleanFolderName(name)} i dodałem ${app.label}, sir.", true)
                    }
                }
            }
        }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.folderMenu(name: String, done: () -> Unit) {
    val folders = MegaLogic.decodeFolders(prefs.folders)
    val folder = folders.firstOrNull { it.name == name } ?: return
    val folderApps = folder.appKeys.mapNotNull { key -> apps.firstOrNull { it.key == key } }
    val options = (folderApps.map { it.label } + listOf("Zmień nazwę folderu", "Usuń folder")).toTypedArray()
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(folder.name)
        .setItems(options) { _, which ->
            when {
                which < folderApps.size -> launch(folderApps[which])
                which == folderApps.size -> askTextDialog("Nowa nazwa folderu", folder.name) { newName ->
                    val clean = MegaLogic.cleanFolderName(newName)
                    if (clean.isNotBlank()) {
                        prefs.folders = MegaLogic.encodeFolders(folders.map {
                            if (it.name == name) it.copy(name = clean) else it
                        })
                    }
                    done()
                }
                else -> confirmDialog("Usunąć folder ${folder.name}?", "Aplikacje nie zostaną odinstalowane; zniknie tylko folder.") {
                    prefs.folders = MegaLogic.encodeFolders(folders.filterNot { it.name == name })
                    done()
                }
            }
        }
        .setNegativeButton("Zamknij", null)
        .show()
}

fun MainActivity.cycleIconStyle() {
    prefs.iconStyle = MegaLogic.nextIconStyle(prefs.iconStyle)
    say("Styl ikon: ${prefs.iconStyle}. Odświeżam aplikacje, sir.", true)
    reloadAppsForIcons()
}

fun MainActivity.setStarkWallpaper(home: Boolean, lock: Boolean) {
    say("Generuję tapetę Stark HUD, sir…", true)
    Thread {
        val ok = try {
            LockWallpaper.setWallpaper(applicationContext, home, lock)
            true
        } catch (_: Exception) {
            false
        }
        runOnUiThread {
            say(
                if (ok) "Tapeta ustawiona: ${when { home && lock -> "ekran główny i blokada"; home -> "ekran główny"; else -> "ekran blokady" }}, sir."
                else "Nie udało się ustawić tapety, sir.",
                true
            )
        }
    }.start()
}

fun MainActivity.widgetIds(): List<Int> = prefs.widgetIds.split(",")
    .mapNotNull { it.trim().toIntOrNull() }
    .filter { it > 0 }
    .distinct()

fun MainActivity.saveWidgetId(id: Int) {
    prefs.widgetIds = (widgetIds() + id).distinct().joinToString(",")
}

fun MainActivity.removeWidgetId(id: Int) {
    prefs.widgetIds = widgetIds().filterNot { it == id }.joinToString(",")
    try { widgetHost.deleteAppWidgetId(id) } catch (_: Exception) {
    }
}

fun MainActivity.renderAndroidWidgets(container: LinearLayout, refresh: () -> Unit) {
    val manager = AppWidgetManager.getInstance(this)
    val ids = widgetIds()
    if (ids.isEmpty()) {
        container.addView(Holo.label(this, "Brak widżetów Androida.", 13f, Holo.SOFT).apply {
            setPadding(dp(4), dp(4), dp(4), dp(8))
        })
        return
    }
    for (id in ids) {
        val info = manager.getAppWidgetInfo(id)
        if (info == null) {
            removeWidgetId(id)
            continue
        }
        val label = try { info.loadLabel(packageManager) } catch (_: Exception) { info.provider.shortClassName }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        head.addView(Holo.label(this, label.uppercase(Locale.ROOT), 12f, Holo.CYAN, Fonts.mono), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(this, "[ USUŃ ]", 12f, Holo.WARN, Fonts.mono).apply {
            setPadding(dp(10), dp(8), dp(4), dp(8))
            setOnClickListener {
                confirmDialog("Usunąć widżet $label?", "Widżet zniknie ze Studia launchera. Aplikacja właściciela zostanie.") {
                    removeWidgetId(id)
                    refresh()
                }
            }
        })
        container.addView(head)
        try {
            val view = widgetHost.createView(this, id, info)
            view.setAppWidget(id, info)
            val height = maxOf(info.minHeight, 110).coerceAtMost(420)
            container.addView(view, LinearLayout.LayoutParams(Holo.MATCH, dp(height)))
        } catch (e: Exception) {
            container.addView(Holo.label(this, "Widżet chwilowo niedostępny: ${(e.message ?: "").take(70)}", 12f, Holo.WARN))
        }
    }
}

fun MainActivity.pickAndroidWidget() {
    val manager = AppWidgetManager.getInstance(this)
    val providers = try {
        manager.installedProviders.sortedBy { it.loadLabel(packageManager).lowercase(Locale.ROOT) }
    } catch (_: Exception) {
        emptyList()
    }
    if (providers.isEmpty()) {
        say("Android nie zgłasza żadnych widżetów, sir.", true)
        return
    }
    val labels = providers.map { provider ->
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(provider.provider.packageName, 0)).toString()
        } catch (_: Exception) {
            provider.provider.packageName
        }
        "${provider.loadLabel(packageManager)} · $app"
    }.toTypedArray()
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Wybierz widżet Androida")
        .setItems(labels) { _, which ->
            val provider = providers[which]
            val id = widgetHost.allocateAppWidgetId()
            pendingWidgetId = id
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 420)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 420)
            }
            val bound = try {
                manager.bindAppWidgetIdIfAllowed(id, provider.provider, options)
            } catch (_: Exception) {
                false
            }
            if (bound) {
                finishWidgetSetup(id)
            } else {
                val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options)
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, MainActivity.REQ_WIDGET_BIND)
                } catch (_: Exception) {
                    try { widgetHost.deleteAppWidgetId(id) } catch (_: Exception) {
                    }
                    pendingWidgetId = -1
                    say("Android nie otworzył zgody na widżet, sir.", true)
                }
            }
        }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.finishWidgetSetup(id: Int) {
    val manager = AppWidgetManager.getInstance(this)
    val info = manager.getAppWidgetInfo(id)
    if (info?.configure != null) {
        pendingWidgetId = id
        try {
            widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, MainActivity.REQ_WIDGET_CONFIGURE, null)
            return
        } catch (_: Exception) {
            // Some providers expose a broken configure activity; keep the widget.
        }
    }
    pendingWidgetId = -1
    saveWidgetId(id)
    say("Widżet dodany do Studia launchera, sir.", true)
    refreshLauncherPanel()
}

// ---------- security / backups / diagnostics ----------

@SuppressLint("NewApi")
fun MainActivity.authenticateSensitive(title: String, done: () -> Unit) {
    if (Build.VERSION.SDK_INT < 28) {
        say("Biometria systemowa wymaga Androida 9 lub nowszego; otwieram panel bez blokady.", true)
        done()
        return
    }
    val manager = getSystemService(BiometricManager::class.java)
    val authenticators = if (Build.VERSION.SDK_INT >= 30) {
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    } else 0
    val can = if (Build.VERSION.SDK_INT >= 30 && manager != null) {
        manager.canAuthenticate(authenticators)
    } else {
        BiometricManager.BIOMETRIC_SUCCESS
    }
    if (can != BiometricManager.BIOMETRIC_SUCCESS) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Brak biometrii/PIN-u")
            .setMessage("Telefon nie ma skonfigurowanej biometrii ani blokady ekranu, więc nie mogę bezpiecznie zablokować panelu. Ustaw blokadę w ustawieniach Androida albo wyłącz blokadę Stark HUD w Bezpieczeństwie.")
            .setPositiveButton("Ustawienia zabezpieczeń") { _, _ -> safeStart(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
            .setNegativeButton("Anuluj", null)
            .show()
        return
    }
    val builder = BiometricPrompt.Builder(this)
        .setTitle(title)
        .setSubtitle("Potwierdź tożsamość, aby otworzyć wrażliwy panel")
    if (Build.VERSION.SDK_INT >= 30) {
        builder.setAllowedAuthenticators(authenticators)
    } else {
        @Suppress("DEPRECATION")
        builder.setDeviceCredentialAllowed(true)
    }
    if (Build.VERSION.SDK_INT < 30) {
        // Device credential is used instead of a negative button on API 28-29.
    }
    try {
        builder.build().authenticate(
            CancellationSignal(), mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    done()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    say("Nie odblokowano: $errString", true)
                }
                override fun onAuthenticationFailed() {
                    say("Nie rozpoznano. Spróbuj ponownie, sir.", true)
                }
            }
        )
    } catch (e: Exception) {
        say("Biometria niedostępna: ${(e.message ?: "").take(80)}", true)
    }
}

@SuppressLint("NewApi")
fun MainActivity.setBiometricLock(enabled: Boolean, done: () -> Unit) {
    if (!enabled) {
        val manager = if (Build.VERSION.SDK_INT >= 29) getSystemService(BiometricManager::class.java) else null
        val canAuthenticate = Build.VERSION.SDK_INT >= 30 && manager?.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        ) == BiometricManager.BIOMETRIC_SUCCESS
        if (!canAuthenticate) {
            // Avoid permanent lockout if the device lock/biometrics were removed.
            prefs.biometricLock = false
            say("Blokada wyłączona, bo telefon nie ma dostępnej biometrii/PIN-u, sir.", true)
            done()
            return
        }
        authenticateSensitive("Wyłącz blokadę paneli") {
            prefs.biometricLock = false
            say("Blokada wrażliwych paneli wyłączona, sir.", true)
            done()
        }
        return
    }
    authenticateSensitive("Włącz blokadę paneli") {
        prefs.biometricLock = true
        say("Blokada biometrią/PIN-em włączona dla pamięci, tarczy i bezpieczeństwa, sir.", true)
        done()
    }
}

fun MainActivity.exportBackupChoice() {
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Eksport kopii ustawień")
        .setMessage("Kopia z hasłem jest szyfrowana AES-GCM i nadaje się do przeniesienia na inny telefon. Zwykły JSON jest czytelny dla każdego, kto ma plik.")
        .setPositiveButton("Z hasłem") { _, _ -> exportEncryptedBackup() }
        .setNeutralButton("Zwykły JSON") { _, _ -> exportBackup() }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.exportEncryptedBackup() {
    askTextDialog("Hasło kopii (min. 8 znaków)", hint = "Zapamiętaj je — bez hasła kopii nie odzyskasz", password = true) { password ->
        if (password.length < 8) {
            say("Hasło kopii musi mieć co najmniej 8 znaków, sir.", true)
            return@askTextDialog
        }
        askTextDialog("Powtórz hasło kopii", password = true) { again ->
            if (password != again) {
                say("Hasła się różnią. Eksport anulowany, sir.", true)
                return@askTextDialog
            }
            Thread {
                val result = try {
                    val encrypted = MegaLogic.encryptBackup(prefs.exportJson(), password.toCharArray())
                    writeDownload(
                        "stark_hud_kopia_szyfrowana_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".starkbackup",
                        encrypted, "text/plain"
                    )
                } catch (_: Exception) {
                    null
                }
                runOnUiThread {
                    say(if (result != null) "Szyfrowana kopia zapisana w Pobranych: $result" else "Nie udało się zapisać szyfrowanej kopii, sir.", true)
                }
            }.start()
        }
    }
}

fun MainActivity.writeDownload(name: String, content: String, mime: String): String? {
    if (Build.VERSION.SDK_INT < 29) return null
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, mime)
    }
    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
    contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) } ?: return null
    return name
}

fun MainActivity.importBackupText(raw: String) {
    if (MegaLogic.isEncryptedBackup(raw)) {
        askTextDialog("Hasło szyfrowanej kopii", password = true) { password ->
            Thread {
                val json = try {
                    MegaLogic.decryptBackup(raw, password.toCharArray())
                } catch (_: Exception) {
                    null
                }
                runOnUiThread {
                    if (json == null) {
                        say("Nie udało się odszyfrować kopii. Sprawdź hasło, sir.", true)
                    } else {
                        applyImportedBackup(json)
                    }
                }
            }.start()
        }
    } else {
        applyImportedBackup(raw)
    }
}

fun MainActivity.applyImportedBackup(json: String) {
    try {
        SettingsBackup.maybeCreate(this, prefs, force = true)
        prefs.importJson(json)
        say("Kopia wczytana. Klucz Gemini pozostał bez zmian. Restartuję systemy, sir.", true)
        Handler(Looper.getMainLooper()).postDelayed({ recreate() }, 1_200)
    } catch (_: Exception) {
        say("To nie jest poprawna kopia ustawień, sir.", true)
    }
}

fun MainActivity.lastCrashLabel(): String {
    if (prefs.crash.isEmpty()) return "BRAK"
    return if (prefs.lastCrashAt > 0) {
        SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL")).format(Date(prefs.lastCrashAt))
    } else "ZAPISANA"
}

fun MainActivity.showLastCrash() {
    if (prefs.crash.isEmpty()) {
        say("Brak zapisanej awarii, sir.", true)
        return
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Ostatnia awaria · ${lastCrashLabel()}")
        .setMessage(MegaLogic.redactDiagnostic(prefs.crash).take(3_500))
        .setPositiveButton("Eksportuj raport") { _, _ -> exportDiagnostics() }
        .setNegativeButton("Zamknij", null)
        .show()
}

fun MainActivity.clearCrashReport() {
    prefs.crash = ""
    prefs.lastCrashAt = 0L
    say("Raport awarii wyczyszczony, sir.", true)
}

fun MainActivity.diagnosticReport(): String {
    val extra = listOf(
        "SIEĆ" to networkLabel(),
        "MOTYW" to Holo.theme.name,
        "AUTOMATYZACJE" to "${activeRules()} aktywnych",
        "PAMIĘĆ" to "${prefs.memory.size} faktów",
        "ZADANIA" to "${MegaLogic.decodeTasks(prefs.tasks).count { !it.done }} otwartych",
        "PODPIS" to signingLabel()
    )
    val diag = Workshop.diagnose(this, extra)
    return buildString {
        append("Stark HUD — raport diagnostyczny\n")
        append("Wersja: ").append(Workshop.mark(this@diagnosticReport)).append('\n')
        append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        append("Urządzenie: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("\n\n")
        diag.lines.forEach { append(it.first).append(": ").append(it.second).append('\n') }
        if (prefs.crash.isNotEmpty()) {
            append("\nOstatnia awaria (${lastCrashLabel()}):\n")
            append(MegaLogic.redactDiagnostic(prefs.crash))
        }
        append("\n\nRaport nie zawiera klucza Gemini ani treści powiadomień.")
    }
}

fun MainActivity.exportDiagnostics() {
    val report = MegaLogic.redactDiagnostic(diagnosticReport())
    val intent = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Stark HUD — raport diagnostyczny")
        .putExtra(Intent.EXTRA_TEXT, report)
    if (!safeStart(Intent.createChooser(intent, "Udostępnij raport diagnostyczny"))) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("Stark HUD diagnostyka", report))
        say("Raport skopiowany do schowka, sir.", true)
    }
}

fun MainActivity.signingLabel(): String {
    return try {
        val info = if (Build.VERSION.SDK_INT >= 28) {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        val cert = signatures?.firstOrNull()?.toByteArray() ?: return "BRAK DANYCH"
        val digest = MessageDigest.getInstance("SHA-256").digest(cert)
        "SHA-256 " + digest.take(6).joinToString(":") { "%02X".format(it) } + "…"
    } catch (_: Exception) {
        "BRAK DANYCH"
    }
}

fun MainActivity.showSigningInfo() {
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Własny klucz release")
        .setMessage(
            "Aktualny podpis: ${signingLabel()}\n\n" +
                "Obecne wydania celowo zachowują dotychczasowy podpis, aby aktualizowały się na #56 bez odinstalowania.\n\n" +
                "Bezpieczna migracja:\n" +
                "1. Wyeksportuj kopię ustawień z hasłem.\n" +
                "2. Utwórz własny keystore poza repozytorium i zapisz go w bezpiecznym miejscu.\n" +
                "3. Dodaj sekrety GitHub Actions: STARK_KEYSTORE_BASE64, STARK_KEYSTORE_PASSWORD, STARK_KEY_ALIAS, STARK_KEY_PASSWORD.\n" +
                "4. Zmień workflow tak, aby budował release z tymi sekretami (workflow nie jest częścią tego pakietu).\n" +
                "5. Odinstaluj starą wersję, zainstaluj release i zaimportuj kopię. Klucz Gemini trzeba wpisać ponownie.\n\n" +
                "Nigdy nie commituj prywatnego klucza ani haseł do repozytorium."
        )
        .setPositiveButton("Eksport z hasłem") { _, _ -> exportEncryptedBackup() }
        .setNegativeButton("Zamknij", null)
        .show()
}

// ---------- Jarvis sees the screen ----------

private object PendingScreen {
    var action: MegaLogic.ScreenAction? = null
    var packageName: String = ""
    var redactedText: String = ""
    var screenshotBase64: String? = null
    var screenshotError: String? = null
}

fun MainActivity.startScreenAction(action: MegaLogic.ScreenAction) {
    val agent = AgentService.instance
    if (agent == null) {
        say("Jarvis widzi ekran wymaga agenta ułatwień dostępu, sir.", true)
        agentSetup()
        return
    }
    if (prefs.geminiKey.isEmpty()) {
        say("Ta funkcja wymaga klucza Gemini, sir. Dodaj go w ustawieniach.", true)
        askGeminiKey()
        return
    }
    val title = when (action) {
        MegaLogic.ScreenAction.SUMMARY -> "Streść to"
        MegaLogic.ScreenAction.TRANSLATE -> "Przetłumacz to"
        MegaLogic.ScreenAction.REPLY -> "Odpowiedz mu/jej"
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(title)
        .setMessage(
            "Po stuknięciu START przejdę do ekranu głównego. Masz 6 sekund, aby otworzyć właściwą aplikację i ustawić treść.\n\n" +
                "Odczytam widoczny tekst i przygotuję opcjonalny zrzut. Potem pokażę podgląd po redakcji. Do Gemini wyślę tylko to, co potwierdzisz."
        )
        .setPositiveButton("Start — 6 sekund") { _, _ ->
            agent.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
            say("Masz sześć sekund, sir. Otwórz właściwą aplikację.", true)
            Handler(Looper.getMainLooper()).postDelayed({ captureScreenForAction(action) }, 6_000)
        }
        .setNegativeButton("Anuluj", null)
        .show()
}

private fun MainActivity.captureScreenForAction(action: MegaLogic.ScreenAction) {
    val agent = AgentService.instance
    if (agent == null) {
        say("Agent ułatwień dostępu został wyłączony, sir.", true)
        return
    }
    val visible = try {
        agent.visibleScreenText()
    } catch (_: Exception) {
        AgentService.VisibleScreen("", "")
    }
    PendingScreen.action = action
    PendingScreen.packageName = visible.packageName
    PendingScreen.redactedText = MegaLogic.redactScreenText(visible.text)
    PendingScreen.screenshotBase64 = null
    PendingScreen.screenshotError = null
    agent.takeScreenJpegBase64 { jpeg, error ->
        PendingScreen.screenshotBase64 = jpeg
        PendingScreen.screenshotError = error
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("open_panel", "screen")
        startActivity(intent)
        Handler(Looper.getMainLooper()).postDelayed({ showPendingScreenPreviewIfAny() }, 500)
    }
}

fun MainActivity.showPendingScreenPreviewIfAny() {
    val action = PendingScreen.action ?: return
    if (isFinishing) return
    // Consume before showing so onResume does not reopen the dialog.
    val capturedPackage = PendingScreen.packageName
    val text = PendingScreen.redactedText
    val screenshot = PendingScreen.screenshotBase64
    val screenshotError = PendingScreen.screenshotError
    PendingScreen.action = null
    PendingScreen.redactedText = ""
    PendingScreen.screenshotBase64 = null

    val appName = if (capturedPackage.isBlank()) "nieznana aplikacja" else appLabel(capturedPackage)
    val title = when (action) {
        MegaLogic.ScreenAction.SUMMARY -> "Streść ekran: $appName"
        MegaLogic.ScreenAction.TRANSLATE -> "Przetłumacz ekran: $appName"
        MegaLogic.ScreenAction.REPLY -> "Propozycja odpowiedzi: $appName"
    }
    val body = buildString {
        append("Podgląd po redakcji (linki, e-maile, telefony i długie kody ukryte):\n\n")
        append(if (text.isBlank()) "[Agent nie odczytał tekstu z tej aplikacji.]" else text.take(2_500))
        append("\n\n")
        append(
            when {
                screenshot != null -> "Zrzut ekranu jest gotowy w pamięci i nie został jeszcze wysłany."
                screenshotError != null -> "Zrzut niedostępny: $screenshotError"
                else -> "Zrzut ekranu niedostępny."
            }
        )
        if (capturedPackage == packageName) {
            append("\n\nUwaga: przechwycono Stark HUD. Następnym razem otwórz docelową aplikację w ciągu 6 sekund.")
        }
    }
    val scroll = ScrollView(this)
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }
    if (screenshot != null) {
        try {
            val bytes = android.util.Base64.decode(screenshot, android.util.Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bitmap != null) {
                column.addView(ImageView(this).apply {
                    setImageBitmap(bitmap)
                    adjustViewBounds = true
                    contentDescription = "Podgląd zrzutu ekranu przed wysłaniem"
                }, LinearLayout.LayoutParams(Holo.MATCH, dp(220)))
            }
        } catch (_: Exception) {
        }
    }
    column.addView(Holo.label(this, body, 13f, Holo.WHITE))
    scroll.addView(column)

    val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(title)
        .setView(scroll)
        .setNegativeButton("Anuluj — nic nie wysyłaj", null)
    if (text.isNotBlank()) {
        builder.setPositiveButton("Wyślij tekst do Gemini") { _, _ ->
            runScreenGemini(action, text, null)
        }
    }
    if (screenshot != null) {
        builder.setNeutralButton("Wyślij tekst + zrzut") { _, _ ->
            runScreenGemini(action, text, screenshot)
        }
    }
    if (text.isBlank() && screenshot == null) {
        builder.setPositiveButton("Rozumiem", null)
    }
    builder.show()
}


private fun MainActivity.runScreenGemini(
    action: MegaLogic.ScreenAction,
    redactedText: String,
    screenshotBase64: String?
) {
    val key = prefs.geminiKey
    if (key.isEmpty()) {
        say("Brak klucza Gemini, sir.", true)
        return
    }
    say("Analizuję ekran, sir…", true)
    Thread {
        val result = try {
            val prompt = MegaLogic.screenPrompt(action, redactedText.ifBlank { "[brak tekstu z ułatwień dostępu]" })
            val system = "Jesteś J.A.R.V.I.S. w Stark HUD. Odpowiadaj po polsku, konkretnie i bez wymyślania informacji spoza ekranu. Zwracaj się do użytkownika „sir”, chyba że przygotowujesz propozycję odpowiedzi do innej osoby."
            if (screenshotBase64 != null) {
                JarvisAI.askVision(key, prefs.geminiModel, system, prompt, screenshotBase64)
            } else {
                JarvisAI.askCloud(key, prefs.geminiModel, system, emptyList(), prompt, 900)
            }.replace("*", "").trim()
        } catch (e: Exception) {
            "Błąd Gemini: " + (e.message ?: e.javaClass.simpleName).take(160)
        }
        runOnUiThread {
            val label = when (action) {
                MegaLogic.ScreenAction.SUMMARY -> "Streszczenie ekranu"
                MegaLogic.ScreenAction.TRANSLATE -> "Tłumaczenie ekranu"
                MegaLogic.ScreenAction.REPLY -> "Propozycja odpowiedzi"
            }
            val history = listOf(
                MegaLogic.ScreenHistoryEntry(System.currentTimeMillis(), label, result)
            ) + MegaLogic.decodeScreenHistory(prefs.screenHistory)
            prefs.screenHistory = MegaLogic.encodeScreenHistory(history)
            if (action == MegaLogic.ScreenAction.REPLY) {
                showReplyProposal(result)
            } else {
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(label)
                    .setMessage(result)
                    .setPositiveButton("Kopiuj") { _, _ -> copyText(label, result) }
                    .setNeutralButton("Przeczytaj") { _, _ -> say(result, true) }
                    .setNegativeButton("Zamknij", null)
                    .show()
                say(result.take(500), true)
            }
        }
    }.start()
}

fun MainActivity.copyText(label: String, text: String) {
    val clipboard = getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    say("Skopiowane, sir.", true)
}

private fun MainActivity.showReplyProposal(proposal: String) {
    val input = EditText(this).apply {
        setText(proposal)
        setTextColor(Holo.WHITE)
        minLines = 4
        gravity = Gravity.TOP
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Propozycja odpowiedzi — nie wysłano")
        .setMessage("Edytuj tekst, a potem skopiuj albo udostępnij. Stark HUD nie wyśle go automatycznie.")
        .setView(input)
        .setPositiveButton("Kopiuj") { _, _ -> copyText("Propozycja odpowiedzi", input.text.toString()) }
        .setNeutralButton("Udostępnij") { _, _ ->
            val intent = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, input.text.toString())
            safeStart(Intent.createChooser(intent, "Udostępnij propozycję odpowiedzi"))
        }
        .setNegativeButton("Zamknij", null)
        .show()
}

// ---------- effects / Live / radar / hologram ----------

fun MainActivity.openLive() {
    if (prefs.geminiKey.isEmpty()) {
        say("Jarvis Live wymaga klucza Gemini, sir. Dodaj go w ustawieniach albo użyj trybu komend.", true)
        askGeminiKey()
        return
    }
    safeStart(Intent(this, LiveActivity::class.java))
}

fun MainActivity.openRadar() = safeStart(Intent(this, RadarActivity::class.java))
fun MainActivity.openHologram() = safeStart(Intent(this, HologramActivity::class.java))

fun MainActivity.askLiveModel(done: () -> Unit) {
    askTextDialog(
        "Model Gemini Live", prefs.liveModel,
        hint = "np. gemini-live-1"
    ) { model ->
        if (model.isNotBlank()) {
            prefs.liveModel = model.removePrefix("models/")
            say("Model Live: ${prefs.liveModel}. Dostępność zależy od twojego klucza Gemini.", true)
        }
        done()
    }
}

fun MainActivity.cycleLiveVoice() {
    val voices = GeminiTts.VOICES
    val next = voices[(voices.indexOf(prefs.liveVoice) + 1).mod(voices.size)]
    prefs.liveVoice = next
    say("Głos Live: $next. Usłyszysz go w następnej sesji.", true)
}

fun MainActivity.captionLanguageLabel(): String = when (prefs.captionLanguage) {
    "de" -> "NIEMIECKI"
    "uk" -> "UKRAIŃSKI"
    "es" -> "HISZPAŃSKI"
    "fr" -> "FRANCUSKI"
    "it" -> "WŁOSKI"
    "pl" -> "POLSKI (BEZ TŁUMACZENIA)"
    else -> "ANGIELSKI"
}

fun MainActivity.cycleCaptionLanguage() {
    val languages = listOf("en", "de", "uk", "es", "fr", "it", "pl")
    prefs.captionLanguage = languages[(languages.indexOf(prefs.captionLanguage) + 1).mod(languages.size)]
    say("Język napisów: ${captionLanguageLabel()}.", true)
}

// ---------- TV ----------

fun MainActivity.tvStatusLabel(): String = when {
    prefs.tvAppUrl.isNotBlank() -> "DIAL GOTOWY"
    prefs.tvHost.isNotBlank() -> prefs.tvHost
    prefs.tvModel.isNotBlank() -> prefs.tvModel.take(24)
    else -> "KONFIGURUJ ›"
}

fun MainActivity.askTvModel(done: () -> Unit) {
    askTextDialog(
        "Model i oprogramowanie TV", prefs.tvModel,
        hint = "np. Hisense 55A6K · VIDAA U7.6"
    ) { value ->
        prefs.tvModel = value
        done()
    }
}

fun MainActivity.askTvHost(done: () -> Unit) {
    askTextDialog("Adres IP telewizora", prefs.tvHost, hint = "np. 192.168.1.20") { value ->
        if (value.isNotBlank() && !MegaLogic.isPrivateIpv4(value)) {
            say("Podaj prywatny adres IP z sieci domowej, sir.", true)
        } else {
            prefs.tvHost = value
        }
        done()
    }
}

fun MainActivity.askTvMac(done: () -> Unit) {
    askTextDialog("MAC telewizora", prefs.tvMac, hint = "AA:BB:CC:DD:EE:FF") { value ->
        if (value.isNotBlank() && MegaLogic.parseMac(value) == null) {
            say("Nieprawidłowy MAC. Format: AA:BB:CC:DD:EE:FF.", true)
        } else {
            prefs.tvMac = value.uppercase(Locale.ROOT)
        }
        done()
    }
}

fun MainActivity.discoverTv(done: () -> Unit = {}) {
    say("Szukam telewizora przez SSDP/DIAL, sir…", true)
    Thread {
        val devices = TvControl.discover(applicationContext)
        var resolved: TvControl.Result? = null
        for (device in devices) {
            val result = TvControl.resolveDial(device)
            if (result.ok) {
                resolved = result
                break
            }
            if (resolved == null) resolved = result
        }
        runOnUiThread {
            when {
                devices.isEmpty() -> say(
                    "Nie wykryłem DIAL w sieci. Sprawdź, czy telefon i TV są w tej samej sieci, TV jest włączony, a router nie blokuje multicast/SSDP.",
                    true
                )
                resolved?.ok == true -> {
                    prefs.tvHost = resolved.device?.host.orEmpty()
                    prefs.tvAppUrl = resolved.appUrl
                    say("Wykryłem telewizor ${prefs.tvHost}. DIAL gotowy, sir.", true)
                }
                else -> {
                    prefs.tvHost = devices.first().host
                    say(resolved?.message ?: "Wykryto urządzenie, ale bez DIAL.", true)
                }
            }
            done()
        }
    }.start()
}

fun MainActivity.testTv() {
    val host = prefs.tvHost
    if (host.isBlank()) {
        discoverTv()
        return
    }
    say("Testuję połączenie z telewizorem $host…", true)
    Thread {
        val result = TvControl.testHost(host)
        runOnUiThread { say(result.message, true) }
    }.start()
}

fun MainActivity.launchTvApp(app: String) {
    val appUrl = prefs.tvAppUrl
    if (appUrl.isBlank()) {
        say("Najpierw wykryję telewizor przez DIAL, sir.", true)
        discoverTv {
            if (prefs.tvAppUrl.isNotBlank()) launchTvApp(app)
        }
        return
    }
    Thread {
        val result = TvControl.launchApp(appUrl, app)
        runOnUiThread { say(result.message, true) }
    }.start()
}

fun MainActivity.wakeTv() {
    if (prefs.tvMac.isBlank()) {
        say("Podaj najpierw MAC telewizora w panelu TV, sir.", true)
        openTvPanel()
        return
    }
    Thread {
        val result = TvControl.wake(prefs.tvMac)
        runOnUiThread { say(result.message, true) }
    }.start()
}

// ---------- find phone ----------

fun MainActivity.requestFindPhoneMic() {
    if (hasPerm(Manifest.permission.RECORD_AUDIO)) {
        say("Mikrofon jest już udostępniony, sir.", true)
    } else {
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MainActivity.REQ_FIND_PHONE_MIC)
    }
}

fun MainActivity.toggleFindPhone(done: () -> Unit) {
    if (SoundTriggerService.running) {
        SoundTriggerService.stop(this)
        say("Nasłuch „gdzie jest telefon” wyłączony, sir.", true)
        Handler(Looper.getMainLooper()).postDelayed({ done() }, 350L)
        return
    }
    if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
        requestFindPhoneMic()
        return
    }
    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle("Włączyć nasłuch?")
        .setMessage(
            "Telefon będzie lokalnie nasłuchiwał podwójnego sygnału (${prefs.findPhoneMode}). " +
                "Android pokaże stałe powiadomienie i wskaźnik mikrofonu. Dźwięk nie jest zapisywany ani wysyłany, ale nasłuch zużywa baterię."
        )
        .setPositiveButton("Włącz") { _, _ ->
            SoundTriggerService.start(this)
            say("Nasłuch aktywny. Zagwiżdż lub zaklaszcz dwa razy, sir.", true)
            Handler(Looper.getMainLooper()).postDelayed({ done() }, 500L)
        }
        .setNegativeButton("Anuluj", null)
        .show()
}

fun MainActivity.cycleFindPhoneMode() {
    prefs.findPhoneMode = when (prefs.findPhoneMode) {
        "gwizd" -> "klaskanie"
        "klaskanie" -> "oba"
        else -> "gwizd"
    }
    say("Tryb wykrywania: ${prefs.findPhoneMode}.", true)
    if (SoundTriggerService.running) SoundTriggerService.start(this)
}

fun MainActivity.cycleFindPhoneSensitivity() {
    prefs.findPhoneSensitivity = when {
        prefs.findPhoneSensitivity < 0.9f -> 1f
        prefs.findPhoneSensitivity < 1.4f -> 1.5f
        prefs.findPhoneSensitivity < 1.9f -> 2f
        else -> 0.7f
    }
    say("Czułość detektora: ${prefs.findPhoneSensitivity}×.", true)
}

fun MainActivity.calibrateFindPhone(done: () -> Unit) {
    if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
        requestFindPhoneMic()
        return
    }
    SoundTriggerService.start(this, SoundTriggerService.ACTION_CALIBRATE)
    say("Kalibracja: zachowaj ciszę przez pięć sekund, sir.", true)
    Handler(Looper.getMainLooper()).postDelayed({ done() }, 5_500L)
}

fun MainActivity.testFindPhoneAlarm() {
    SoundTriggerService.start(this, SoundTriggerService.ACTION_TEST)
    say("Test alarmu, sir.", true)
}
