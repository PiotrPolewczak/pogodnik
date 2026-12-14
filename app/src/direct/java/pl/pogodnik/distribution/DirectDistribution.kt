package pl.pogodnik.distribution

import android.content.Context
import androidx.compose.runtime.Composable
import java.io.File
import pl.pogodnik.BuildConfig
import pl.pogodnik.data.net.HttpJsonClient
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.ui.about.UpdateSection
import pl.pogodnik.update.ApkSignatures
import pl.pogodnik.update.UpdateRepository

/** Wariant Direct (GitHub Releases / sideload): aktualizacje OTA i opcjonalny dokładny alarm. */
fun createDistribution(context: Context, http: HttpJsonClient): Distribution {
    val appContext = context.applicationContext
    return DirectDistribution(
        UpdateRepository(
            http = http,
            downloadDir = File(appContext.cacheDir, "updates"),
            installedVersionCode = BuildConfig.VERSION_CODE,
            archiveCerts = { ApkSignatures.archive(appContext, it) },
            installedCerts = { ApkSignatures.installed(appContext) },
        ),
    )
}

private class DirectDistribution(private val updates: UpdateRepository) : Distribution {
    override val exactAlarmsSupported: Boolean = BuildConfig.EXACT_ALARMS_SUPPORTED

    @Composable
    override fun AboutSection(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
        UpdateSection(settings, onUpdate, updates)
    }
}
