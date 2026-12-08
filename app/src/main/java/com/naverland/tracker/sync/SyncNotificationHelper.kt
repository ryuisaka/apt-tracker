package com.naverland.tracker.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.naverland.tracker.MainActivity
import com.naverland.tracker.R
import com.naverland.tracker.data.local.entity.SyncLogEntity
import com.naverland.tracker.data.repository.ComplexRepository

object SyncNotificationHelper {

    // 기존 설치 기기에서 알림 채널이 중복 생성되지 않도록 채널 ID 문자열은 유지합니다.
    const val CHANNEL_PROGRESS_ID = "naver_land_daemon_channel"
    const val CHANNEL_RESULT_ID = "naver_land_sync_result_channel"

    const val NOTIFICATION_ID_SYNC_PROGRESS = 1002
    const val NOTIFICATION_ID_SYNC_RESULT = 1003
    const val CHANNEL_ALERT_ID = "naver_land_listing_alert_channel"
    private const val NOTIFICATION_ID_ALERT_BASE = 100_000
    private const val ALERT_REQUEST_CODE_BASE = 100_000
    private const val MAX_ALERT_LINES = 6

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS_ID,
                context.getString(R.string.sync_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.sync_channel_desc)
                setShowBadge(false)
            }

            val resultChannel = NotificationChannel(
                CHANNEL_RESULT_ID,
                context.getString(R.string.sync_result_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.sync_result_channel_desc)
            }

            val alertChannel = NotificationChannel(
                CHANNEL_ALERT_ID,
                context.getString(R.string.listing_alert_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.listing_alert_channel_desc)
            }

            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(resultChannel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    fun buildSyncProgressNotification(context: Context): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("매물 동기화 중")
            .setContentText("관심 단지의 매물 현황을 수집하고 있습니다.")
            .setContentIntent(openAppPendingIntent(context, requestCode = 0))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun showSyncResultNotification(context: Context, log: SyncLogEntity) {
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val title = when (log.status) {
            ComplexRepository.STATUS_SUCCESS -> "매물 동기화 완료"
            ComplexRepository.STATUS_PARTIAL -> "매물 동기화 일부 실패"
            else -> "매물 동기화 실패"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_RESULT_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(title)
            .setContentText(log.message.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(log.message))
            .setContentIntent(openAppPendingIntent(context, requestCode = 2))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            manager.notify(NOTIFICATION_ID_SYNC_RESULT, notification)
        } catch (_: SecurityException) {
            // 알림 권한이 없으면 표시하지 않음
        }
    }

    /** 단지별 변동 알림(신규·인하·종료). 누르면 해당 단지 상세 화면이 열립니다. */
    fun showListingAlertNotification(context: Context, alerts: ComplexRepository.ComplexAlerts) {
        if (alerts.alerts.isEmpty()) return
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val shown = alerts.alerts.take(MAX_ALERT_LINES)
        val remaining = alerts.alerts.size - shown.size
        val body = buildString {
            append(shown.joinToString("\n") { it.text })
            if (remaining > 0) append("\n외 ${remaining}건")
        }
        // 단지마다 별도 알림이 되도록 단지번호로 ID 를 만듭니다.
        val idOffset = alerts.complexNo.hashCode() and 0xFFFF

        val notification = NotificationCompat.Builder(context, CHANNEL_ALERT_ID)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("${alerts.complexName} · 변동 ${alerts.alerts.size}건")
            .setContentText(shown.first().text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(
                openAppPendingIntent(
                    context,
                    requestCode = ALERT_REQUEST_CODE_BASE + idOffset,
                    openComplexNo = alerts.complexNo
                )
            )
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            manager.notify(NOTIFICATION_ID_ALERT_BASE + idOffset, notification)
        } catch (_: SecurityException) {
            // 알림 권한이 없으면 표시하지 않음
        }
    }

    private fun openAppPendingIntent(
        context: Context,
        requestCode: Int,
        openComplexNo: String? = null
    ): PendingIntent {
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (openComplexNo != null) {
                putExtra(MainActivity.EXTRA_OPEN_COMPLEX_NO, openComplexNo)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
