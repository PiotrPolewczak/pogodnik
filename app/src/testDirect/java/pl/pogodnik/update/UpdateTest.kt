package pl.pogodnik.update

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.testutil.TestServer

class UpdateTest {

    private val dir: File = Files.createTempDirectory("pf-update").toFile()
    private val apkBytes = ByteArray(4096) { (it % 251).toByte() }
    private val apkSha = java.security.MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
    private val cert = "ab".repeat(32)

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `only https manifest addresses are accepted`() {
        assertNotNull(UpdateValidation.manifestUrlError("http://example.com/update.json"))
        assertNotNull(UpdateValidation.manifestUrlError("nie-url"))
        assertNull(UpdateValidation.manifestUrlError("https://raw.githubusercontent.com/u/r/main/update.json"))
        val m = UpdateManifest(2, "0.2.0", "https://x/a.apk", apkSha)
        assertTrue(UpdateValidation.isNewer(m, installedVersionCode = 1))
        assertFalse(UpdateValidation.isNewer(m, installedVersionCode = 2))
    }

    @Test
    fun `http manifest url is rejected without any request`() = runTest {
        TestServer().use { server ->
            val repo = UpdateRepository(server.httpClient(), dir, 1, { setOf(cert) }, { setOf(cert) })
            val result = repo.check("http://example.com/update.json")
            assertTrue(result is UpdateCheck.InvalidUrl)
            assertTrue(server.requests.isEmpty())
            assertEquals(UpdateCheck.NotConfigured, repo.check(""))
        }
    }

    private fun server(): TestServer = TestServer().apply {
        routes["/app.apk"] = { MockResponse().setResponseCode(200).setBody(Buffer().write(apkBytes)) }
    }

    private fun manifest(server: TestServer, sha: String = apkSha, version: Int = 2) =
        """{"versionCode":$version,"versionName":"0.$version.0","apkUrl":"${server.baseUrl}app.apk","sha256":"$sha","notes":"Nowości"}"""

    @Test
    fun `newer version is found, downloaded and verified`() = runTest {
        server().use { server ->
            server.body("/update.json", manifest(server))
            val repo = UpdateRepository(server.httpClient(), dir, 1, { setOf(cert) }, { setOf(cert) }, allowInsecureForTests = true)
            val available = repo.check("${server.baseUrl}update.json") as UpdateCheck.Available
            assertEquals("Nowości", available.manifest.notes)
            val ready = repo.download(available.manifest) as DownloadResult.Ready
            assertEquals(apkSha, UpdateValidation.sha256Hex(ready.apk))

            server.body("/update.json", manifest(server, version = 1))
            assertTrue(repo.check("${server.baseUrl}update.json") is UpdateCheck.UpToDate)
        }
    }

    @Test
    fun `wrong checksum, foreign signature, empty file and http apk are rejected and the file is deleted`() = runTest {
        server().use { server ->
            val ok = UpdateRepository(server.httpClient(), dir, 1, { setOf(cert) }, { setOf(cert) }, allowInsecureForTests = true)
            val badSha = UpdateManifest(2, "0.2.0", "${server.baseUrl}app.apk", "00".repeat(32))
            assertEquals(DownloadResult.Rejected(RejectReason.SHA_MISMATCH), ok.download(badSha))
            assertTrue(dir.listFiles().orEmpty().isEmpty())

            val foreign = UpdateRepository(server.httpClient(), dir, 1, { setOf("cd".repeat(32)) }, { setOf(cert) }, allowInsecureForTests = true)
            assertEquals(
                DownloadResult.Rejected(RejectReason.SIGNATURE_MISMATCH),
                foreign.download(UpdateManifest(2, "0.2.0", "${server.baseUrl}app.apk", apkSha)),
            )
            assertTrue(dir.listFiles().orEmpty().isEmpty())

            server.routes["/empty.apk"] = { MockResponse().setResponseCode(200).setBody("") }
            assertEquals(
                DownloadResult.Rejected(RejectReason.EMPTY_FILE),
                ok.download(UpdateManifest(2, "0.2.0", "${server.baseUrl}empty.apk", apkSha)),
            )

            val strict = UpdateRepository(server.httpClient(), dir, 1, { setOf(cert) }, { setOf(cert) })
            assertEquals(
                DownloadResult.Rejected(RejectReason.NOT_HTTPS),
                strict.download(UpdateManifest(2, "0.2.0", "${server.baseUrl}app.apk", apkSha)),
            )
            assertEquals(DownloadResult.Rejected(RejectReason.NO_CHECKSUM), ok.download(UpdateManifest(2, "0.2.0", "https://x/a.apk", "")))
            // Manifest z certyfikatem innym niż w pliku też blokuje instalację.
            assertEquals(
                DownloadResult.Rejected(RejectReason.SIGNATURE_MISMATCH),
                ok.download(UpdateManifest(2, "0.2.0", "${server.baseUrl}app.apk", apkSha, signingCertSha256 = "ef".repeat(32))),
            )
        }
    }

    @Test
    fun `manifest without sha256 is rejected as NO_CHECKSUM instead of failing to parse (review 8)`() = runTest {
        TestServer().use { server ->
            server.body("/update.json", """{"versionCode":5,"versionName":"0.5.0","apkUrl":"https://x/a.apk"}""")
            val repo = UpdateRepository(server.httpClient(), dir, 1, { setOf(cert) }, { setOf(cert) }, allowInsecureForTests = true)
            val available = repo.check("${server.baseUrl}update.json") as UpdateCheck.Available
            assertEquals(DownloadResult.Rejected(RejectReason.NO_CHECKSUM), repo.download(available.manifest))
        }
    }
}
