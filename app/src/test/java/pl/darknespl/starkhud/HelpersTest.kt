package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HelpersTest {

    @Test
    fun editDistanceBasics() {
        assertEquals(0, Helpers.editDistance("spotify", "spotify"))
        assertEquals(1, Helpers.editDistance("spotify", "spotifi"))
        assertEquals(3, Helpers.editDistance("kitten", "sitting"))
        assertEquals(4, Helpers.editDistance("", "test"))
        assertEquals(4, Helpers.editDistance("test", ""))
    }

    @Test
    fun durationTextFormats() {
        assertEquals("", Helpers.durationText(0))
        assertEquals("45 s", Helpers.durationText(45))
        assertEquals("5 min", Helpers.durationText(300))
        assertEquals("1 godz. 5 min 3 s", Helpers.durationText(3903))
        assertEquals("2 godz.", Helpers.durationText(7200))
    }

    @Test
    fun parseTimeVariants() {
        assertEquals(Pair(7, 0), Helpers.parseTime("7"))
        assertEquals(Pair(7, 30), Helpers.parseTime("7:30"))
        assertEquals(Pair(23, 59), Helpers.parseTime("23.59"))
        assertEquals(Pair(8, 15), Helpers.parseTime("o 8 15"))
        assertNull(Helpers.parseTime("24:00"))
        assertNull(Helpers.parseTime("7:60"))
        assertNull(Helpers.parseTime("bez godziny"))
    }

    @Test
    fun categorizeByPackage() {
        assertEquals("SPOŁECZNOŚCI", Helpers.categorize("com.whatsapp", -1))
        assertEquals("MULTIMEDIA", Helpers.categorize("com.spotify.music", -1))
        assertEquals("INTERNET", Helpers.categorize("com.android.chrome", -1))
        assertEquals("PRACA", Helpers.categorize("com.google.android.gm.gmail", -1))
        assertEquals("INNE", Helpers.categorize("pl.example.cos", -1))
    }

    @Test
    fun stripOpenWordVariants() {
        val words = setOf("open", "otwórz", "uruchom")
        assertEquals("spotify", Helpers.stripOpenWord("otwórz spotify", words))
        assertEquals("Spotify", Helpers.stripOpenWord("open Spotify", words))
        assertEquals("spotify", Helpers.stripOpenWord("spotify", words))
        assertEquals("open", Helpers.stripOpenWord("open", words))
    }

    @Test
    fun fixTypoVariants() {
        val known = listOf("pogoda", "bateria", "ustawienia")
        assertEquals("pogoda", Helpers.fixTypo("pogda", known, emptyList()))
        assertNull(Helpers.fixTypo("pogoda", known, emptyList()))
        assertNull(Helpers.fixTypo("xyz", known, emptyList()))
        assertNull(Helpers.fixTypo("pogda", known, listOf("Pogda App")))
    }

    @Test
    fun parseBuildNumberVariants() {
        assertEquals(42, Helpers.parseBuildNumber("Stark HUD #42"))
        assertNull(Helpers.parseBuildNumber("Stark HUD"))
    }

    @Test
    fun appEntryKey() {
        assertEquals("com.example/.Main", AppEntry("Example", "com.example", ".Main").key)
        assertEquals("INNE", AppEntry("Example", "com.example", ".Main").cat)
    }
}
