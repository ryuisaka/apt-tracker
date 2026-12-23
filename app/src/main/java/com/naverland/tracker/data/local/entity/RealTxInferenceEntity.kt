package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 실거래가 미등기(동 미공개) 상태일 때 [com.naverland.tracker.util.RealTxListingMatcher] 가 추론했던
 * 1순위·차순위 매물 후보를 영구 고정(Pinning)해 두는 테이블.
 *
 * 실거래 동기화([com.naverland.tracker.data.local.dao.ComplexDao.replaceRealTransactions])가
 * `real_transactions` 행을 갈아끼우거나 수개월 뒤 소유권 이전 등기가 완료되어 실제 동(`buildingName`)이
 * 채워지더라도, 등기 전에 추론했던 기록을 보존하여 사후 적중 여부(추론 적중 / 후보 적중 / 불일치)를 검증합니다.
 */
@Entity(
    tableName = "real_tx_inferences",
    indices = [
        Index(value = ["complexNo"])
    ]
)
data class RealTxInferenceEntity(
    /** 동을 제외한 안정 자연키: `complexNo|tradeTypeCode|areaNo|YYYY.MM.DD|floor|dealPrice|rentPrice|ordinal` */
    @PrimaryKey
    val inferenceKey: String,
    val complexNo: String,
    val tradeTypeCode: String,
    val areaNo: String,
    val formattedDate: String,
    val floor: String,
    val dealPriceManwon: Long,
    val monthlyRentManwon: Long = 0L,
    val primaryUnitId: String,
    val primaryDong: String,
    val primaryFloorInfo: String,
    val primaryDirection: String = "",
    val primaryAskPriceManwon: Long = 0L,
    val primaryAskRentManwon: Long = 0L,
    val priceDiffFromAskManwon: Long = 0L,
    val isRentDiff: Boolean = false,
    val statusDate: String = "",
    val confidence: String = "",
    val score: Int = 0,
    /** 차순위 후보 목록 JSON (`[{unitId, dong, floorInfo, askPriceManwon, statusDate, score}]`) */
    val alternativesJson: String = "[]",
    val pinnedAt: Long = System.currentTimeMillis()
)
