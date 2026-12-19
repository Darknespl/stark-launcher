package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TylkoStarkLogicTest {

    @Test
    fun `missing or invalid mode value keeps previous behaviour`() {
        assertFalse(TylkoStarkLogic.resolveModeEnabled(null))
        assertFalse(TylkoStarkLogic.resolveModeEnabled(false))
        assertTrue(TylkoStarkLogic.resolveModeEnabled(true))
    }

    @Test
    fun `checklist progress counts only required items`() {
        val progress = TylkoStarkLogic.checklistProgress(
            listOf(
                TylkoStarkLogic.ChecklistItem("home", "Launcher", "", true),
                TylkoStarkLogic.ChecklistItem("notif", "Powiadomienia", "", false),
                TylkoStarkLogic.ChecklistItem("browser", "Przeglądarka", "", false, required = false)
            )
        )
        assertEquals(1, progress.done)
        assertEquals(2, progress.total)
        assertEquals(50, progress.percent)
        assertFalse(progress.ready)
    }

    @Test
    fun `gesture zones require inward direction`() {
        assertTrue(TylkoStarkLogic.gestureFires(TylkoStarkLogic.GestureZone.LEFT, 60f, 10f, 48f))
        assertFalse(TylkoStarkLogic.gestureFires(TylkoStarkLogic.GestureZone.LEFT, -60f, 0f, 48f))
        assertTrue(TylkoStarkLogic.gestureFires(TylkoStarkLogic.GestureZone.RIGHT, -60f, -10f, 48f))
        assertTrue(TylkoStarkLogic.gestureFires(TylkoStarkLogic.GestureZone.BOTTOM, 8f, -70f, 48f))
        assertFalse(TylkoStarkLogic.gestureFires(TylkoStarkLogic.GestureZone.BOTTOM, 80f, -20f, 48f))
    }

    @Test
    fun `gesture exceptions and own package disable overlays`() {
        val exceptions = listOf(" Com.Example.Game ", "invalid", "com.example.game")
        assertEquals(setOf("com.example.game"), TylkoStarkLogic.normalizeExceptions(exceptions))
        assertFalse(
            TylkoStarkLogic.gesturesAllowed(true, true, "com.example.game", "pl.darknespl.starkhud", exceptions)
        )
        assertFalse(
            TylkoStarkLogic.gesturesAllowed(true, true, "pl.darknespl.starkhud", "pl.darknespl.starkhud", emptyList())
        )
        assertTrue(
            TylkoStarkLogic.gesturesAllowed(true, true, "com.example.mail", "pl.darknespl.starkhud", exceptions)
        )
        assertFalse(
            TylkoStarkLogic.gesturesAllowed(false, true, "com.example.mail", "pl.darknespl.starkhud", emptyList())
        )
    }

    @Test
    fun `gesture action parsing falls back and cycles`() {
        assertEquals(
            TylkoStarkLogic.GestureAction.RECENTS,
            TylkoStarkLogic.GestureAction.fromId("recents", TylkoStarkLogic.GestureAction.DRAWER)
        )
        assertEquals(
            TylkoStarkLogic.GestureAction.DRAWER,
            TylkoStarkLogic.GestureAction.fromId("broken", TylkoStarkLogic.GestureAction.DRAWER)
        )
        assertEquals(
            TylkoStarkLogic.GestureAction.DRAWER,
            TylkoStarkLogic.nextGestureAction(TylkoStarkLogic.GestureAction.NONE)
        )
    }

    private data class N(val pkg: String, val app: String, val group: String?, val id: Int)

    @Test
    fun `notifications group by app and conversation preserving order`() {
        val groups = TylkoStarkLogic.groupNotifications(
            listOf(
                N("chat", "Czat", "anna", 1),
                N("mail", "Poczta", null, 2),
                N("chat", "Czat", "anna", 3),
                N("chat", "Czat", "jan", 4)
            ),
            { it.pkg }, { it.app }, { it.group }
        )
        assertEquals(listOf("Czat", "Poczta", "Czat"), groups.map { it.label })
        assertEquals(listOf(1, 3), groups[0].items.map { it.id })
        assertEquals(listOf(2), groups[1].items.map { it.id })
        assertEquals(listOf(4), groups[2].items.map { it.id })
    }

    @Test
    fun `browser urls accept domains and searches only`() {
        assertEquals("https://example.com/a", TylkoStarkLogic.browserUrl("example.com/a"))
        assertEquals("https://example.com", TylkoStarkLogic.browserUrl("https://example.com"))
        assertTrue(TylkoStarkLogic.browserUrl("pogoda Warszawa")!!.contains("google.com/search"))
        assertNull(TylkoStarkLogic.browserUrl("  "))
        assertNull(TylkoStarkLogic.browserUrl("https://example.com\njavascript:alert(1)"))
    }

    @Test
    fun `snooze duration is bounded`() {
        assertEquals(3_600_000L, TylkoStarkLogic.snoozeDurationMs(1))
        assertEquals(86_400_000L, TylkoStarkLogic.snoozeDurationMs(99))
    }
}
