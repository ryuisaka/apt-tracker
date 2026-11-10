package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 단지별 공동주택 공시가격 정보 (평형별/연도별/동호수 대표 공시가격)
 */
@Entity(
    tableName = "official_prices",
    indices = [
        Index(value = ["complexNo", "baseYear", "areaName"])
    ]
)
data class OfficialPriceEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val complexNo: String,
    val baseYear: Int, // 공시 기준연도 (예: 2026, 2025, 2024)
    val areaNo: String,
    val areaName: String, // 예: "84A㎡"
    val exclusiveArea: Double = 0.0,
    val dongName: String = "", // 예: "101동" 또는 "단지 평균"
    val hoName: String = "", // 예: "중층 기준" 또는 "1501호"
    val officialPriceManwon: Long = 0L, // 공시가격 (만원)
    val minOfficialPriceManwon: Long = 0L,
    val maxOfficialPriceManwon: Long = 0L,
    val formattedPrice: String = "",
    val yoyChangeRate: Double = 0.0, // 전년 대비 변동률 (%)
    val syncedAt: Long = System.currentTimeMillis()
)
