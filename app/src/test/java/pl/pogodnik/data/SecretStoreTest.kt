package pl.pogodnik.data

import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.data.secrets.SecretCipher
import pl.pogodnik.data.secrets.SecretName
import pl.pogodnik.data.secrets.SecretStore

/** Magazyn kluczy API (change `public-release-and-city-backgrounds`, zad. 1.3). Android Keystore zastąpiony zwykłym AES-GCM. */
class SecretStoreTest {

    private companion object {
        /** Jawnie SunJCE: testy Robolectric w tej samej JVM rejestrują Conscrypt, którego JCE nie umie zweryfikować. */
        const val JCE = "SunJCE"
    }

    private class TestCipher(private val key: SecretKey = KeyGenerator.getInstance("AES", JCE).apply { init(256) }.generateKey()) : SecretCipher {
        override fun encrypt(plain: ByteArray): ByteArray {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding", JCE).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
            return iv + c.doFinal(plain)
        }
        override fun decrypt(sealed: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding", JCE).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12)) }
            return c.doFinal(sealed, 12, sealed.size - 12)
        }
    }

    private val dir: File = Files.createTempDirectory("pf-secrets").toFile()
    private val file = File(dir, "secrets/keys.bin")

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `keys are saved encrypted, read back, overwritten and removed`() = runTest {
        val cipher = TestCipher()
        val store = SecretStore(file, cipher)
        assertNull(store.get(SecretName.KIE_AI_API_KEY))

        store.set(SecretName.KIE_AI_API_KEY, "  kie-secret-123  ")
        store.set(SecretName.OPENROUTESERVICE_API_KEY, "ors-456")
        assertEquals("kie-secret-123", store.get(SecretName.KIE_AI_API_KEY))
        assertFalse("plik nie zawiera jawnego klucza", file.readBytes().toString(Charsets.ISO_8859_1).contains("kie-secret"))

        // Nowa instancja (restart aplikacji) z tym samym kluczem szyfrującym.
        val reopened = SecretStore(file, cipher)
        assertEquals("ors-456", reopened.get(SecretName.OPENROUTESERVICE_API_KEY))
        reopened.set(SecretName.KIE_AI_API_KEY, "kie-new")
        assertEquals("kie-new", reopened.get(SecretName.KIE_AI_API_KEY))

        reopened.remove(SecretName.KIE_AI_API_KEY)
        assertFalse(reopened.contains(SecretName.KIE_AI_API_KEY))
        assertTrue(reopened.contains(SecretName.OPENROUTESERVICE_API_KEY))
        reopened.set(SecretName.OPENROUTESERVICE_API_KEY, " ")
        assertFalse("ostatni sekret usunięty → plik usunięty", file.exists())
    }

    @Test
    fun `file that cannot be decrypted is treated as empty and deleted`() = runTest {
        SecretStore(file, TestCipher()).set(SecretName.KIE_AI_API_KEY, "x")
        val otherDevice = SecretStore(file, TestCipher()) // inny klucz Keystore, np. po przywróceniu kopii
        assertNull(otherDevice.get(SecretName.KIE_AI_API_KEY))
        assertFalse(file.exists())
        otherDevice.set(SecretName.KIE_AI_API_KEY, "y")
        assertEquals("y", otherDevice.get(SecretName.KIE_AI_API_KEY))
    }

    @Test
    fun `backup rules never include secrets or city backgrounds`() {
        listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml").forEach { path ->
            val xml = File(path).readText()
            val includes = Regex("""<include[^>]*path="([^"]*)"""").findAll(xml).map { it.groupValues[1] }.toList()
            assertTrue(path, includes.isNotEmpty() && includes.none { it.startsWith("secrets") || it.startsWith("city-backgrounds") || it == "." || it.isEmpty() })
        }
    }
}
