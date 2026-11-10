package com.naverland.tracker.sync

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.naverland.tracker.NaverLandTrackerApp

/**
 * 알람이 사라지거나 어긋날 수 있는 시스템 변화가 생기면 자동 동기화 스케줄을 다시 겁니다.
 * - 재부팅 / 앱 업데이트: 등록해 둔 알람이 지워짐
 * - 시각·시간대 변경: 알람은 절대 시각으로 걸리므로 "매일 HH:mm" 과 어긋남
 * - 정확 알람 권한 허용: 부정확 알람으로 걸려 있던 것을 정확 알람으로 교체
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action in RESCHEDULE_ACTIONS) {
            val app = context.applicationContext as? NaverLandTrackerApp ?: return
            app.syncScheduleManager.applyCurrentSchedule()
        }
    }

    companion object {
        private val RESCHEDULE_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
