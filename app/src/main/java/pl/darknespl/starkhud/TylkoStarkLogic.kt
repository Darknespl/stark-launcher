package pl.darknespl.starkhud

/**
 * Pure decisions for the opt-in "TYLKO STARK" mode. Keeping these helpers free
 * of Android types makes the upgrade defaults, checklist progress, gesture
 * routing and notification grouping directly unit-testable.
 */
object TylkoStarkLogic {

    enum class GestureAction(val id: String, val label: String) {
        DRAWER("drawer", "Aplikacje Starka"),
        SHADE("shade", "Panel Starka"),
        HOME("home", "Ekran główny"),
        BACK("back", "Wstecz"),
        RECENTS("recents", "Ostatnie aplikacje"),
        NOTIFICATIONS("notifications", "Powiadomienia systemowe"),
        QUICK_SETTINGS("quick_settings", "Szybkie ustawienia systemowe"),
        LOCK("lock", "Blokada ekranu"),
        SCREENSHOT("screenshot", "Zrzut ekranu"),
        POWER("power", "Menu zasilania"),
        NONE("none", "Wyłączony");

        companion object {
            fun fromId(id: String?, fallback: GestureAction): GestureAction =
                values().firstOrNull { it.id == id?.trim()?.lowercase() } ?: fallback
        }
    }

    enum class GestureZone(val id: String, val label: String, val defaultAction: GestureAction) {
        LEFT("left", "Lewa krawędź", GestureAction.DRAWER),
        RIGHT("right", "Prawa krawędź", GestureAction.SHADE),
        BOTTOM("bottom", "Dolna krawędź", GestureAction.SHADE)
    }

    data class ChecklistItem(
        val id: String,
        val title: String,
        val benefit: String,
        val done: Boolean,
        val required: Boolean = true
    )

    data class ChecklistProgress(val done: Int, val total: Int, val percent: Int, val ready: Boolean)

    /** Missing/invalid saved values must reproduce the pre-package behavior: mode off. */
    fun resolveModeEnabled(stored: Boolean?): Boolean = stored == true

    fun checklistProgress(items: List<ChecklistItem>): ChecklistProgress {
        val required = items.filter { it.required }
        val total = required.size
        val done = required.count { it.done }
        val percent = if (total == 0) 100 else (done * 100 / total)
        return ChecklistProgress(done, total, percent, total == 0 || done == total)
    }

    fun nextGestureAction(current: GestureAction): GestureAction {
        val all = GestureAction.values()
        return all[(all.indexOf(current) + 1) % all.size]
    }

    /**
     * Classifies an inward swipe. Side zones need a mostly horizontal swipe;
     * the bottom zone needs a mostly upward swipe. Returning null means the
     * touch is left alone as much as an overlay strip can leave it alone.
     */
    fun gestureFires(zone: GestureZone, dx: Float, dy: Float, threshold: Float): Boolean {
        if (threshold <= 0f) return false
        return when (zone) {
            GestureZone.LEFT -> dx >= threshold && kotlin.math.abs(dy) <= dx * 1.4f
            GestureZone.RIGHT -> -dx >= threshold && kotlin.math.abs(dy) <= -dx * 1.4f
            GestureZone.BOTTOM -> -dy >= threshold && kotlin.math.abs(dx) <= -dy * 1.4f
        }
    }

    fun normalizeExceptions(packages: Collection<String>): Set<String> =
        packages.map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it.contains('.') && !it.contains(' ') }
            .toSet()

    fun gesturesAllowed(
        modeEnabled: Boolean,
        gesturesEnabled: Boolean,
        foregroundPackage: String?,
        ownPackage: String,
        exceptions: Collection<String>
    ): Boolean {
        if (!modeEnabled || !gesturesEnabled) return false
        val fg = foregroundPackage?.trim()?.lowercase().orEmpty()
        if (fg.isEmpty() || fg == ownPackage.lowercase()) return false
        return fg !in normalizeExceptions(exceptions)
    }

    data class NotificationGroup<T>(val key: String, val label: String, val items: List<T>)

    /**
     * Groups notifications by app while preserving the newest-first order of
     * both groups and items supplied by the notification listener.
     */
    fun <T> groupNotifications(
        items: List<T>,
        packageOf: (T) -> String,
        appOf: (T) -> String,
        groupOf: (T) -> String?
    ): List<NotificationGroup<T>> {
        val grouped = LinkedHashMap<String, MutableList<T>>()
        val labels = HashMap<String, String>()
        for (item in items) {
            val pkg = packageOf(item).ifBlank { "unknown" }
            val group = groupOf(item)?.takeIf { it.isNotBlank() }
            // A package-level group is easier to scan than Android's opaque
            // group keys; keep the group key only as a tie-breaker suffix when
            // one app posts several unrelated conversations.
            val key = if (group == null) pkg else "$pkg|$group"
            grouped.getOrPut(key) { ArrayList() }.add(item)
            labels.putIfAbsent(key, appOf(item).ifBlank { pkg })
        }
        return grouped.entries.map { (key, values) ->
            NotificationGroup(key, labels[key] ?: key, values.toList())
        }
    }

    /** Snoozing is the safe public-API equivalent of muting one notification. */
    fun snoozeDurationMs(hours: Int = 1): Long = hours.coerceIn(1, 24) * 60L * 60L * 1000L

    fun browserUrl(input: String?): String? {
        val raw = input?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val candidate = when {
            raw.startsWith("https://", true) || raw.startsWith("http://", true) -> raw
            raw.contains(' ') || !raw.contains('.') ->
                "https://www.google.com/search?q=" + java.net.URLEncoder.encode(raw, "UTF-8")
            else -> "https://$raw"
        }
        return candidate.takeIf {
            (it.startsWith("https://", true) || it.startsWith("http://", true)) &&
                !it.contains('\n') && !it.contains('\r')
        }
    }
}
