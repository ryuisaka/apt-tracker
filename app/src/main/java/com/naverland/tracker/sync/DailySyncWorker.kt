package com.naverland.tracker.sync

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.naverland.tracker.NaverLandTrackerApp
import com.naverland.tracker.data.repository.ComplexRepository
import kotlinx.coroutines.CancellationException

/**
 * 자동 동기화를 실제로 수행하는 유일한 실행 주체.
 * 알람(정시)과 24시간 주기 작업(안전망) 양쪽에서 실행됩니다.
 */
class DailySyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NaverLandTrackerApp ?: return Result.failure()
        val triggerType = inputData.getString(KEY_TRIGGER_TYPE) ?: ComplexRepository.TRIGGER_WORK_MANAGER

        return try {
            // 조건에 맞는 변동(신규·인하 등)은 그 단지의 저장이 끝나는 즉시 알립니다.
            // 뒤 단지를 수집하다 작업이 중단되어도 앞 단지의 알림은 이미 전달된 상태입니다.
            val result = app.repository.syncAllComplexes(triggerType = triggerType) { complexAlerts ->
                SyncNotificationHelper.showListingAlertNotification(applicationContext, complexAlerts)
            }
            val log = result.log

            app.syncScheduleManager.scheduleNextAlarmOnly()

            // 실패한 단지가 있으면 간격을 두고 몇 차례 재시도합니다.
            // (재시도에서는 이미 수집된 단지를 다시 요청하지 않습니다.)
            val incomplete = log.status == ComplexRepository.STATUS_FAILED ||
                log.status == ComplexRepository.STATUS_PARTIAL
            val willRetry = incomplete && runAttemptCount < MAX_RETRY_ATTEMPTS

            // 결과 알림은 최종 결과만: 건너뛴 실행과 재시도 예정인 중간 실패는 알리지 않습니다.
            val settings = app.syncPreferences.settingsFlow.value
            if (settings.notifyOnSyncComplete && !willRetry && log.status != ComplexRepository.STATUS_SKIPPED) {
                SyncNotificationHelper.showSyncResultNotification(applicationContext, log)
            }

            if (willRetry) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    // Android 11 이하에서 즉시 실행(expedited) 작업을 포그라운드로 돌릴 때 사용되는 알림
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = SyncNotificationHelper.buildSyncProgressNotification(applicationContext)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                SyncNotificationHelper.NOTIFICATION_ID_SYNC_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(SyncNotificationHelper.NOTIFICATION_ID_SYNC_PROGRESS, notification)
        }
    }

    companion object {
        const val KEY_TRIGGER_TYPE = "trigger_type"
        const val UNIQUE_PERIODIC_WORK_NAME = "NaverLandDailyPeriodicSyncWork"
        const val UNIQUE_ONETIME_WORK_NAME = "NaverLandImmediateSyncWork"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
