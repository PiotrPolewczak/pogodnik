package pl.pogodnik.update

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogTest {
    @Test
    fun `bundled changelog is valid and newest first`() {
        val json = File("src/main/assets/changelog.json").readText()
        val entries = Changelog.parse(json)
        assertTrue(entries.isNotEmpty())
        assertTrue(entries.zipWithNext().all { (a, b) -> a.versionCode > b.versionCode })
        assertTrue(entries.all { it.changes.isNotEmpty() })
    }
}
