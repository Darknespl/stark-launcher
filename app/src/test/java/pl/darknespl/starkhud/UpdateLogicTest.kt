package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {

    private val sha = "56dc48f0c54a6f20a4a558678eaae86787a31b2bbfdda433f731a21709bafcf6"

    private fun manifestJson(
        version: String = "build-75",
        url: String = "https://54-37-223-37.sslip.io/updates/stark-hud/stable/package",
        sha256: String = sha,
        size: Long = 38662999,
        project: String = "stark-hud",
        channel: String = "stable"
    ) = """{"project": "$project", "channel": "$channel", "version": "$version", """ +
        """"package_url": "$url", "sha256": "$sha256", "size": $size, """ +
        """"file_name": "StarkHUD-build-75.apk", "notes": "Poprawka echa Jarvis Live.", """ +
        """"published_at": "2026-12-19T12:34:31+0100"}"""

    @Test
    fun parseVersionBuildVariants() {
        assertEquals(75, UpdateLogic.parseVersionBuild("build-75"))
        assertEquals(75, UpdateLogic.parseVersionBuild("build_75"))
        assertEquals(75, UpdateLogic.parseVersionBuild("75"))
        assertEquals(75, UpdateLogic.parseVersionBuild("v75"))
        assertEquals(75, UpdateLogic.parseVersionBuild("Stark HUD #75"))
        assertNull(UpdateLogic.parseVersionBuild(""))
        assertNull(UpdateLogic.parseVersionBuild("najnowsza"))
    }

    @Test
    fun parseValidManifest() {
        val m = UpdateLogic.parseManifest(manifestJson())
        assertNotNull(m)
        assertEquals(75, m!!.build)
        assertEquals(38662999L, m.size)
        assertEquals(sha, m.sha256)
        assertTrue(m.packageUrl.startsWith("https://"))
        assertEquals("Poprawka echa Jarvis Live.", m.notes)
    }

    @Test
    fun parseManifestRejectsBadData() {
        assertNull(UpdateLogic.parseManifest(""))
        assertNull(UpdateLogic.parseManifest("nie json"))
        assertNull(UpdateLogic.parseManifest(manifestJson(project = "stark-os")))
        assertNull(UpdateLogic.parseManifest(manifestJson(channel = "beta")))
        assertNull(UpdateLogic.parseManifest(manifestJson(version = "najnowsza")))
        assertNull(UpdateLogic.parseManifest(manifestJson(url = "http://54-37-223-37.sslip.io/package")))
        assertNull(UpdateLogic.parseManifest(manifestJson(sha256 = "abc")))
        assertNull(UpdateLogic.parseManifest(manifestJson(size = 0)))
        assertNull(UpdateLogic.parseManifest(manifestJson(size = -5)))
    }

    @Test
    fun decideNewerEqualOlderUnknown() {
        assertEquals(UpdateLogic.Decision.NEWER, UpdateLogic.decide(75, 76))
        assertEquals(UpdateLogic.Decision.EQUAL, UpdateLogic.decide(75, 75))
        assertEquals(UpdateLogic.Decision.OLDER, UpdateLogic.decide(76, 75))
        assertEquals(UpdateLogic.Decision.UNKNOWN, UpdateLogic.decide(75, null))
    }

    @Test
    fun starkControlWinsEvenWhenGithubBuildIsHigher() {
        // Telefon #80, Stark Control #84, GitHub #88 -> instalujemy ze Stark Control.
        assertEquals(
            UpdateLogic.Source.STARK_CONTROL,
            UpdateLogic.chooseSource(starkBuild = 84, githubBuild = 88, currentBuild = 80)
        )
    }

    @Test
    fun githubOnlyWhenStarkControlUnavailable() {
        assertEquals(
            UpdateLogic.Source.GITHUB,
            UpdateLogic.chooseSource(starkBuild = null, githubBuild = 88, currentBuild = 80)
        )
        assertNull(UpdateLogic.chooseSource(starkBuild = null, githubBuild = null, currentBuild = 80))
    }

    @Test
    fun noGithubOfferWhenStarkControlIsCurrent() {
        // Stark Control działa i jest aktualny/równy -> nie proponujemy GitHuba
        // mimo wyższego numeru zapasowego wydania.
        assertEquals(
            UpdateLogic.Source.STARK_CONTROL,
            UpdateLogic.chooseSource(starkBuild = 84, githubBuild = 88, currentBuild = 84)
        )
        assertEquals(
            UpdateLogic.Decision.EQUAL,
            UpdateLogic.decide(84, 84)
        )
    }

    @Test
    fun verifyDownloadChecksSizeAndSha() {
        val m = UpdateLogic.parseManifest(manifestJson())!!
        assertTrue(UpdateLogic.verifyDownload(m.size, sha, m))
        assertTrue(UpdateLogic.verifyDownload(m.size, sha.uppercase(), m))
        assertFalse(UpdateLogic.verifyDownload(m.size - 1, sha, m))
        assertFalse(UpdateLogic.verifyDownload(m.size, "0".repeat(64), m))
        assertFalse(UpdateLogic.verifyDownload(m.size, "nie-sha", m))
    }

    @Test
    fun fallbackSourceLabelsAreExplicit() {
        assertEquals("Stark Control", UpdateLogic.Source.STARK_CONTROL.label)
        assertEquals("GitHub (zapasowo)", UpdateLogic.Source.GITHUB.label)
    }

    @Test
    fun downloadRetryPolicy() {
        assertEquals(3, UpdateLogic.MAX_DOWNLOAD_ATTEMPTS)
        assertEquals(1500L, UpdateLogic.retryDelayMs(1))
        assertEquals(4000L, UpdateLogic.retryDelayMs(2))
        assertEquals(0L, UpdateLogic.retryDelayMs(3))
        assertTrue(UpdateLogic.isRetryableHttp(500))
        assertTrue(UpdateLogic.isRetryableHttp(503))
        assertTrue(UpdateLogic.isRetryableHttp(408))
        assertTrue(UpdateLogic.isRetryableHttp(429))
        assertFalse(UpdateLogic.isRetryableHttp(404))
        assertFalse(UpdateLogic.isRetryableHttp(403))
        assertFalse(UpdateLogic.isRetryableHttp(200))
    }

    @Test
    fun resumeRequiresPartialFileKnownSizeAndEtag() {
        val etag = "\"be818554\""
        assertTrue(UpdateLogic.canResume(1000, 38712751, etag))
        assertFalse(UpdateLogic.canResume(0, 38712751, etag))
        assertFalse(UpdateLogic.canResume(38712751, 38712751, etag))
        assertFalse(UpdateLogic.canResume(40000000, 38712751, etag))
        assertFalse(UpdateLogic.canResume(1000, 0, etag))
        assertFalse(UpdateLogic.canResume(1000, 38712751, null))
        assertFalse(UpdateLogic.canResume(1000, 38712751, "  "))
    }

    @Test
    fun contentRangeParsingAndResumeValidation() {
        val range = UpdateLogic.parseContentRange("bytes 1000-38712750/38712751")
        assertNotNull(range)
        assertEquals(1000L, range!!.start)
        assertEquals(38712750L, range.end)
        assertEquals(38712751L, range.total)
        assertNull(UpdateLogic.parseContentRange(null))
        assertNull(UpdateLogic.parseContentRange("bytes abc"))
        assertNull(UpdateLogic.parseContentRange("bytes 200-100/1000"))
        assertNull(UpdateLogic.parseContentRange("bytes 0-1000/1000"))

        assertTrue(
            UpdateLogic.isValidResumeResponse(
                "bytes 1000-38712750/38712751", expectedStart = 1000, expectedSize = 38712751
            )
        )
        // Zakres od innego miejsca niż koniec pliku częściowego: nie wznawiamy.
        assertFalse(
            UpdateLogic.isValidResumeResponse(
                "bytes 0-38712750/38712751", expectedStart = 1000, expectedSize = 38712751
            )
        )
        // Łączny rozmiar inny niż w manifeście: inna paczka, nie mieszamy.
        assertFalse(
            UpdateLogic.isValidResumeResponse(
                "bytes 1000-1999/2000", expectedStart = 1000, expectedSize = 38712751
            )
        )
        assertFalse(UpdateLogic.isValidResumeResponse(null, 1000, 38712751))
    }

    @Test
    fun sizeMismatchMessageShowsRealBytes() {
        // Regresja build-99: komunikat pokazywał 0, bo plik kasowano przed
        // odczytem rozmiaru. Wiadomość ma nieść prawdziwą liczbę bajtów.
        val message = UpdateLogic.sizeMismatchMessage(12345678, 38712751)
        assertTrue(message.contains("12345678 zamiast 38712751 bajtów"))
        assertFalse(message.contains("(0 zamiast"))
    }

    @Test
    fun httpsUrlValidation() {
        assertTrue(UpdateLogic.isHttpsUrl("https://54-37-223-37.sslip.io/updates/stark-hud/stable/package"))
        assertFalse(UpdateLogic.isHttpsUrl("http://54-37-223-37.sslip.io/package"))
        assertFalse(UpdateLogic.isHttpsUrl("https://"))
        assertFalse(UpdateLogic.isHttpsUrl(""))
    }
}
