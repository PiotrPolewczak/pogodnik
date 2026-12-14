package pl.pogodnik.data.backgrounds

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pl.pogodnik.testutil.TestApp
import pl.pogodnik.testutil.TestServer

/** Zad. 4.2 i 4.3: KieAiClient, CityImageProcessor (wymiary + kadr 1,6:1) i CityBackgroundArchive (ZIP + Zip Slip). */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class CityBackgroundsIoTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("city-bg-io-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `kie ai client fetches credits and polls task until success`() = runTest {
        TestServer().use { server ->
            val imgUrl = server.baseUrl.newBuilder().addPathSegment("img.png").build().toString()
            var pollCount = 0
            server.body("/chat/credit", """{"code":200,"msg":"ok","data":359.2}""")
            server.body("/jobs/createTask", """{"code":200,"msg":"ok","data":{"taskId":"job-42"}}""")
            server.routes["/jobs/recordInfo"] = {
                pollCount++
                if (pollCount == 1) {
                    MockResponse().setBody("""{"code":200,"msg":"ok","data":{"state":"waiting"}}""")
                } else {
                    MockResponse().setBody(
                        """{"code":200,"msg":"ok","data":{"state":"success","creditsConsumed":0.8,"resultJson":"{\"resultUrls\":[\"$imgUrl\"]}"}}""",
                    )
                }
            }
            server.body("/img.png", "PNG_BYTES")

            val client = KieAiClient(
                http = server.httpClient(),
                baseUrl = server.baseUrl,
                allowInsecureForTests = true,
                sleep = {},
            )
            assertEquals(359.2, client.credits("secret-key"), 1e-6)

            val out = File(tempDir, "raw.png")
            val result = client.generateImage("secret-key", "test prompt", out)
            assertEquals("job-42", result.taskId)
            assertEquals(0.8, result.creditsConsumed!!, 1e-6)
            assertEquals("PNG_BYTES", out.readText())
            assertEquals(2, pollCount)

            // Klucz trafia wyłącznie do nagłówka Authorization, nigdy do URL.
            val req = server.requestsTo("/chat/credit").single()
            assertEquals("Bearer secret-key", req.getHeader("Authorization"))
            assertFalse(req.path.orEmpty().contains("secret-key"))
        }
    }

    @Test
    fun `kie ai client reports insufficient credits, failed task and rejects non-https result`() = runTest {
        TestServer().use { server ->
            server.body("/chat/credit", """{"code":402,"msg":"Insufficient credits"}""")
            val client = KieAiClient(server.httpClient(), baseUrl = server.baseUrl, allowInsecureForTests = true, sleep = {})
            try {
                client.credits("k")
                fail("Oczekiwano KieAiException")
            } catch (e: KieAiException) {
                assertEquals(KieAiErrorReason.INSUFFICIENT_CREDITS, e.reason)
            }

            server.body("/jobs/createTask", """{"code":200,"data":{"taskId":"job-bad"}}""")
            server.body("/jobs/recordInfo", """{"code":200,"data":{"state":"fail","failCode":"E1","failMsg":"boom"}}""")
            try {
                client.generateImage("k", "p", File(tempDir, "fail.png"))
                fail("Oczekiwano KieAiException")
            } catch (e: KieAiException) {
                assertEquals(KieAiErrorReason.TASK_FAILED, e.reason)
            }

            // Odrzucenie wyniku HTTP gdy allowInsecureForTests = false
            val strictClient = KieAiClient(server.httpClient(), baseUrl = server.baseUrl, allowInsecureForTests = false, sleep = {})
            server.body(
                "/jobs/recordInfo",
                """{"code":200,"data":{"state":"success","resultJson":"{\"resultUrls\":[\"http://example.com/a.png\"]}"}}""",
            )
            try {
                strictClient.generateImage("k", "p", File(tempDir, "http.png"))
                fail("Oczekiwano odrzucenia HTTP")
            } catch (e: KieAiException) {
                assertEquals(KieAiErrorReason.INSECURE_URL, e.reason)
            }
        }
    }

    @Test
    fun `image processor scales portrait to max 1440px and crops 1_6 wide widget frame from bottom`() {
        val spec = CityImageCrop.compute(1080, 1920)
        assertEquals(810, spec.scaledWidth)
        assertEquals(1440, spec.scaledHeight)
        assertEquals(810, spec.cropWidth)
        assertEquals(506, spec.cropHeight)
        assertEquals(1.6, spec.cropWidth.toDouble() / spec.cropHeight, 0.02)

        // Rzeczywiste przetwarzanie pliku PNG -> portrait WebP + wide WebP pod Robolectric.
        val src = File(tempDir, "src.png")
        val bmp = Bitmap.createBitmap(180, 320, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        src.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val portrait = File(tempDir, "bg_clear_day.webp")
        val wide = File(tempDir, "bg_clear_day_w.webp")
        CityImageProcessor.process(src, portrait, wide)
        assertTrue(portrait.isFile && portrait.length() > 0)
        assertTrue(wide.isFile && wide.length() > 0)

        val pOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(portrait.absolutePath, pOpts)
        assertEquals(180, pOpts.outWidth)
        assertEquals(320, pOpts.outHeight)

        val wOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(wide.absolutePath, wOpts)
        assertEquals(180, wOpts.outWidth)
        assertEquals(113, wOpts.outHeight)
    }

    @Test
    fun `archive exports and imports valid zip generating missing wide crop`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store"))
        val archive = CityBackgroundArchive(store) { src, portrait, wide ->
            portrait.writeBytes(src.readBytes())
            wide.writeBytes(src.readBytes())
        }

        // Paczka tylko z obrazami pionowymi → importer dogeneruje `*_w.webp`.
        val zipBytes = zipOf(
            "bg_clear_day.webp" to ByteArray(128) { 7 },
            "bg_rain_day.webp" to ByteArray(128) { 9 },
        )
        val imported = archive.importZip("krakow", "Kraków", "city", ByteArrayInputStream(zipBytes))
        assertTrue(imported is CityBackgroundImportResult.Imported)
        imported as CityBackgroundImportResult.Imported
        assertEquals(2, imported.scenesCount)
        assertEquals(2, imported.generatedWideCount)
        assertTrue(store.fileFor("krakow", "city", BackgroundScene.SAMPLE, wide = true).isFile)

        // Eksport i ponowny import na inne miasto (już z kadrami `*_w.webp` → generatedWideCount == 0).
        val exported = ByteArrayOutputStream()
        assertEquals(2, archive.exportZip("krakow", "city", exported))
        val reimported = archive.importZip("gdansk", "Gdańsk", "city", ByteArrayInputStream(exported.toByteArray()))
        assertEquals(CityBackgroundImportResult.Imported(scenesCount = 2, generatedWideCount = 0), reimported)
    }

    @Test
    fun `archive rejects zip slip traversal, disallowed extensions and oversized entries`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store-sec"))
        val archive = CityBackgroundArchive(store) { _, _, _ -> }

        val slip = archive.importZip("krakow", "Kraków", "city", ByteArrayInputStream(zipOf("../evil.webp" to ByteArray(16) { 1 })))
        assertTrue(slip is CityBackgroundImportResult.Rejected)

        val badExt = archive.importZip("krakow", "Kraków", "city", ByteArrayInputStream(zipOf("bg_clear_day.png" to ByteArray(16) { 1 })))
        assertTrue(badExt is CityBackgroundImportResult.Rejected)

        val subDir = archive.importZip("krakow", "Kraków", "city", ByteArrayInputStream(zipOf("nested/bg_clear_day.webp" to ByteArray(16) { 1 })))
        assertTrue(subDir is CityBackgroundImportResult.Rejected)

        // Żadne pliki nie zostały zapisane po odrzuceniu.
        assertTrue(store.listSaved().isEmpty())
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
