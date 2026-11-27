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
import com.naverland.tracker.util.DailySchedule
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

    /**
     * 현재 설정대로 자동 동기화 스케줄(알람 + 안전망 주기 작업)을 겁니다.
     *
     * @param settingsChanged 사용자가 동기화 시각·Wi-Fi 조건·켜기/끄기를 방금 바꾼 경우 true.
     *   이때만 이미 등록된 주기 작업을 새 조건으로 갱신(UPDATE)합니다.
     *   앱 시작·재부팅·시각 변경처럼 설정이 그대로인 경우에는 기존 등록을 유지(KEEP)합니다.
     *   앱 프로세스는 알람이나 주기 작업 때문에도 뜨는데, 그때마다 갱신하면 방금 시작되려던
     *   주기 작업이 취소되고 새로 예약되기 때문입니다.
     */
    fun applyCurrentSchedule(settingsChanged: Boolean = false) {
        val settings = syncPreferences.settingsFlow.value
        val workManager = WorkManager.getInstance(context)

        if (!settings.autoSyncEnabled) {
            workManager.cancelUniqueWork(DailySyncWorker.UNIQUE_PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(DailySyncWorker.UNIQUE_ONETIME_WORK_NAME)
            cancelAlarm()
            syncPreferences.updateNextRunMillis(0L)
            return
        }

        val nextRunMillis = DailySchedule.nextRunMillis(settings.syncHour, settings.syncMinute)
        val initialDelayMillis = (nextRunMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        syncPreferences.updateNextRunMillis(nextRunMillis)

        // 안전망: 알람이 누락된 날을 대비한 24시간 주기 작업.
        // 초기 지연은 첫 실행에만 적용되고 그 뒤로는 "직전 실행 + 24시간"에 돌기 때문에 설정 시각과
        // 정확히 맞지는 않습니다. 정시 실행은 알람이 맡고, 겹치는 실행은 저장소가 건너뜁니다.
        val periodicRequest = PeriodicWorkRequestBuilder<DailySyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(buildConstraints(settings.wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .setInputData(triggerData(ComplexRepository.TRIGGER_WORK_MANAGER))
            .build()

        workManager.enqueueUniquePeriodicWork(
            DailySyncWorker.UNIQUE_PERIODIC_WORK_NAME,
            if (settingsChanged) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            periodicRequest
        )

        scheduleAlarmAt(nextRunMillis)
    }

    /** 알람이 울린 뒤 다음 날 같은 시각의 알람을 다시 겁니다. */
    fun scheduleNextAlarmOnly() {
        val settings = syncPreferences.settingsFlow.value
        if (!settings.autoSyncEnabled) return
        val nextRunMillis = DailySchedule.nextRunMillis(settings.syncHour, settings.syncMinute)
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
            // 일부 단지가 실패했을 때의 재시도 간격. 기본값(30초·1분·2분)은 요청 제한이 풀리기에 너무 짧아
            // 같은 실패를 되풀이하므로 10분·20분·40분 간격으로 둡니다. (재시도는 즉시 실행 작업이 아닙니다.)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_BACKOFF_MINUTES, TimeUnit.MINUTES)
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

    private companion object {
        const val RETRY_BACKOFF_MINUTES = 10L
    }
}
