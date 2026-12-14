package pl.pogodnik.notify

import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.pogodnik.domain.fake.FakeNotificationPublisher
import pl.pogodnik.domain.fake.FakeSettingsRepository
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.domain.model.HourlyForecast
import pl.pogodnik.domain.model.ImgwWarning
import pl.pogodnik.domain.model.WarningSeverity
import pl.pogodnik.domain.model.WmoWeatherCode
import pl.pogodnik.domain.notify.NotificationChannelId
import pl.pogodnik.testutil.SampleData

class AlertRulesTest {

    /** 25.11.2026 12:00 czasu polskiego. */
    private val noon = Instant.parse("2026-11-25T11:00:00Z").epochSecond
    private val all = AppSettings(
        rainAlertEnabled = true, stormAlertEnabled = true, iceAlertEnabled = true, imgwWarningAlertEnabled = true,
        quietHoursEnabled = true, quietHoursStartHour = 22, quietHoursEndHour = 7,
    )

    /** Godziny od [from]; [f] modyfikuje godzinę o przesunięciu (w h) względem południa. */
    private fun hours(from: Long = noon - 6 * 3600, count: Int = 30, f: (Int, HourlyForecast) -> HourlyForecast = { _, h -> h }) =
        (0 until count).map { i ->
            val t = from + i * 3600L
            f(((t - noon) / 3600).toInt(), HourlyForecast(epochSeconds = t, temperatureC = 5.0, soilTemperature0cmC = 3.0))
        }

    private fun snapshot(hourly: List<HourlyForecast>, warnings: List<ImgwWarning> = emptyList()) =
        SampleData.snapshot.copy(hourly = hourly, warnings = warnings)

    private fun eval(
        hourly: List<HourlyForecast>,
        now: Long = noon,
        settings: AppSettings = all,
        state: AlertState = AlertState(),
        warnings: List<ImgwWarning> = emptyList(),
    ) = AlertRules.evaluate(snapshot(hourly, warnings), "Łódź", settings, now, state)

    @Test
    fun `storm WMO 95-99 within 6 h triggers once per episode`() {
        val h = hours { o, x -> if (o in 3..5) x.copy(weatherCode = WmoWeatherCode(95)) else x }
        val events = eval(h)
        val storm = events.single { it.type == AlertType.STORM }
        assertTrue(storm.body, storm.body.startsWith("Od ok. 15:00"))
        val (sent, state) = AlertRules.decide(events, all, noon * 1000, AlertState(), emptySet())
        assertEquals(1, sent.size)
        // Godzinę później ten sam epizod — bez duplikatu.
        val again = AlertRules.decide(eval(h, now = noon + 3600, state = state), all, (noon + 3600) * 1000, state, emptySet())
        assertTrue(again.first.isEmpty())
    }

    @Test
    fun `ongoing rain keeps the same episode key, CAPE alone also means storm`() {
        val h = hours { o, x -> if (o in -2..4) x.copy(precipitationMm = 1.5, capeJKg = if (o == 2) 1200.0 else null) else x }
        val first = eval(h).single { it.type == AlertType.RAIN }
        val later = eval(h, now = noon + 2 * 3600).single { it.type == AlertType.RAIN }
        assertEquals(first.dedupKey, later.dedupKey)
        assertTrue(first.body, first.body.startsWith("Już teraz"))
        assertTrue(eval(h).single { it.type == AlertType.STORM }.body.contains("CAPE 1200"))
    }

    @Test
    fun `rain is held back in quiet hours and delivered afterwards, IMGW level 3 bypasses`() {
        val night = Instant.parse("2026-11-25T22:00:00Z").epochSecond // 23:00 lokalnie
        val h = hours(from = night - 3 * 3600, count = 20) { _, x -> x.copy(precipitationMm = 2.0) }
        val w3 = ImgwWarning("w3", "Silny wiatr", WarningSeverity.LEVEL_3, "", night - 3600, night + 10 * 3600)
        val events = AlertRules.evaluate(snapshot(h, listOf(w3)), "Łódź", all, night, AlertState())
        val (sent, state) = AlertRules.decide(events, all, night * 1000, AlertState(), setOf("w3"))
        assertEquals(listOf(AlertType.IMGW), sent.map { it.type })
        assertTrue(state.sent.keys.none { it.startsWith("rain") })
        // 7:30 rano: ciche godziny minęły, ten sam deszcz zostaje wysłany.
        val morning = night + 8 * 3600 + 1800
        val later = AlertRules.evaluate(snapshot(h), "Łódź", all, morning, state)
        val (sent2, _) = AlertRules.decide(later, all, morning * 1000, state, emptySet())
        assertEquals(listOf(AlertType.RAIN), sent2.map { it.type })
    }

    @Test
    fun `black ice conditions a, b and c`() {
        val a = hours { o, x -> if (o == 4) x.copy(weatherCode = WmoWeatherCode(66)) else x }
        assertTrue(eval(a).single { it.type == AlertType.ICE }.body.contains("marznący opad"))

        val b = hours { o, x -> if (o == 5) x.copy(precipitationMm = 0.3, temperatureC = 0.5, soilTemperature0cmC = -1.0) else x }
        assertTrue(eval(b).single { it.type == AlertType.ICE }.body.contains("zamarzniętym gruncie"))

        val c = hours { o, x ->
            when (o) {
                2 -> x.copy(precipitationMm = 1.0, temperatureC = 2.0)
                6 -> x.copy(temperatureC = -1.0)
                else -> x
            }
        }
        assertTrue(eval(c).single { it.type == AlertType.ICE }.body.contains("po opadzie"))

        val warm = hours { _, x -> x.copy(precipitationMm = 1.0, temperatureC = 6.0) }
        assertTrue(eval(warm).none { it.type == AlertType.ICE })
    }

