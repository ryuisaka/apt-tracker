package com.naverland.tracker.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.naverland.tracker.NaverLandTrackerApp
import java.util.concurrent.TimeUnit

/**
 * AlarmManager 가 매일 정해진 시각에 깨우는 리시버.
 * 1) 다음 날 같은 시각 알람을 다시 걸고,
 * 2) 동기화 Worker 를 실행 대기열에 넣습니다. (리시버에서 직접 수집하거나 서비스를 띄우지 않습니다.)
 */
class SyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? NaverLandTrackerApp ?: return
        app.syncScheduleManager.scheduleNextAlarmOnly()

        // 작업 등록은 비동기로 저장됩니다. 저장이 끝나기 전에 리시버가 끝나 프로세스가 정리되지 않도록
        // 등록 완료까지 리시버를 살려 둡니다.
        val pendingResult = goAsync()
        Thread {
            try {
                app.syncScheduleManager.enqueueScheduledSyncNow()
                    .result
                    .get(ENQUEUE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (_: Exception) {
                // 등록 실패 시에도 24시간 주기 작업(안전망)이 남아 있음
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    companion object {
        private const val ENQUEUE_TIMEOUT_SECONDS = 8L
    }
}
