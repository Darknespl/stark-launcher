package pl.darknespl.starkhud

import java.security.MessageDigest
import java.util.Base64

// Szyfrowana kopia ustawień wysyłana na serwer Stark Control.
//
// Plaintext to Prefs.exportJson(), który już pomija sekrety z
// Prefs.EXCLUDED_BACKUP_KEYS (m.in. klucz Gemini). Tu dodatkowo czyścimy
// eksport z każdego klucza wyglądającego na sekret albo dane połączenia
// z serwerem — token urządzenia i tak trzymamy w osobnym pliku preferencji
// (ServerLink), więc nigdy nie wchodzi do eksportu, ale kopia na serwerze
// ma być bezpieczna także po przyszłych zmianach Prefs.
//
// Szyfrowanie: istniejący format kopii z hasłem (MegaLogic.encryptBackup:
// PBKDF2-HMAC-SHA256 + AES-GCM, losowa sól i IV w nagłówku). Hasło podaje
// użytkownik przy każdej wysyłce/pobraniu i nigdy nie jest zapisywane.
// Na serwer trafia tylko base64 z zaszyfrowanej kopii.
object ServerSync {

    // Klucze, które nigdy nie jadą na serwer, nawet gdyby trafiły do eksportu.
    private val SECRET_KEY_PARTS = listOf(
        "token", "password", "haslo", "hasło", "secret", "gemini", "apikey",
        "api_key", "server", "serwer", "device_id", "pairing"
    )

    fun isSecretKey(key: String): Boolean {
        if (key in Prefs.EXCLUDED_BACKUP_KEYS) return true
        val k = key.lowercase()
        return SECRET_KEY_PARTS.any { it in k }
    }

    // Usuwa sekrety z eksportu ustawień. Zwraca oczyszczony JSON; przy
    // nieparsowalnym wejściu zwraca pusty obiekt, żeby nic podejrzanego
    // nie pojechało na serwer.
    fun sanitizeExport(exportJson: String): String {
        val root = JsonMini.parseObject(exportJson) ?: return "{}"
        val clean = LinkedHashMap<String, Any?>()
        for ((k, v) in root) {
            if (!isSecretKey(k)) clean[k] = v
        }
        return JsonMini.stringify(clean)
    }

    // Czy w eksporcie jest coś, co trzeba było usunąć (do uczciwego komunikatu).
    fun removedKeys(exportJson: String): List<String> {
        val root = JsonMini.parseObject(exportJson) ?: return emptyList()
        return root.keys.filter { isSecretKey(it) }
    }

    // Szyfruje ustawienia hasłem użytkownika. Zwraca ciphertext_base64 do
    // wysłania na serwer. Hasło min. 8 znaków (wymaga tego format kopii).
    fun encryptSettings(exportJson: String, password: CharArray): String {
        val encryptedText = MegaLogic.encryptBackup(sanitizeExport(exportJson), password)
        return Base64.getEncoder().encodeToString(encryptedText.toByteArray(Charsets.UTF_8))
    }

    // Odszyfrowuje kopię z serwera i zwraca oczyszczony JSON ustawień gotowy
    // do Prefs.importJson(). Złe hasło albo uszkodzona kopia rzucają wyjątek
    // (AES-GCM wykrywa też podmianę treści).
    fun decryptSettings(ciphertextBase64: String, password: CharArray): String {
        val raw = try {
            Base64.getDecoder().decode(ciphertextBase64.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("Kopia z serwera jest uszkodzona (zły base64).", e)
        }
        val encryptedText = String(raw, Charsets.UTF_8)
        val plain = MegaLogic.decryptBackup(encryptedText, password)
        // Import też czyścimy: kopia z innego urządzenia nie może wstrzyknąć
        // sekretów ani danych parowania do lokalnych ustawień.
        return sanitizeExport(plain)
    }

    // SHA256 wysyłany razem z kopią: suma surowych bajtów po odkodowaniu
    // base64 (czyli zaszyfrowanej kopii), hex małymi literami.
    fun sha256OfCiphertext(ciphertextBase64: String): String {
        val raw = Base64.getDecoder().decode(ciphertextBase64.trim())
        return MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
    }
}
