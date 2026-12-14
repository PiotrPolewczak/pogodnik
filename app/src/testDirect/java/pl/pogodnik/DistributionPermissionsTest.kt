package pl.pogodnik

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pl.pogodnik.testutil.TestApp

/** Wariant Direct: aktualizacje OTA i opcjonalny dokładny alarm pozostają dostępne. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class DistributionPermissionsTest {
    @Test
    fun `direct variant keeps install and exact alarm permissions`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val info = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS)
        val permissions = info.requestedPermissions.orEmpty().toList()
        assertTrue(permissions.toString(), "android.permission.REQUEST_INSTALL_PACKAGES" in permissions)
        assertTrue(permissions.toString(), "android.permission.SCHEDULE_EXACT_ALARM" in permissions)
        assertTrue(info.receivers.orEmpty().any { it.name.endsWith("InstallStatusReceiver") })
        assertTrue(BuildConfig.EXACT_ALARMS_SUPPORTED)
        assertTrue(BuildConfig.MET_NORWAY_ENABLED)
    }
}
