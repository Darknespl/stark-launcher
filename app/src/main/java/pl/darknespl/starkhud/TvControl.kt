package pl.darknespl.starkhud

import android.content.Context
import android.net.wifi.WifiManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Standard, documented TV controls only:
 * SSDP discovery + DIAL app launch and Wake-on-LAN.
 *
 * No private Hisense/VIDAA protocol, extracted certificate or guessed PIN is
 * used. Full remote control therefore remains model/firmware dependent.
 * Raw sockets are used for HTTP so cleartext can be restricted in code to
 * private LAN addresses instead of enabling cleartext for the whole app.
 */
object TvControl {

    data class Result(val ok: Boolean, val message: String, val device: MegaLogic.DialDevice? = null, val appUrl: String = "")

    fun discover(ctx: Context, timeoutMs: Int = 4_000): List<MegaLogic.DialDevice> {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = try {
            wifi?.createMulticastLock("stark-dial")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            null
        }
        val found = LinkedHashMap<String, MegaLogic.DialDevice>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 700
            }
            val request = (
                "M-SEARCH * HTTP/1.1\r\n" +
                    "HOST: 239.255.255.250:1900\r\n" +
                    "MAN: \"ssdp:discover\"\r\n" +
                    "MX: 3\r\n" +
                    "ST: urn:dial-multiscreen-org:service:dial:1\r\n\r\n"
                ).toByteArray(StandardCharsets.US_ASCII)
            val target = InetAddress.getByName("239.255.255.250")
            repeat(2) {
                socket.send(DatagramPacket(request, request.size, target, 1900))
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buffer = ByteArray(8_192)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val raw = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    MegaLogic.parseSsdpResponse(raw)?.let { found[it.host] = it }
                } catch (_: Exception) {
                    // Socket timeout: keep waiting until the overall deadline.
                }
            }
        } catch (_: Exception) {
        } finally {
            try { socket?.close() } catch (_: Exception) {
            }
            try { if (lock?.isHeld == true) lock.release() } catch (_: Exception) {
            }
        }
        return found.values.toList()
    }

    /** Fetches the UPnP description and extracts the DIAL Application-URL. */
    fun resolveDial(device: MegaLogic.DialDevice): Result {
        val response = httpRequest("GET", device.location) ?: return Result(false, "Telewizor nie odpowiada na opis DIAL.")
        val appUrl = response.headers["application-url"].orEmpty().trim()
        if (appUrl.isEmpty()) {
            return Result(false, "Wykryto urządzenie, ale nie ogłasza ono DIAL Application-URL.", device)
        }
        val host = appUrl.substringAfter("://").substringBefore('/').substringBefore(':')
        if (!MegaLogic.isPrivateIpv4(host)) return Result(false, "Odrzucono DIAL poza siecią lokalną.", device)
        return Result(true, "DIAL gotowy: ${device.host}", device, appUrl)
    }

    fun launchApp(applicationUrl: String, app: String): Result {
        val url = MegaLogic.dialAppUrl(applicationUrl, app)
            ?: return Result(false, "Nieprawidłowy adres DIAL albo aplikacja.")
        val state = httpRequest("GET", url)
        if (state?.status == 404) return Result(false, "$app nie jest dostępny przez DIAL na tym telewizorze.")
        val response = httpRequest("POST", url, ByteArray(0))
            ?: return Result(false, "Telewizor nie odpowiada. Sprawdź, czy jest włączony i w tej samej sieci Wi-Fi.")
        return if (response.status in 200..299) {
            Result(true, "Uruchamiam $app na telewizorze, sir.")
        } else {
            Result(false, "Telewizor odrzucił uruchomienie $app (HTTP ${response.status}).")
        }
    }

    fun testHost(host: String): Result {
        if (!MegaLogic.isPrivateIpv4(host)) return Result(false, "Podaj prywatny adres IP telewizora, np. 192.168.1.20.")
        val ports = listOf(8008, 8009, 8060, 80, 443, 36669)
        for (port in ports) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 900)
                    return Result(true, "Telewizor odpowiada pod $host:$port. DIAL nadal wymaga wykrywania SSDP.")
                }
            } catch (_: Exception) {
            }
        }
        return Result(false, "Brak odpowiedzi z $host. Telewizor może być w głębokim standby albo w innej podsieci.")
    }

    fun wake(macText: String): Result {
        val mac = MegaLogic.parseMac(macText)
            ?: return Result(false, "Podaj MAC telewizora w formacie AA:BB:CC:DD:EE:FF.")
        val packetBytes = MegaLogic.wakeOnLanPacket(mac)
        return try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                val targets = listOf("255.255.255.255", "192.168.1.255", "192.168.0.255", "10.0.0.255")
                repeat(3) {
                    for (target in targets) {
                        try {
                            val address = InetAddress.getByName(target)
                            socket.send(DatagramPacket(packetBytes, packetBytes.size, address, 9))
                            socket.send(DatagramPacket(packetBytes, packetBytes.size, address, 7))
                        } catch (_: Exception) {
                        }
                    }
                    Thread.sleep(120)
                }
            }
            Result(true, "Wysłałem Wake-on-LAN. Jeśli TV ma włączony szybki start/WoL, powinien się obudzić.")
        } catch (e: Exception) {
            Result(false, "Nie udało się wysłać Wake-on-LAN: ${(e.message ?: "").take(80)}")
        }
    }

    private data class HttpResponse(val status: Int, val headers: Map<String, String>, val body: String)

    private fun httpRequest(method: String, url: String, body: ByteArray? = null): HttpResponse? {
        if (!url.startsWith("http://", ignoreCase = true)) return null
        val afterScheme = url.substringAfter("://")
        val hostPort = afterScheme.substringBefore('/')
        val host = hostPort.substringBefore(':')
        val port = hostPort.substringAfter(':', "80").toIntOrNull() ?: 80
        if (!MegaLogic.isPrivateIpv4(host) || port !in 1..65535) return null
        var path = "/" + afterScheme.substringAfter('/', "")
        if (path.isBlank()) path = "/"
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 2_500)
                socket.soTimeout = 3_500
                val payload = body ?: ByteArray(0)
                val head = buildString {
                    append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                    append("Host: ").append(hostPort).append("\r\n")
                    append("User-Agent: StarkHUD/1.0\r\n")
                    append("Connection: close\r\n")
                    if (method == "POST") {
                        append("Content-Length: ").append(payload.size).append("\r\n")
                        append("Content-Type: text/plain; charset=utf-8\r\n")
                    }
                    append("\r\n")
                }
                socket.getOutputStream().apply {
                    write(head.toByteArray(StandardCharsets.US_ASCII))
                    if (payload.isNotEmpty()) write(payload)
                    flush()
                }
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                val statusLine = reader.readLine() ?: return null
                val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: return null
                val headers = HashMap<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.ROOT)] =
                            line.substring(idx + 1).trim()
                    }
                }
                val responseBody = StringBuilder()
                val buf = CharArray(2_048)
                while (responseBody.length < 32_768) {
                    val read = reader.read(buf)
                    if (read <= 0) break
                    responseBody.append(buf, 0, read)
                }
                HttpResponse(status, headers, responseBody.toString())
            }
        } catch (_: Exception) {
            null
        }
    }
}
