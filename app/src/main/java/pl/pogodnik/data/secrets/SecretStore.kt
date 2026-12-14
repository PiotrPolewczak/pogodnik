package pl.pogodnik.data.secrets

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import pl.pogodnik.data.net.AppJson

/** Sekrety użytkownika (BYOK) — wyłącznie lokalnie, nigdy w APK, kopii zapasowej ani eksporcie ustawień. */
enum class SecretName(val storageKey: String) {
    KIE_AI_API_KEY("kie_ai_api_key"),
    OPENROUTESERVICE_API_KEY("openrouteservice_api_key"),
}

/** Szyfrowanie bloku sekretów; w aplikacji [AndroidKeystoreCipher], w testach JVM zwykły AES-GCM. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/**
 * Magazyn kluczy API: jeden plik `filesDir/secrets/keys.bin` z mapą `nazwa → wartość` zaszyfrowaną w całości
 * (AES-256-GCM, klucz w Android Keystore). Katalog `secrets/` jest poza regułami kopii zapasowej —
 * klucza Keystore i tak nie da się przenieść na inne urządzenie, więc kopia byłaby nieodszyfrowywalna.
 *
 * Plik, którego nie da się odszyfrować (np. po przywróceniu z kopii lub unieważnieniu klucza Keystore),
 * jest traktowany jak pusty i usuwany — użytkownik wpisuje klucz ponownie.
 */
class SecretStore(private val file: File, private val cipher: SecretCipher) {
    private val mutex = Mutex()

    suspend fun get(name: SecretName): String? = mutex.withLock { read()[name.storageKey] }

    suspend fun contains(name: SecretName): Boolean = get(name) != null

    /** Zapisuje sekret (przycięty); pusta wartość usuwa wpis. */
    suspend fun set(name: SecretName, value: String) = mutex.withLock {
        val trimmed = value.trim()
        val current = read()
        write(if (trimmed.isEmpty()) current - name.storageKey else current + (name.storageKey to trimmed))
    }

    suspend fun remove(name: SecretName) = mutex.withLock { write(read() - name.storageKey) }

    private suspend fun read(): Map<String, String> = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext emptyMap()
        runCatching {
            val plain = cipher.decrypt(file.readBytes())
            AppJson.decodeFromString(MAP, plain.toString(Charsets.UTF_8))
        }.getOrElse {
            file.delete()
            emptyMap()
        }
    }

    private suspend fun write(values: Map<String, String>) = withContext(Dispatchers.IO) {
        if (values.isEmpty()) {
            file.delete()
            return@withContext
        }
        file.parentFile?.mkdirs()
        val sealed = cipher.encrypt(AppJson.encodeToString(MAP, values).toByteArray(Charsets.UTF_8))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(sealed)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        val MAP = MapSerializer(String.serializer(), String.serializer())
    }
}

/** AES-256-GCM z kluczem generowanym i trzymanym w Android Keystore (nieeksportowalnym). Format: IV (12 B) + szyfrogram. */
class AndroidKeystoreCipher(private val alias: String = "pogodnik_secrets_v1") : SecretCipher {

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                alias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        require(sealed.size > IV_BYTES) { "za krótki blok" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
