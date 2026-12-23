package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 단지별/평형별 국토교통부 실거래가 내역 (매매/전세/월세)
 */
@Entity(
    tableName = "real_transactions",
    indices = [
        Index(value = ["complexNo", "tradeTypeCode", "areaNo"]),
        Index(value = ["complexNo", "buildingName"])
    ]
)
data class RealTransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val complexNo: String,
    val tradeTypeCode: String, // A1: 매매, B1: 전세, B2: 월세
    val tradeTypeName: String,
    val areaNo: String,
    val areaName: String,
    val exclusiveArea: Double = 0.0,
    val buildingName: String = "", // 예: 108동 (동 정보)
    val tradeYear: Int,
    val tradeMonth: Int,
    val tradeDate: Int,
    val formattedDate: String, // YYYY.MM.DD
    val dealPriceManwon: Long = 0L, // 매매가 또는 전세보증금(만원)
    val monthlyRentManwon: Long = 0L, // 월세(만원)
    val formattedPrice: String = "", // 예: "11억 8,500"
    val floor: String = "", // 층수
    val tradeTypeDetail: String = "", // 중개거래 / 직거래 등
    val registrationDate: String = "", // 소유권 이전 등기일자 (예: "2026.11.15")
    val isCancelled: Boolean = false, // 계약 해제(거래취소) 여부
    val cancelDate: String = "", // 해제사유발생일 (예: "2026.07.10")
    val buyerType: String = "", // 매수자 구분 (개인 / 법인 등)
    val sellerType: String = "", // 매도자 구분 (개인 / 법인 등)
    val syncedAt: Long = System.currentTimeMillis()
) {
    /** 등기 완료된 매매 거래인지 여부 (국토부에서 등기일자 또는 등기 후 동 정보가 공개된 건) */
    val isRegistered: Boolean
        get() = tradeTypeCode == "A1" && !isCancelled &&
            (registrationDate.isNotBlank() || buildingName.isNotBlank())
}
