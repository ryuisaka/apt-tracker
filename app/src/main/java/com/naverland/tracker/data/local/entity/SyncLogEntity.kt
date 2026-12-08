package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 백그라운드 자동 동기화(AlarmManager/WorkManager) 및 수동 동기화 실행 로그
 */
@Entity(tableName = "sync_logs")
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val startedAt: Long,
    val finishedAt: Long,
    val triggerType: String, // SCHEDULED_ALARM, WORK_MANAGER, MANUAL, MANUAL_ADD, INITIAL
    val status: String, // SUCCESS, PARTIAL, FAILED
    val targetComplexCount: Int,
    val syncedComplexCount: Int,
    val totalArticlesFetched: Int,
    val message: String
)
