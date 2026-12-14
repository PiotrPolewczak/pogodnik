package pl.pogodnik.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pl.pogodnik.update.Changelog
import pl.pogodnik.update.ChangelogEntry

/** Historia zmian z `assets/changelog.json`, opcjonalnie z notatkami nadchodzącej wersji (`direct`). */
@Composable
fun ChangelogCard(upcomingVersion: String? = null, upcomingNotes: String = "") {
    val context = LocalContext.current
    val changelog: List<ChangelogEntry> = remember {
        runCatching { Changelog.parse(context.assets.open("changelog.json").bufferedReader().readText()) }.getOrDefault(emptyList())
    }
    pl.pogodnik.ui.home.WeatherCard("Historia zmian") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            upcomingVersion?.let { v ->
                Text("$v (nadchodząca)", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                if (upcomingNotes.isNotBlank()) Text(upcomingNotes, style = MaterialTheme.typography.bodySmall)
            }
            changelog.forEach { e ->
                Text("${e.versionName} · ${e.date}", fontWeight = FontWeight.SemiBold)
                e.changes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
