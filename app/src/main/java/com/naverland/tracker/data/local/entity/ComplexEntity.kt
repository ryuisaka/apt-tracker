package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "complexes")
data class ComplexEntity(
    @PrimaryKey
    val complexNo: String,
    val complexName: String,
    val cortarAddress: String = "",
    val cortarNo: String = "",
    val detailAddress: String = "",
    val roadAddress: String = "",
    val realEstateTypeName: String = "아파트",
    val totalHouseholdCount: Int = 0,
    val totalDongCount: Int = 0,
    val useApproveYmd: String = "",
    val minSupplyArea: Double = 0.0,
    val maxSupplyArea: Double = 0.0,
    val pyeongListJson: String = "[]",
    val dealCount: Int = 0,
    val leaseCount: Int = 0,
    val rentCount: Int = 0,
    val dealMinPriceManwon: Long = 0L,
    val dealMaxPriceManwon: Long = 0L,
    val leaseMinPriceManwon: Long = 0L,
    val leaseMaxPriceManwon: Long = 0L,
    val rentMinDepositManwon: Long = 0L,
    val rentMinMonthlyManwon: Long = 0L,
    val lastSyncedAt: Long = 0L,
    val lastSyncStatus: String = "대기중",
    val lastReferenceSyncedAt: Long = 0L, // 실거래가·공시가격을 마지막으로 수집한 시각
    // 실거래가·공시가격 마지막 수집 결과 설명 (줄바꿈 구분: 건수 또는 실패 사유·응답 구조)
    val referenceSyncReport: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class ComplexPyeongInfo(
    val areaNo: String,
    val areaName: String,
    val supplyAreaDouble: Double,
    val exclusiveAreaDouble: Double,
    val pyeongText: String
)
