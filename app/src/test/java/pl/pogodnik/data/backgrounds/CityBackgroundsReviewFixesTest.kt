package pl.pogodnik.data.backgrounds

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.testutil.TestApp
import pl.pogodnik.testutil.TestServer
import pl.pogodnik.widget.WidgetBackgroundBinder

/** Poprawki z review zad. 4.1–5.3 (Claude, 2026-11-29). */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CityBackgroundsReviewFixesTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("city-bg-fixes").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun `resumed kie ai task is awaited without paying for a new one`() = runTest {
        TestServer().use { server ->
            val imgUrl = server.baseUrl.newBuilder().addPathSegment("img.png").build().toString()
            server.body("/jobs/createTask", """{"code":200,"data":{"taskId":"job-new"}}""")
            server.body(
                "/jobs/recordInfo",
                """{"code":200,"data":{"state":"success","resultJson":"{\"resultUrls\":[\"$imgUrl\"]}"}}""",
            )
            server.body("/img.png", "PNG")
            val client = KieAiClient(server.httpClient(), baseUrl = server.baseUrl, allowInsecureForTests = true, sleep = {})

            val resumed = client.generateImage("k", "p", File(tempDir, "a.png"), resumeTaskId = "job-old")
            assertEquals("job-old", resumed.taskId)
            assertTrue(server.requestsTo("/jobs/createTask").isEmpty())

            var created: String? = null
            val fresh = client.generateImage("k", "p", File(tempDir, "b.png"), onTaskCreated = { created = it })
            assertEquals("job-new", fresh.taskId)
            assertEquals("job-new", created)
        }
    }

    @Test
    fun `unknown resumed task falls back to a new task`() = runTest {
        TestServer().use { server ->
            val imgUrl = server.baseUrl.newBuilder().addPathSegment("img.png").build().toString()
            server.body("/jobs/createTask", """{"code":200,"data":{"taskId":"job-new"}}""")
            var polls = 0
            server.routes["/jobs/recordInfo"] = {
                // Pierwsze odpytanie dotyczy wznawianego zadania, którego kie.ai już nie zna.
                if (polls++ == 0) {
                    MockResponse().setBody("""{"code":200,"data":{"state":"fail","failMsg":"not found"}}""")
                } else {
                    MockResponse().setBody(
                        """{"code":200,"data":{"state":"success","resultJson":"{\"resultUrls\":[\"$imgUrl\"]}"}}""",
                    )
                }
            }
            server.body("/img.png", "PNG")
            val client = KieAiClient(server.httpClient(), baseUrl = server.baseUrl, allowInsecureForTests = true, sleep = {})
            val result = client.generateImage("k", "p", File(tempDir, "c.png"), resumeTaskId = "job-gone")
            assertEquals("job-new", result.taskId)
        }
    }

    @Test
    fun `decode limits cap pixel count for extreme images`() {
        assertFalse(CityImageCrop.isAcceptable(20_000, 20_000))
        assertTrue(CityImageCrop.isAcceptable(1080, 1920))
        // Bardzo szeroki, niski obraz: samo kryterium wysokości dałoby próbkowanie 1.
        val sample = CityImageCrop.sampleSize(1200, sourceWidth = 30_000)
        assertTrue((30_000L / sample) * (1200L / sample) <= CityImageCrop.MAX_DECODED_PIXELS)
    }

    @Test
    fun `import re-encodes images and replaces the previous set`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store"))
        val archive = CityBackgroundArchive(store)
        val stale = store.fileFor("lodz", "photo", BackgroundScene(WeatherIconCategory.SNOW, true))
        stale.parentFile!!.mkdirs()
        stale.writeBytes(webp(90, 160))

        val zip = zipOf("bg_clear_day.webp" to webp(900, 2000))
        val result = archive.importZip("lodz", "Łódź", "photo", ByteArrayInputStream(zip))
        assertEquals(CityBackgroundImportResult.Imported(scenesCount = 1, generatedWideCount = 1), result)

        assertFalse("scena spoza paczki usunięta", stale.exists())
        val portrait = store.fileFor("lodz", "photo", BackgroundScene.SAMPLE)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(portrait.absolutePath, bounds)
        assertEquals("przekodowany do wys. 1440 px", 1440, bounds.outHeight)
        assertTrue(store.fileFor("lodz", "photo", BackgroundScene.SAMPLE, wide = true).isFile)
    }

    @Test
    fun `import rejects files that are not decodable images`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store-bad"))
        val result = CityBackgroundArchive(store).importZip(
            "lodz", "Łódź", "photo", ByteArrayInputStream(zipOf("bg_clear_day.webp" to ByteArray(64) { 3 })),
        )
        assertTrue(result is CityBackgroundImportResult.Rejected)
        assertTrue(store.listSaved().isEmpty())
    }

    @Test
    fun `deleteScene removes both files, the pending task and the manifest entry`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store-del"))
        val scene = BackgroundScene.SAMPLE
        val other = BackgroundScene(WeatherIconCategory.SNOW, true)
        listOf(scene, other).forEach { s ->
            store.fileFor("lodz", "photo", s).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
            store.fileFor("lodz", "photo", s, wide = true).writeBytes(byteArrayOf(1))
            store.recordScene("lodz", "Łódź", "photo", CityBackgroundPack.BASIC_6, s, CitySceneMeta(model = "z-image"))
        }
        val task = pendingTask(store, scene).apply { writeText("z-image|job-old") }

        store.deleteScene("lodz", "photo", scene)
        assertFalse(store.fileFor("lodz", "photo", scene).exists())
        assertFalse(store.fileFor("lodz", "photo", scene, wide = true).exists())
        assertFalse("zapis zadania do wznowienia usunięty", task.exists())
        assertEquals(setOf(other.key), store.readManifest("lodz", "photo")!!.scenes.keys)
    }

    @Test
    fun `deleting the last scene removes the whole set from the saved list`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store-last"))
        val scene = BackgroundScene.SAMPLE
        store.fileFor("lodz", "photo", scene).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
        store.recordScene("lodz", "Łódź", "photo", CityBackgroundPack.BASIC_6, scene, CitySceneMeta(model = "z-image"))

        store.deleteScene("lodz", "photo", scene)
        assertTrue(store.listSaved().isEmpty())
        assertFalse(store.dirFor("lodz", "photo").exists())
    }

    @Test
    fun `import drops pending kie ai tasks of the replaced set`() = runTest {
        val store = CityBackgroundStore(File(tempDir, "store-imp-task"))
        val task = pendingTask(store, BackgroundScene.SAMPLE).apply { parentFile!!.mkdirs(); writeText("z-image|job-old") }
        val result = CityBackgroundArchive(store).importZip(
            "lodz", "Łódź", "photo", ByteArrayInputStream(zipOf("bg_clear_day.webp" to webp(900, 1600))),
        )
        assertTrue(result is CityBackgroundImportResult.Imported)
        assertFalse(task.exists())
    }

    private fun pendingTask(store: CityBackgroundStore, scene: BackgroundScene): File {
        val portrait = store.fileFor("lodz", "photo", scene)
        return File(portrait.parentFile, portrait.name + CityBackgroundStore.PENDING_TASK_SUFFIX)
    }

    @Test
    fun `widget file provider uri changes when the file is replaced`() {
        val file = File(tempDir, "bg_clear_day_w.webp")
        file.writeBytes(byteArrayOf(1))
        val base = android.net.Uri.parse("content://pl.pogodnik.fileprovider/city_backgrounds/lodz/photo/bg_clear_day_w.webp")
        file.setLastModified(1_000_000L)
        val first = WidgetBackgroundBinder.withVersion(base, file)
        file.setLastModified(2_000_000L)
        val second = WidgetBackgroundBinder.withVersion(base, file)
        assertNotNull(first)
        assertEquals("1000000", first.getQueryParameter("v"))
        assertTrue(first != second)
        assertEquals(first.path, second.path)
    }

    private fun webp(w: Int, h: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.rgb(40, 90, 160))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, out)
        bmp.recycle()
        return out.toByteArray()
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
