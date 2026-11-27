package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 일별 매물 현황 및 추이 스냅샷.
 * areaNo = "ALL" 이면 단지 전체 집계, 그 외에는 개별 평형(예: "1", "2") 집계.
 */
@Entity(
    tableName = "daily_snapshots",
    indices = [
        Index(value = ["complexNo", "date", "areaNo"], unique = true),
        Index(value = ["complexNo", "areaNo"])
    ]
)
data class DailySnapshotEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val complexNo: String,
    val date: String, // YYYY-MM-DD
    val areaNo: String, // "ALL" or specific areaNo
    val areaName: String, // "전체" or "84A㎡ (34평)"
    // 건수는 모두 "세대" 기준 (같은 세대를 여러 중개사가 올린 광고는 1건)
    val dealCount: Int = 0, // 매매 매물 수
    val leaseCount: Int = 0, // 전세 매물 수
    val rentCount: Int = 0, // 월세 매물 수
    val totalAdCount: Int = 0, // 중복 포함 전체 광고 수
    val dealMinPriceManwon: Long = 0L,
    val dealMaxPriceManwon: Long = 0L,
    val dealAvgPriceManwon: Long = 0L,
    val leaseMinPriceManwon: Long = 0L,
    val leaseMaxPriceManwon: Long = 0L,
    val leaseAvgPriceManwon: Long = 0L,
    val rentMinDepositManwon: Long = 0L,
    val rentMinMonthlyManwon: Long = 0L,
    // 아래 변동 건수도 세대 기준입니다(세대의 최저 호가를 직전 기록과 비교한 결과).
    val newArticleCount: Int = 0,
    val relistedArticleCount: Int = 0, // 삭제 후 재등록 감지 매물 수
    val removedArticleCount: Int = 0,
    val priceChangedCount: Int = 0, // 최저 호가가 달라진 세대 수
    val syncedAt: Long = System.currentTimeMillis()
)