    @Test
    fun `IMGW warning notifies when new and when its level rises, not when unchanged`() {
        val w1 = ImgwWarning("w1", "Oblodzenie", WarningSeverity.LEVEL_1, "Opis", noon - 3600, noon + 12 * 3600, probabilityPercent = 80)
        val first = eval(hours(), warnings = listOf(w1)).single()
        assertTrue(first.title, first.title.startsWith("Ostrzeżenie IMGW 1. stopnia: Oblodzenie"))
        val (_, state) = AlertRules.decide(listOf(first), all, noon * 1000, AlertState(), setOf("w1"))
        assertTrue(eval(hours(), warnings = listOf(w1), state = state).isEmpty())
        val raised = eval(hours(), warnings = listOf(w1.copy(severity = WarningSeverity.LEVEL_2)), state = state).single()
        assertTrue(raised.title, raised.title.startsWith("Wyższy stopień: Oblodzenie"))
        // Wygasłe ostrzeżenia znikają ze stanu.
        val (_, pruned) = AlertRules.decide(emptyList(), all, noon * 1000, state, activeWarningIds = emptySet())
        assertTrue(pruned.warningLevels.isEmpty())
    }

    @Test
    fun `disabled alerts produce nothing`() {
        val h = hours { _, x -> x.copy(precipitationMm = 5.0, weatherCode = WmoWeatherCode(95)) }
        assertTrue(eval(h, settings = AppSettings(imgwWarningAlertEnabled = false)).isEmpty())
    }

    @Test
    fun `notifier publishes on alert channels and keeps unsent events for the next cycle`() = runTest {
        var saved = AlertState()
        val publisher = FakeNotificationPublisher(permissionGranted = false)
        val notifier = AlertNotifier(FakeSettingsRepository(all), publisher, { saved }, { saved = it }) { noon * 1000 }
        val h = hours { o, x -> if (o == 3) x.copy(weatherCode = WmoWeatherCode(96)) else x }
        assertTrue(notifier.check(SampleData.krakow, snapshot(h)).isEmpty())
        assertTrue(saved.sent.isEmpty())
        publisher.permissionGranted = true
        assertEquals(1, notifier.check(SampleData.krakow, snapshot(h)).size)
        assertEquals(NotificationChannelId.STORM_ALERT, publisher.published.single().channel)
        assertTrue(notifier.check(SampleData.krakow, snapshot(h)).isEmpty())
    }

    @Test
    fun `morning brief summarises the day and is scheduled for the next occurrence`() {
        val n = MorningBrief.build(SampleData.snapshot, "Kraków", SampleData.nowMillis)
        assertEquals(NotificationChannelId.MORNING_BRIEF, n.channel)
        assertTrue(n.title, n.title.startsWith("Dzień dobry — Kraków: "))
        assertTrue(n.expandedBody!!, n.expandedBody!!.contains("Oblodzenie"))
        val at7 = Instant.parse("2026-11-25T06:00:00Z").toEpochMilli()
        assertEquals(at7, MorningBrief.nextTriggerEpochMillis(at7 - 60_000, 7, 0))
        assertEquals(at7 + 24 * 3_600_000L, MorningBrief.nextTriggerEpochMillis(at7, 7, 0))
    }

    @Test
    fun `ice condition c uses a time window, also for 6-hourly series and rain at exactly 0 C (review 6)`() {
        // Punkty co 6 h: opad 12 h wcześniej nie może wywołać alertu (wcześniej 6 indeksów = 36 h).
        val coarse = listOf(
            HourlyForecast(epochSeconds = noon, temperatureC = 3.0, precipitationMm = 1.0),
            HourlyForecast(epochSeconds = noon + 6 * 3600L, temperatureC = 2.0),
            HourlyForecast(epochSeconds = noon + 12 * 3600L, temperatureC = -1.0),
        )
        assertTrue(AlertRules.evaluate(snapshot(coarse), "Łódź", all, noon, AlertState()).none { it.type == AlertType.ICE })
        val zero = hours { o, x ->
            when (o) {
                2 -> x.copy(precipitationMm = 0.5, temperatureC = 0.0)
                4 -> x.copy(temperatureC = -0.5)
                else -> x
            }
        }
        assertTrue(eval(zero).any { it.type == AlertType.ICE })
    }

    @Test
    fun `unpublished IMGW warning is retried in the next cycle (review 5)`() = runTest {
        var saved = AlertState()
        val delegate = FakeNotificationPublisher()
        var fail = true
        val flaky = object : pl.pogodnik.domain.notify.NotificationPublisher by delegate {
            override fun publish(notification: pl.pogodnik.domain.notify.WeatherNotification): Boolean =
                if (fail) false else delegate.publish(notification)
        }
        val w = ImgwWarning("w9", "Silny wiatr", WarningSeverity.LEVEL_2, "", noon - 3600, noon + 6 * 3600)
        val notifier = AlertNotifier(FakeSettingsRepository(all.copy(quietHoursEnabled = false)), flaky, { saved }, { saved = it }) { noon * 1000 }
        assertTrue(notifier.check(SampleData.krakow, snapshot(hours(), listOf(w))).isEmpty())
        assertTrue("w9" !in saved.warningLevels)
        fail = false
        assertEquals(1, notifier.check(SampleData.krakow, snapshot(hours(), listOf(w))).size)
        assertEquals(2, saved.warningLevels["w9"])
    }
}
