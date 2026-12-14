package pl.pogodnik.distribution

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.ui.about.ChangelogCard
import pl.pogodnik.ui.home.WeatherCard

/** Wariant Google Play: aktualizacje wyłącznie przez sklep, poranny skrót tylko przez WorkManager. */
@Suppress("UNUSED_PARAMETER")
fun createDistribution(context: Context, http: HttpJsonClient): Distribution = PlayDistribution

private object PlayDistribution : Distribution {
    override val exactAlarmsSupported: Boolean = pl.pogodnik.BuildConfig.EXACT_ALARMS_SUPPORTED

    @Composable
    override fun AboutSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
        WeatherCard("Aktualizacje") {
            Text("Aktualizacje instaluje Sklep Google Play.", style = MaterialTheme.typography.bodySmall)
        }
        ChangelogCard()
    }
}
