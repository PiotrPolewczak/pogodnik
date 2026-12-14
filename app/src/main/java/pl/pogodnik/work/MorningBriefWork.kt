package pl.pogodnik.work

import pl.pogodnik.BuildConfig
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pl.pogodnik.PogodnikApplication
import pl.pogodnik.domain.model.AppSettings
import pl.pogodnik.notify.MorningBrief
import pl.pogodnik.notify.alertCity

/**
 * Poranny skrót (zad. 5.2): domyślnie `OneTimeWorkRequest` z opóźnieniem do wybranej godziny (tolerancja WorkManagera
 * ok. ±15 min), opcjonalnie dokładny alarm (`SCHEDULE_EXACT_ALARM` + `canScheduleExactAlarms()`). Po każdym
 * uruchomieniu planowany jest kolejny dzień; alarm przywraca [BootReceiver].
 */
object MorningBriefScheduler {
    /** Opóźniona praca (tryb domyślny, tolerancja ±15 min). */
    const val WORK_NAME = "morning-brief"
    /** Natychmiastowa praca po dokładnym alarmie — osobna nazwa, by planowanie nie anulowało bieżącego skrótu. */
    const val WORK_NAME_NOW = "morning-brief-now"
    private const val ALARM_REQUEST = 4_600
    private const val PREFS = "morning_brief_scheduler"
    private const val KEY_SIGNATURE = "scheduled_signature"
    /** Po wykonaniu skrótu następny termin liczymy od „teraz + 30 min” — wybudzenie tuż przed pełną minutą nie da drugiego skrótu dziś. */
    const val AFTER_RUN_GAP_MILLIS = 30 * 60_000L

    fun canUseExactAlarm(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    fun signature(s: AppSettings): String = "${s.morningBriefEnabled}|${s.morningBriefHour}|${s.morningBriefMinute}|${s.morningBriefExactAlarm}"

    /**
     * Start aplikacji / zmiana ustawień: przeplanowanie tylko przy realnej zmianie ustawień skrótu (review 🔴3) —
     * zwykłe otwarcie aplikacji nie może skasować spóźnionego, jeszcze niewykonanego skrótu.
     */
    fun onSettings(context: Context, settings: AppSettings) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sig = signature(settings)
        if (prefs.getString(KEY_SIGNATURE, null) == sig) return
        schedule(context, settings, System.currentTimeMillis(), fromWorker = false)
        prefs.edit().putString(KEY_SIGNATURE, sig).apply()
    }

    /** Restart telefonu, zmiana czasu/strefy, zmiana zgody na dokładne alarmy — alarmy trzeba ustawić od nowa. */
    fun restore(context: Context, settings: AppSettings) = schedule(context, settings, System.currentTimeMillis(), fromWorker = false)

    /** Po wykonaniu skrótu: kolejny dzień, bez anulowania bieżącej pracy. */
    fun scheduleNextAfterRun(context: Context, settings: AppSettings) =
        schedule(context, settings, System.currentTimeMillis() + AFTER_RUN_GAP_MILLIS, fromWorker = true)

    private fun schedule(context: Context, settings: AppSettings, fromEpochMillis: Long, fromWorker: Boolean) {
        val work = WorkManager.getInstance(context)
        val alarms = context.getSystemService(AlarmManager::class.java)
        alarms?.cancel(alarmIntent(context))
        if (!settings.morningBriefEnabled) {
            if (!fromWorker) work.cancelUniqueWork(WORK_NAME)
            return
        }
        val now = System.currentTimeMillis()
        val at = MorningBrief.nextTriggerEpochMillis(fromEpochMillis, settings.morningBriefHour, settings.morningBriefMinute)
        if (BuildConfig.EXACT_ALARMS_SUPPORTED && settings.morningBriefExactAlarm && alarms != null && alarms.canScheduleExactAlarms()) {
            // Bieżący worker (jeśli to on planuje) kończy się sam — nie anulujemy go.
            if (!fromWorker) work.cancelUniqueWork(WORK_NAME)
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))
        } else {
            val request = OneTimeWorkRequestBuilder<MorningBriefWorker>()
                .setInitialDelay((at - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .build()
            // Z workera: APPEND_OR_REPLACE — następny skrót startuje po zakończeniu bieżącego, który nie zostaje anulowany.
            work.enqueueUniqueWork(WORK_NAME, if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
        }
    }

    /** Uruchomienie natychmiast (po dokładnym alarmie). */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<MorningBriefWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME_NOW, ExistingWorkPolicy.KEEP, request)
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, ALARM_REQUEST, Intent(context, MorningBriefAlarmReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class MorningBriefWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as? PogodnikApplication)?.container ?: return Result.failure()
        val settings = container.settingsRepository.settings.first()
        try {
            if (settings.morningBriefEnabled) {
                val city = alertCity(container.settingsRepository, container.cityRepository)
                if (city != null) {
                    container.weatherRepository.refresh(city, force = false) // przy braku sieci zostaje cache
                    container.weatherRepository.getCached(city.id)?.let { snapshot ->
                        container.notificationPublisher.publish(MorningBrief.build(snapshot, city.name, System.currentTimeMillis()))
                    }
                }
            }
        } finally {
            // Kolejny dzień (≥ 30 min od teraz), bez anulowania tej pracy.
            MorningBriefScheduler.scheduleNextAfterRun(applicationContext, container.settingsRepository.settings.first())
        }
        return Result.success()
    }
}

/** Dokładny alarm porannego skrótu → natychmiastowa praca WorkManagera (receiver musi skończyć szybko). */
class MorningBriefAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MorningBriefScheduler.runNow(context)
    }
}

/**
 * Po restarcie telefonu, zmianie czasu/strefy i zmianie zgody na dokładne alarmy przywraca harmonogram skrótu
 * (alarmy znikają po restarcie, a termin pracy WorkManagera po zmianie strefy byłby przesunięty).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED) return
        val container = (context.applicationContext as? PogodnikApplication)?.container ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                MorningBriefScheduler.restore(context, container.settingsRepository.settings.first())
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
