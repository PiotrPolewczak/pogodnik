package pl.pogodnik.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import pl.pogodnik.data.net.AppJson

/** Wbudowana historia zmian `assets/changelog.json`. */
@Serializable
data class ChangelogEntry(val versionCode: Int, val versionName: String, val date: String, val changes: List<String>)

object Changelog {
    fun parse(json: String): List<ChangelogEntry> {
        val root: JsonElement = AppJson.parseToJsonElement(json)
        return root.jsonArray.map { AppJson.decodeFromJsonElement(ChangelogEntry.serializer(), it) }.sortedByDescending { it.versionCode }
    }
}
