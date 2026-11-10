package com.naverland.tracker.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.naverland.tracker.data.local.SyncPreferences
import com.naverland.tracker.data.repository.ComplexRepository
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * 매일 정해진 시각의 자동 동기화 스케줄을 관리합니다.
 *
 * 실제 동기화는 항상 [DailySyncWorker] 하나가 수행합니다.
 * - 주 경로: AlarmManager 알람 → [SyncAlarmReceiver] → 고유 OneTimeWork 등록
 * - 안전망: 24시간 주기 PeriodicWork (알람이 누락된 날 대비)
 * 두 경로가 같은 날 모두 실행되어도 저장소가 최근 성공한 자동 동기화를 건너뛰므로 중복 수집되지 않습니다.
 */
class SyncScheduleManager(
    private val context: Context,
    private val syncPreferences: SyncPreferences
) {

    fun applyCurrentSchedule() {
        val settings = syncPreferences.settingsFlow.value
        val workManager = WorkManager.getInstance(context)

        if (!settings.autoSyncEnabled) {
            workManager.cancelUniqueWork(DailySyncWorker.UNIQUE_PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(DailySyncWorker.UNIQUE_ONETIME_WORK_NAME)
            cancelAlarm()
            syncPreferences.updateNextRunMillis(0L)
            return
        }

        val initialDelayMillis = calculateInitialDelayMillis(settings.syncHour, settings.syncMinute)
        val nextRunMillis = System.currentTimeMillis() + initialDelayMillis
        syncPreferences.updateNextRunMillis(nextRunMillis)

        val periodicRequest = PeriodicWorkRequestBuilder<DailySyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(buildConstraints(settings.wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .setInputData(triggerData(ComplexRepository.TRIGGER_WORK_MANAGER))
            .build()

        workManager.enqueueUniquePeriodicWork(
            DailySyncWorker.UNIQUE_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest
        )

        scheduleAlarmAt(nextRunMillis)
    }

    /** 알람이 울린 뒤 다음 날 같은 시각의 알람을 다시 겁니다. */
    fun scheduleNextAlarmOnly() {
        val settings = syncPreferences.settingsFlow.value
        if (!settings.autoSyncEnabled) return
        val delayMillis = calculateInitialDelayMillis(settings.syncHour, settings.syncMinute)
        val nextRunMillis = System.currentTimeMillis() + delayMillis
        syncPreferences.updateNextRunMillis(nextRunMillis)
        scheduleAlarmAt(nextRunMillis)
    }

    /**
     * 알람 시각에 호출: 동기화 작업을 즉시 실행 대기열에 넣습니다.
     * 이미 대기·실행 중이면 새로 넣지 않고(KEEP), Wi-Fi 전용 설정도 그대로 적용됩니다.
     */
    fun enqueueScheduledSyncNow(): Operation {
        val settings = syncPreferences.settingsFlow.value
        val workRequest = OneTimeWorkRequestBuilder<DailySyncWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(buildConstraints(settings.wifiOnly))
            .setInputData(triggerData(ComplexRepository.TRIGGER_SCHEDULED_ALARM))
            .build()

        return WorkManager.getInstance(context).enqueueUniqueWork(
            DailySyncWorker.UNIQUE_ONETIME_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            workRequest
        )
    }

    /** 정확한 시각 알람을 쓸 수 있는지. Android 12 이상에서는 사용자가 권한을 허용해야 합니다. */
    fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarmManager.canScheduleExactAlarms()
    }

    private fun buildConstraints(wifiOnly: Boolean): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
    }

    private fun triggerData(triggerType: String): Data {
        return Data.Builder()
            .putString(DailySyncWorker.KEY_TRIGGER_TYPE, triggerType)
            .build()
    }

    private fun scheduleAlarmAt(triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildAlarmPendingIntent()

        // 정확 알람 권한이 없으면 부정확 알람으로 대체합니다(수 분~수십 분 늦을 수 있음).
        try {
            if (canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    private fun cancelAlarm() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildAlarmPendingIntent())
    }

    private fun buildAlarmPendingIntent(): PendingIntent {
        val intent = Intent(context, SyncAlarmReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            9001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun calculateInitialDelayMillis(targetHour: Int, targetMinute: Int): Long {
        val now = ZonedDateTime.now()
        var nextRun = now
            .withHour(targetHour.coerceIn(0, 23))
            .withMinute(targetMinute.coerceIn(0, 59))
            .withSecond(0)
            .withNano(0)

        if (!nextRun.isAfter(now)) {
            nextRun = nextRun.plusDays(1)
        }
        return Duration.between(now, nextRun).toMillis().coerceAtLeast(60_000L)
    }
}
