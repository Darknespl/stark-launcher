package pl.darknespl.starkhud

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import kotlin.random.Random

// Szybki kanał poleceń Stark Control: long-polling
// GET /api/device/commands/wait?timeout=25 z tokenem urządzenia, tylko po
// dobrowolnym sparowaniu. To NIE jest push FCM: połączenie trzyma wątek
// aplikacji, więc po zabiciu aplikacji przez Androida kanał wraca dopiero
// po otwarciu Stark HUD; wtedy działa dotychczasowy fallback (heartbeat
// co ok. 15 min i przy otwarciu aplikacji/Centrum serwera).
//
// Reconnect z backoff 5 s -> 60 s i jitterem; pauza przy braku sieci,
// niskiej baterii (bez ładowania) i trybie oszczędnym. Starszy serwer bez
// endpointu (HTTP 404) pauzuje kanał na 15 min zamiast mielić błędami.
// Polecenia idą tą samą ścieżką co z heartbeat (ServerLink), z ack
// i deduplikacją po id. Bez nowych uprawnień: sieć sprawdza istniejące
// ACCESS_NETWORK_STATE, baterię sticky intent jak reszta aplikacji.
object ServerFastChannel {

    private const val WAIT_SECONDS = 25
    private const val PAUSE_CHECK_MS = 30_000L
    private const val UNSUPPORTED_PAUSE_MS = 15L * 60 * 1000
    private const val AUTH_PAUSE_MS = 5L * 60 * 1000

    @Volatile
    private var running = false

    @Volatile
    private var thread: Thread? = null

    @Volatile
    var decision: ProfessionalLogic.ChannelDecision =
        ProfessionalLogic.ChannelDecision.PAUSED_NOT_PAIRED
        private set

    @Volatile
    var waiting = false
        private set

    @Volatile
    var lastAttemptAt = 0L
        private set

    @Volatile
    var lastSuccessAt = 0L
        private set

    @Volatile
    var lastError = ""
        private set

    @Volatile
    private var unsupportedUntil = 0L

    @Volatile
    private var authPausedUntil = 0L

    // Startuje wątek kanału, gdy telefon jest sparowany. Bezpieczne do
    // wołania przy każdym otwarciu aplikacji i Centrum serwera.
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (!ServerLink.isPaired(app)) {
            decision = ProfessionalLogic.ChannelDecision.PAUSED_NOT_PAIRED
            return
        }
        synchronized(this) {
            if (thread?.isAlive == true) {
                running = true
                return
            }
            running = true
            thread = Thread({ loop(app) }, "stark-fast-channel").apply {
                isDaemon = true
                start()
            }
        }
    }

    // Zatrzymuje kanał po odłączeniu urządzenia. Bieżące long-polling
    // kończy się najpóźniej po timeoutcie serwera; polecenia odebrane po
    // odłączeniu są odrzucane przed wykonaniem.
    fun stop() {
        running = false
        decision = ProfessionalLogic.ChannelDecision.PAUSED_NOT_PAIRED
        waiting = false
    }

    fun statusLabel(ctx: Context): String {
        if (!ServerLink.isPaired(ctx)) return "NIE SPAROWANY"
        val current = evaluate(ctx)
        return when {
            current != ProfessionalLogic.ChannelDecision.RUN ->
                ProfessionalLogic.channelDecisionLabel(current)
            waiting -> "AKTYWNY (LONG-POLLING)"
            thread?.isAlive == true -> "ŁĄCZENIE…"
            else -> "GOTOWY (START PRZY OTWARCIU)"
        }
    }

    private fun loop(app: Context) {
        var attempt = 0
        while (running) {
            if (!ServerLink.isPaired(app)) {
                decision = ProfessionalLogic.ChannelDecision.PAUSED_NOT_PAIRED
                running = false
                break
            }
            val current = evaluate(app)
            decision = current
            if (current != ProfessionalLogic.ChannelDecision.RUN) {
                sleepInterruptibly(PAUSE_CHECK_MS)
                continue
            }
            try {
                waiting = true
                lastAttemptAt = System.currentTimeMillis()
                val commands = ServerLink.waitForCommands(app, WAIT_SECONDS)
                waiting = false
                lastSuccessAt = System.currentTimeMillis()
                lastError = ""
                attempt = 0
                // Odłączenie w trakcie oczekiwania: nic nie wykonujemy.
                if (running && commands.isNotEmpty() && ServerLink.isPaired(app)) {
                    ServerLink.executeFastCommands(app, commands)
                }
            } catch (e: ServerLink.ServerException) {
                waiting = false
                lastError = e.message.orEmpty()
                when (e.httpCode) {
                    404 -> {
                        // Starszy Stark Control bez endpointu: fallback
                        // okresowy działa dalej, kanał sprawdza za 15 min.
                        unsupportedUntil = System.currentTimeMillis() + UNSUPPORTED_PAUSE_MS
                        decision = ProfessionalLogic.ChannelDecision.PAUSED_UNSUPPORTED
                        sleepInterruptibly(PAUSE_CHECK_MS)
                    }
                    401, 403 -> {
                        authPausedUntil = System.currentTimeMillis() + AUTH_PAUSE_MS
                        decision = ProfessionalLogic.ChannelDecision.PAUSED_AUTH
                        sleepInterruptibly(PAUSE_CHECK_MS)
                    }
                    else -> {
                        sleepInterruptibly(
                            ProfessionalLogic.backoffMs(attempt, Random.nextDouble())
                        )
                        attempt++
                    }
                }
            } catch (e: Exception) {
                waiting = false
                lastError = "Brak połączenia z serwerem Stark Control."
                sleepInterruptibly(
                    ProfessionalLogic.backoffMs(attempt, Random.nextDouble())
                )
                attempt++
            }
        }
        waiting = false
    }

    private fun evaluate(ctx: Context): ProfessionalLogic.ChannelDecision {
        val now = System.currentTimeMillis()
        return ProfessionalLogic.channelDecision(
            paired = ServerLink.isPaired(ctx),
            networkAvailable = networkAvailable(ctx),
            batteryPercent = ServerLink.batteryPercent(ctx),
            charging = isCharging(ctx),
            powerSaveMode = isPowerSaveMode(ctx),
            serverUnsupported = now < unsupportedUntil,
            authRejected = now < authPausedUntil
        )
    }

    private fun networkAvailable(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            // Gdy stanu sieci nie da się odczytać, nie blokujemy kanału:
            // błąd połączenia obsłuży backoff.
            true
        }
    }

    private fun isCharging(ctx: Context): Boolean {
        return try {
            val intent = ctx.registerReceiver(
                null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
        } catch (_: Exception) {
            false
        }
    }

    private fun isPowerSaveMode(ctx: Context): Boolean {
        return try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        } catch (_: Exception) {
            false
        }
    }

    private fun sleepInterruptibly(ms: Long) {
        var left = ms
        while (running && left > 0) {
            val chunk = left.coerceAtMost(1_000L)
            try {
                Thread.sleep(chunk)
            } catch (_: InterruptedException) {
                return
            }
            left -= chunk
        }
    }
}
