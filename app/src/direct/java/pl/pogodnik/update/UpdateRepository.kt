package pl.pogodnik.update

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import pl.pogodnik.data.net.AppJson
import pl.pogodnik.data.net.HttpJsonClient

/** Manifest `update.json` (szablon: `ota/update.json.example`). */
@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    /** Brak pola → pusty → `RejectReason.NO_CHECKSUM` (review 🟠8), a nie błąd parsowania. */
    val sha256: String = "",
    val notes: String = "",
    /** Opcjonalnie: SHA-256 certyfikatu podpisu (hex) — dodatkowa kontrola obok porównania z zainstalowaną wersją. */
    val signingCertSha256: String? = null,
)

sealed interface UpdateCheck {
    data object NotConfigured : UpdateCheck
    data class InvalidUrl(val message: String) : UpdateCheck
    data class UpToDate(val latest: UpdateManifest) : UpdateCheck
    data class Available(val manifest: UpdateManifest) : UpdateCheck
    data class Error(val message: String) : UpdateCheck
}

enum class RejectReason(val message: String) {
    NOT_HTTPS("Adres pliku aktualizacji musi zaczynać się od https://."),
    NO_CHECKSUM("Manifest nie zawiera sumy SHA-256 — aktualizacja zablokowana."),
    DOWNLOAD_FAILED("Nie udało się pobrać pliku aktualizacji."),
    EMPTY_FILE("Pobrany plik jest pusty."),
    SHA_MISMATCH("Suma SHA-256 pobranego pliku nie zgadza się z manifestem — plik usunięty."),
    SIGNATURE_MISMATCH("Plik jest podpisany innym certyfikatem niż zainstalowana aplikacja — instalacja zablokowana."),
}

sealed interface DownloadResult {
    data class Ready(val apk: File) : DownloadResult
    data class Rejected(val reason: RejectReason) : DownloadResult
}

/** Czyste reguły bezpieczeństwa aktualizacji (zad. 9.1) — testowane jednostkowo. */
object UpdateValidation {
    /** @return komunikat błędu albo `null`, gdy adres jest poprawny (wyłącznie HTTPS). */
    fun manifestUrlError(raw: String): String? {
        val text = raw.trim()
        if (text.startsWith("http://", ignoreCase = true)) return "Adres musi używać HTTPS (http:// jest niedozwolony)."
        val url = text.toHttpUrlOrNull() ?: return "To nie jest poprawny adres URL."
        return if (url.isHttps) null else "Adres musi używać HTTPS."
    }

    fun isNewer(manifest: UpdateManifest, installedVersionCode: Int): Boolean = manifest.versionCode > installedVersionCode

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Weryfikacja pobranego APK: niepusty, SHA-256 zgodne z manifestem, certyfikaty podpisu identyczne jak zainstalowanej
     * aplikacji (i z `signingCertSha256`, jeśli podano). Certyfikaty jako hex SHA-256.
     */
    fun verify(file: File, manifest: UpdateManifest, apkCerts: Set<String>, installedCerts: Set<String>): RejectReason? = when {
        !file.exists() || file.length() == 0L -> RejectReason.EMPTY_FILE
        !sha256Hex(file).equals(manifest.sha256.trim(), ignoreCase = true) -> RejectReason.SHA_MISMATCH
        apkCerts.isEmpty() || apkCerts.map { it.lowercase() }.toSet() != installedCerts.map { it.lowercase() }.toSet() -> RejectReason.SIGNATURE_MISMATCH
        manifest.signingCertSha256 != null && manifest.signingCertSha256.lowercase() !in apkCerts.map { it.lowercase() } -> RejectReason.SIGNATURE_MISMATCH
        else -> null
    }
}

/**
 * Sprawdzanie i pobieranie aktualizacji z własnego repozytorium (GitHub) — tylko HTTPS.
 * [archiveCerts]/[installedCerts] dostarcza `PackageManager` (`GET_SIGNING_CERTIFICATES`); w testach — atrapy.
 */
class UpdateRepository(
    private val http: HttpJsonClient,
    private val downloadDir: File,
    private val installedVersionCode: Int,
    private val archiveCerts: (File) -> Set<String>,
    private val installedCerts: () -> Set<String>,
    /** Wyłącznie testy z lokalnym MockWebServerem (bez TLS). */
    private val allowInsecureForTests: Boolean = false,
) {
    suspend fun check(manifestUrl: String): UpdateCheck {
        if (manifestUrl.isBlank()) return UpdateCheck.NotConfigured
        val url = parseSecure(manifestUrl) ?: return UpdateCheck.InvalidUrl(UpdateValidation.manifestUrlError(manifestUrl) ?: "Niepoprawny adres.")
        val manifest = runCatching { AppJson.decodeFromJsonElement(UpdateManifest.serializer(), http.get(url)) }
            .getOrElse { return UpdateCheck.Error("Nie udało się pobrać informacji o aktualizacji (${it.message}).") }
        return if (UpdateValidation.isNewer(manifest, installedVersionCode)) UpdateCheck.Available(manifest) else UpdateCheck.UpToDate(manifest)
    }

    suspend fun download(manifest: UpdateManifest): DownloadResult {
        if (manifest.sha256.isBlank()) return DownloadResult.Rejected(RejectReason.NO_CHECKSUM)
        val url = parseSecure(manifest.apkUrl) ?: return DownloadResult.Rejected(RejectReason.NOT_HTTPS)
        downloadDir.mkdirs()
        val apk = File(downloadDir, "pogodnik-${manifest.versionCode}.apk")
        val finalUrl = runCatching { http.download(url, apk) }.getOrElse {
            apk.delete()
            return DownloadResult.Rejected(RejectReason.DOWNLOAD_FAILED)
        }
        if (!finalUrl.isHttps && !allowInsecureForTests) {
            apk.delete()
            return DownloadResult.Rejected(RejectReason.NOT_HTTPS)
        }
        val reason = UpdateValidation.verify(apk, manifest, runCatching { archiveCerts(apk) }.getOrDefault(emptySet()), installedCerts())
        if (reason != null) {
            apk.delete() // spec: odrzucony plik usuwamy z katalogu tymczasowego
            return DownloadResult.Rejected(reason)
        }
        return DownloadResult.Ready(apk)
    }

    private fun parseSecure(raw: String): HttpUrl? {
        val url = raw.trim().toHttpUrlOrNull() ?: return null
        return url.takeIf { it.isHttps || allowInsecureForTests }
    }
}
