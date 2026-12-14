package pl.pogodnik

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pl.pogodnik.testutil.TestApp

/** Wariant Google Play: scalony manifest bez uprawnień samoaktualizacji i dokładnych alarmów. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class DistributionPermissionsTest {
    @Test
    fun `play variant declares neither install nor exact alarm permissions`() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS)
        val permissions = requested.requestedPermissions.orEmpty().toList()
        assertFalse(permissions.toString(), "android.permission.REQUEST_INSTALL_PACKAGES" in permissions)
        assertFalse(permissions.toString(), "android.permission.SCHEDULE_EXACT_ALARM" in permissions)
        assertFalse(permissions.toString(), "android.permission.USE_EXACT_ALARM" in permissions)
        assertFalse(requested.receivers.orEmpty().any { it.name.endsWith("InstallStatusReceiver") })
        assertFalse(BuildConfig.EXACT_ALARMS_SUPPORTED)
        assertFalse("regulamin api.met.no: bez bezpośrednich połączeń z aplikacji", BuildConfig.MET_NORWAY_ENABLED)
    }
}
