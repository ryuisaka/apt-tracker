package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 단지 비교 화면의 슬롯 목록 및 조회 조건 상태.
 * DB 내부에 저장하여 백업 파일(.db.gz) 생성 및 재설치 후 복원 시 그대로 복구되게 합니다.
 */
@Entity(tableName = "comparison_state")
data class ComparisonStateEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    val slotsJson: String = "",
    val tradeTypeCode: String = "A1",
    /** PeriodPreset.name (슬라이더 직접 조작 상태일 때는 빈 문자열) */
    val periodPresetName: String = "YEAR_1",
    /** YYYY-MM-DD */
    val customStartDate: String = "",
    /** YYYY-MM-DD */
    val customEndDate: String = "",
    val quickPresetAsBundle: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

/**
 * 관심 단지로 정식 등록하지 않고 단지 비교 화면에만 추가한 단지의 개요·호가 스냅샷·실거래가 캐시.
 * 백업·복원 직후 오프라인이거나 재요청 전이어도 이전 비교 화면을 즉시 동일하게 복원합니다.
 */
@Entity(tableName = "comparison_complex_cache")
data class ComparisonComplexCacheEntity(
    @PrimaryKey
    val complexNo: String,
    val overviewJson: String = "",
    val snapshotsJson: String = "",
    val transactionsJson: String = "",
    /** 호가 스냅샷 수집 기준일 (YYYY-MM-DD) */
    val cachedDate: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)
