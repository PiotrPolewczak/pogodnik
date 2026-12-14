package pl.pogodnik.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import java.io.File
import java.security.MessageDigest

/** Certyfikaty podpisu (SHA-256 hex) zainstalowanej aplikacji i pobranego archiwum — `GET_SIGNING_CERTIFICATES`. */
object ApkSignatures {
    fun installed(context: Context): Set<String> {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        return hashes(info.signingInfo?.apkContentsSigners)
    }

    fun archive(context: Context, apk: File): Set<String> {
        val info = context.packageManager.getPackageArchiveInfo(
            apk.absolutePath, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
        ) ?: return emptySet()
        // Pakiet musi być tą samą aplikacją.
        if (info.packageName != context.packageName) return emptySet()
        return hashes(info.signingInfo?.apkContentsSigners)
    }

    private fun hashes(signers: Array<Signature>?): Set<String> = signers.orEmpty().map { sig ->
        MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
    }.toSet()
}

/**
 * Instalacja przez sesję `PackageInstaller` (zad. 9.1). System pokaże potwierdzenie (STATUS_PENDING_USER_ACTION);
 * do instalacji spoza sklepu potrzebna jest zgoda „Instalowanie nieznanych aplikacji” (`REQUEST_INSTALL_PACKAGES`).
 */
object ApkInstaller {
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Kopiowanie APK do sesji i `fsync` na wątku I/O (review 🔴4 — wcześniej blokowało wątek UI). */
    suspend fun install(context: Context, apk: File) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("pogodnik.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val status = PendingIntent.getBroadcast(
                context, sessionId, Intent(context, InstallStatusReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(status.intentSender)
        }
    }
}

/** Odbiera stan sesji instalacji; przy `STATUS_PENDING_USER_ACTION` otwiera systemowe potwierdzenie. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> context.cacheDir.resolve("updates").listFiles()?.forEach { it.delete() }
            else -> {
                // Review 🟠8: błąd instalacji nie może być cichy (użytkownik jest wtedy w aplikacji — wystarczy Toast).
                val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                android.widget.Toast.makeText(
                    context, "Instalacja aktualizacji nie powiodła się" + if (reason.isNotBlank()) ": $reason" else ".",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
                context.cacheDir.resolve("updates").listFiles()?.forEach { it.delete() }
            }
        }
    }
}
