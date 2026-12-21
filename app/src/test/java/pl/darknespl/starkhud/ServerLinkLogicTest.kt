package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerLinkLogicTest {

    // ---------- kanał aktualizacji ----------

    @Test
    fun channelDefaultsToStable() {
        assertEquals("stable", ServerLinkLogic.DEFAULT_CHANNEL)
        assertEquals("stable", ServerLinkLogic.normalizeChannel(null))
        assertEquals("stable", ServerLinkLogic.normalizeChannel(""))
        assertEquals("stable", ServerLinkLogic.normalizeChannel("stable"))
        assertEquals("stable", ServerLinkLogic.normalizeChannel("nightly"))
        assertEquals("beta", ServerLinkLogic.normalizeChannel("beta"))
        assertEquals("beta", ServerLinkLogic.normalizeChannel(" BETA "))
        assertEquals(
            "/updates/stark-hud/stable/manifest.json",
            ServerLinkLogic.manifestPath(null)
        )
        assertEquals(
            "/updates/stark-hud/beta/manifest.json",
            ServerLinkLogic.manifestPath("beta")
        )
    }

    @Test
    fun manifestParserRespectsChannel() {
        val sha = "56dc48f0c54a6f20a4a558678eaae86787a31b2bbfdda433f731a21709bafcf6"
        fun manifest(channel: String) =
            """{"project":"stark-hud","channel":"$channel","version":"build-104",""" +
                """"package_url":"https://example.com/package","sha256":"$sha","size":12345,"notes":"x"}"""
        // Domyślnie stable: manifest beta odrzucony, jak dotąd.
        assertNotNull(UpdateLogic.parseManifest(manifest("stable")))
        assertNull(UpdateLogic.parseManifest(manifest("beta")))
        // Po jawnym wyborze beta: manifest beta przyjęty, stable odrzucony.
        assertNotNull(UpdateLogic.parseManifest(manifest("beta"), "beta"))
        assertNull(UpdateLogic.parseManifest(manifest("stable"), "beta"))
    }

    // ---------- parsowanie heartbeat i poleceń ----------

    private val heartbeatJson = """
        {
          "server_time": "2026-12-21T10:00:00+01:00",
          "device": {"id": "dev-1", "name": "Samsung SM-G990B2"},
          "monitoring": {
            "cpu_percent": 12.5,
            "ram": {"used": 1073741824, "total": 4294967296, "percent": 25},
            "disk": {"used": 32212254720, "total": 42949672960, "percent": 75},
            "uptime_seconds": 90061,
            "load": [0.10, 0.20, 0.30],
            "services": {"stark-control": "active", "stark-build": "inactive"},
            "cert": {"status": "ok", "expires_at": "2027-03-01"},
            "vps_expires_at": "2026-12-26T12:23:00+01:00",
            "vps_days_left": 5,
            "alerts": [{"level": "warning", "code": "disk_high", "message_pl": "Dysk prawie pełny"}]
          },
          "build": {
            "current": null,
            "last": {"branch": "main", "commit": "346bfc6c2cb6", "status": "failed",
                     "started_at": "2026-12-21T09:00:00+01:00", "build_number": 104, "publish": true},
            "queue": {"pending": 1, "items": [{"branch": "main", "status": "queued"}]}
          },
          "alerts": [],
          "releases": [
            {"id": "r1", "channel": "stable", "version": "build-103", "notes": "ok",
             "published": true, "published_at": "2026-12-20T11:00:00+01:00",
             "size": 38662999, "sha256": "abc", "downloads": 3},
            {"id": "r2", "channel": "beta", "version": "build-105", "notes": "beta",
             "published": true, "published_at": "2026-12-21T09:30:00+01:00",
             "size": 38663000, "sha256": "def", "downloads": 0},
            {"id": "r3", "channel": "stable", "version": "build-106", "notes": "szkic",
             "published": false, "published_at": "", "size": 1, "sha256": "", "downloads": 0}
          ],
          "files": [
            {"id": "f1", "name": "backup.zip", "size": 2048, "sha256": "aa",
             "public": false, "downloads": 1, "created_at": "2026-12-21T08:00:00+01:00",
             "source": "panel"}
          ],
          "events": [{"id": "e1", "ts": "2026-12-21T09:59:00+01:00", "kind": "heartbeat", "detail": "ok"}],
          "latest_event_id": "e1",
          "commands": [
            {"id": "c1", "type": "notify", "message": "Cześć, sir", "status": "pending",
             "created_at": "2026-12-21T09:58:00+01:00"},
            {"id": "c2", "type": "check_update", "message": "", "status": "pending",
             "created_at": "2026-12-21T09:58:30+01:00"},
            {"id": "", "type": "status", "message": "", "status": "pending", "created_at": ""},
            {"id": "c3", "type": "", "message": "", "status": "pending", "created_at": ""}
          ],
          "sync": {"revision": 4, "updated_at": "2026-12-21T07:00:00+01:00",
                   "device_id": "dev-1", "size": 1234, "sha256": "ff"},
          "poll_interval_seconds": 900,
          "notifications_note": "sprawdzanie okresowe"
        }
    """.trimIndent()

    @Test
    fun parseHeartbeatFull() {
        val hb = ServerLinkLogic.parseHeartbeat(heartbeatJson)
        assertNotNull(hb)
        hb!!
        assertEquals(12.5, hb.monitoring!!.cpuPercent!!, 0.001)
        assertEquals(25.0, hb.monitoring.ramPercent!!, 0.001)
        assertEquals(5, hb.monitoring.vpsDaysLeft)
        assertEquals(2, hb.monitoring.services.size)
        assertNull(hb.build!!.current)
        assertEquals(104, hb.build.last!!.buildNumber)
        assertTrue(hb.build!!.last!!.isFailed)
        assertEquals(1, hb.build!!.queuePending)
        assertEquals(103, hb.latestPublishedBuild("stable"))
        assertEquals(105, hb.latestPublishedBuild("beta"))
        assertEquals("e1", hb.latestEventId)
        assertEquals(900L, hb.pollIntervalSeconds)
        assertEquals(4L, hb.sync!!.revision)
        assertEquals(1, hb.files.size)
        assertEquals("backup.zip", hb.files[0].name)
        assertTrue(hb.allAlerts().any { it.code == "disk_high" })
    }

    @Test
    fun parseHeartbeatDefensive() {
        assertNull(ServerLinkLogic.parseHeartbeat(""))
        assertNull(ServerLinkLogic.parseHeartbeat("nie json"))
        assertNull(ServerLinkLogic.parseHeartbeat("[1,2]"))
        val empty = ServerLinkLogic.parseHeartbeat("{}")
        assertNotNull(empty)
        assertNull(empty!!.monitoring)
        assertNull(empty.build)
        assertTrue(empty.commands.isEmpty())
        assertEquals(900L, empty.pollIntervalSeconds)
        // Dziwne typy nie wywracają parsera.
        val weird = ServerLinkLogic.parseHeartbeat(
            """{"monitoring":{"cpu_percent":"dużo","ram":"x","services":[1]},
                "build":{"current":"x","last":{"build_number":"build-9","status":"success"}},
                "releases":"x","commands":[{"id":7,"type":"STATUS"}]}"""
        )
        assertNotNull(weird)
        assertNull(weird!!.monitoring!!.cpuPercent)
        assertEquals(9, weird.build!!.last!!.buildNumber)
        assertEquals(1, weird.commands.size)
        assertEquals("7", weird.commands[0].id)
    }

    @Test
    fun parseCommandsAndClassify() {
        val commands = ServerLinkLogic.parseCommandsJson(heartbeatJson)
        // Wpisy bez id albo bez typu są odrzucane.
        assertEquals(listOf("c1", "c2"), commands.map { it.id })
        assertEquals(
            ServerLinkLogic.CommandKind.NOTIFY,
            ServerLinkLogic.classifyCommand(commands[0].type)
        )
        assertEquals(
            ServerLinkLogic.CommandKind.CHECK_UPDATE,
            ServerLinkLogic.classifyCommand("check_update")
        )
        assertEquals(
            ServerLinkLogic.CommandKind.BACKUP_SETTINGS,
            ServerLinkLogic.classifyCommand("backup_settings")
        )
        assertEquals(
            ServerLinkLogic.CommandKind.STATUS,
            ServerLinkLogic.classifyCommand(" status ")
        )
        assertEquals(
            ServerLinkLogic.CommandKind.UNKNOWN,
            ServerLinkLogic.classifyCommand("format_disk")
        )
        assertTrue(ServerLinkLogic.parseCommandsJson("").isEmpty())
    }

    @Test
    fun parsePairErrorAndConflict() {
        val pair = ServerLinkLogic.parsePair(
            """{"device_id":"dev-9","token":"sekret","server_time":"2026-12-21T10:00:00+01:00"}"""
        )
        assertNotNull(pair)
        assertEquals("dev-9", pair!!.deviceId)
        assertNull(ServerLinkLogic.parsePair("""{"device_id":"dev-9"}"""))
        assertNull(ServerLinkLogic.parsePair("{}"))
        assertEquals("Kod wygasł", ServerLinkLogic.parseError("""{"error":"Kod wygasł"}"""))
        assertEquals("", ServerLinkLogic.parseError("{}"))
        assertEquals(
            7L,
            ServerLinkLogic.parseConflictRevision("""{"error":"konflikt","current_revision":7}""")
        )
        assertNull(ServerLinkLogic.parseConflictRevision("{}"))
    }

    @Test
    fun parseSyncPayload() {
        val payload = ServerLinkLogic.parseSync(
            """{"sync":{"revision":2,"updated_at":"2026-12-21T07:00:00+01:00",
                "device_id":"dev-1","size":10,"sha256":"aa","ciphertext_base64":"QUJD"}}"""
        )
        assertNotNull(payload)
        assertEquals(2L, payload!!.meta!!.revision)
        assertEquals("QUJD", payload.ciphertextBase64)
        val none = ServerLinkLogic.parseSync("""{"sync":null}""")
        assertNotNull(none)
        assertNull(none!!.meta)
        assertNull(ServerLinkLogic.parseSync("nie json"))
    }

    // ---------- decyzje powiadomień ----------

    private fun snapshot(
        online: Boolean = true,
        latest: Int? = 103,
        current: Int = 103,
        last: ServerLinkLogic.BuildInfo? = null,
        alerts: List<ServerLinkLogic.ServerAlert> = emptyList()
    ) = ServerLinkLogic.NoticeSnapshot(online, latest, current, last, alerts)

    private fun failedBuild(number: Int) = ServerLinkLogic.BuildInfo(
        branch = "main", commit = "abc123", status = "failed",
        startedAt = "2026-12-21T09:00:00+01:00", buildNumber = number, publish = "tak"
    )

    @Test
    fun newBuildNotifiesOnce() {
        val (first, state1) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true),
            snapshot(latest = 104, current = 103)
        )
        assertEquals(1, first.size)
        assertEquals(ServerLinkLogic.NoticeKind.NEW_BUILD, first[0].kind)
        val (second, _) = ServerLinkLogic.decideNotices(
            state1, snapshot(latest = 104, current = 103)
        )
        assertTrue(second.isEmpty())
        // Po instalacji builda nie ma powiadomienia wstecz.
        val (third, _) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true),
            snapshot(latest = 104, current = 104)
        )
        assertTrue(third.isEmpty())
    }

    @Test
    fun failedBuildNotifiesOncePerBuild() {
        val (first, state1) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true),
            snapshot(last = failedBuild(104))
        )
        assertEquals(1, first.count { it.kind == ServerLinkLogic.NoticeKind.BUILD_FAILED })
        val (second, state2) = ServerLinkLogic.decideNotices(
            state1, snapshot(last = failedBuild(104))
        )
        assertTrue(second.isEmpty())
        val (third, _) = ServerLinkLogic.decideNotices(
            state2, snapshot(last = failedBuild(105))
        )
        assertEquals(1, third.count { it.kind == ServerLinkLogic.NoticeKind.BUILD_FAILED })
    }

    @Test
    fun offlineAndBackNotifyOnceEach() {
        // Przed pierwszym udanym heartbeat nie straszymy niedostępnością.
        val (initial, state0) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(),
            snapshot(online = false)
        )
        assertTrue(initial.isEmpty())
        assertEquals(false, state0.serverOnline)

        val (online, state1) = ServerLinkLogic.decideNotices(state0, snapshot(online = true))
        assertEquals(1, online.count { it.kind == ServerLinkLogic.NoticeKind.SERVER_BACK })

        val (offline, state2) = ServerLinkLogic.decideNotices(
            state1, snapshot(online = false)
        )
        assertEquals(1, offline.count { it.kind == ServerLinkLogic.NoticeKind.SERVER_OFFLINE })

        val (offlineAgain, state3) = ServerLinkLogic.decideNotices(
            state2, snapshot(online = false)
        )
        assertTrue(offlineAgain.isEmpty())

        val (back, _) = ServerLinkLogic.decideNotices(state3, snapshot(online = true))
        assertEquals(1, back.count { it.kind == ServerLinkLogic.NoticeKind.SERVER_BACK })
    }

    @Test
    fun diskAlertNotifiesOnceUntilCleared() {
        val alert = ServerLinkLogic.ServerAlert("warning", "disk_high", "Dysk prawie pełny")
        val (first, state1) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true),
            snapshot(alerts = listOf(alert))
        )
        assertEquals(1, first.count { it.kind == ServerLinkLogic.NoticeKind.DISK_ALERT })
        val (second, state2) = ServerLinkLogic.decideNotices(
            state1, snapshot(alerts = listOf(alert))
        )
        assertTrue(second.isEmpty())
        val (_, state3) = ServerLinkLogic.decideNotices(state2, snapshot())
        assertFalse(state3.diskAlertActive)
        val (again, _) = ServerLinkLogic.decideNotices(
            state3, snapshot(alerts = listOf(alert))
        )
        assertEquals(1, again.count { it.kind == ServerLinkLogic.NoticeKind.DISK_ALERT })
    }

    // ---------- synchronizacja kopii ----------

    @Test
    fun syncEncryptDecryptRoundTrip() {
        val export = """{"theme":{"t":"s","v":"jarvis"},"voice":{"t":"b","v":true}}"""
        val ciphertext = ServerSync.encryptSettings(export, "haslo-kopii-123".toCharArray())
        assertFalse(ciphertext.contains("jarvis"))
        val plain = ServerSync.decryptSettings(ciphertext, "haslo-kopii-123".toCharArray())
        val root = JsonMini.parseObject(plain)
        assertNotNull(root)
        assertTrue(root!!.containsKey("theme"))
        assertTrue(ServerSync.sha256OfCiphertext(ciphertext).matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun syncWrongPasswordFails() {
        val ciphertext = ServerSync.encryptSettings(
            """{"theme":{"t":"s","v":"jarvis"}}""",
            "dobre-haslo-123".toCharArray()
        )
        try {
            ServerSync.decryptSettings(ciphertext, "zle-haslo-1234".toCharArray())
            fail("Złe hasło powinno rzucić wyjątek")
        } catch (expected: Exception) {
            // AES-GCM odrzuca złe hasło i podmienioną treść.
        }
        try {
            ServerSync.decryptSettings("to-nie-jest-base64!!!", "dobre-haslo-123".toCharArray())
            fail("Uszkodzony base64 powinien rzucić wyjątek")
        } catch (expected: Exception) {
        }
    }

    @Test
    fun syncSanitizeRemovesSecrets() {
        val export = """
            {"theme":{"t":"s","v":"jarvis"},
             "geminiKeyEnc":{"t":"s","v":"SEKRET"},
             "serverToken":{"t":"s","v":"SEKRET2"},
             "device_id":{"t":"s","v":"dev-1"},
             "chat":{"t":"s","v":"rozmowa"}}
        """.trimIndent()
        val clean = ServerSync.sanitizeExport(export)
        assertFalse(clean.contains("SEKRET"))
        assertFalse(clean.contains("dev-1"))
        assertTrue(clean.contains("jarvis"))
        assertEquals(
            setOf("geminiKeyEnc", "serverToken", "device_id"),
            ServerSync.removedKeys(export).toSet()
        )
        // Szyfrowana kopia też nie zawiera sekretów po odszyfrowaniu.
        val ciphertext = ServerSync.encryptSettings(export, "haslo-kopii-123".toCharArray())
        val plain = ServerSync.decryptSettings(ciphertext, "haslo-kopii-123".toCharArray())
        assertFalse(plain.contains("SEKRET"))
        assertEquals("{}", ServerSync.sanitizeExport("nie json"))
    }

    @Test
    fun spokenSummaryMentionsServerAndBuild() {
        val hb = ServerLinkLogic.parseHeartbeat(heartbeatJson)!!
        val text = ServerLinkLogic.spokenSummary(hb, currentBuild = 103, channel = "stable")
        assertTrue(text.contains("Serwer działa"))
        assertTrue(text.contains("aktualny build-103"))
        val betaText = ServerLinkLogic.spokenSummary(hb, currentBuild = 103, channel = "beta")
        assertTrue(betaText.contains("build-105"))
        assertTrue(ServerLinkLogic.spokenLastBuild(hb).contains("build-104"))
    }
}
