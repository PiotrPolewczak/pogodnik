package pl.pogodnik.notify

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.domain.fake.FakeCityRepository
import pl.pogodnik.domain.fake.FakeNotificationPublisher
import pl.pogodnik.domain.fake.FakeSettingsRepository
import pl.pogodnik.domain.fake.FakeWeatherRepository
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.testutil.SampleData

class LockScreenCardTest {

    @Test
    fun `card is a silent public status notification with current weather, hours and IMGW warning`() {
        val n = LockScreenCardBuilder.build(SampleData.snapshot, SampleData.nowMillis)
        assertEquals(NotificationChannelId.LOCK_SCREEN_CARD, n.channel)
        assertTrue(n.publicVisibility && n.silent && n.onlyAlertOnce && n.ongoing)
        assertTrue(n.title, n.title.startsWith("Kraków · ") && n.title.contains("°C"))
        assertTrue(n.body, n.body.contains("Oblodzenie"))
        val expanded = n.expandedBody!!
        assertTrue(expanded, expanded.contains("Teraz") && expanded.contains("19:00"))
        assertTrue(expanded, expanded.contains("Jutro"))
        assertTrue(expanded, expanded.contains("Aktualizacja"))
        assertEquals(SampleData.snapshot.fetchedAtEpochMillis, n.whenEpochMillis)
    }

    private fun notifier(enabled: Boolean, withSnapshot: Boolean = true, publisher: FakeNotificationPublisher = FakeNotificationPublisher()) =
        publisher to LockScreenCardNotifier(
            settings = FakeSettingsRepository(AppSettings(lockScreenCardEnabled = enabled)),
            cities = FakeCityRepository(listOf(SampleData.krakow)),
            weather = FakeWeatherRepository(if (withSnapshot) mapOf(SampleData.krakow.id to SampleData.snapshot) else emptyMap()),
            publisher = publisher,
            now = { SampleData.nowMillis },
        )

    @Test
    fun `enabled card is published and republished on every sync`() = runTest {
        val (publisher, n) = notifier(enabled = true)
        assertTrue(n.sync())
        assertTrue(n.sync()) // np. po odsunięciu gestem — kolejny cykl odświeżania publikuje ponownie
        assertEquals(2, publisher.published.size)
        assertTrue(publisher.published.all { it.id == LockScreenCardBuilder.NOTIFICATION_ID })
    }

    @Test
    fun `disabled card, missing data or missing permission never leaves a notification`() = runTest {
        val (off, n1) = notifier(enabled = false)
        assertFalse(n1.sync())
        assertEquals(listOf(LockScreenCardBuilder.NOTIFICATION_ID), off.cancelledIds)

        val (noData, n2) = notifier(enabled = true, withSnapshot = false)
        assertFalse(n2.sync())
        assertTrue(noData.published.isEmpty())

        val (denied, n3) = notifier(enabled = true, publisher = FakeNotificationPublisher(permissionGranted = false))
        assertFalse(n3.sync())
        assertTrue(denied.published.isEmpty())
    }
}
