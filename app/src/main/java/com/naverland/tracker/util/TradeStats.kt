package com.naverland.tracker.util

import kotlin.math.roundToLong

/**
 * 거래유형별 세대 수와 호가 범위.
 * 일별 기록(저장)과 화면 요약(조회)이 같은 계산을 쓰도록 한곳에 둡니다.
 *
 * 건수·가격은 모두 세대 기준입니다(매매·전세 가격은 세대의 최저 호가).
 * 호가가 없는(0) 세대는 가격 계산에서 뺍니다.
 */
data class TradeStats(
    val dealCount: Int = 0,
    val leaseCount: Int = 0,
    val rentCount: Int = 0,
    /** 중복 포함 전체 광고 수 */
    val adCount: Int = 0,
    val dealMinPriceManwon: Long = 0L,
    val dealMaxPriceManwon: Long = 0L,
    val dealAvgPriceManwon: Long = 0L,
    val leaseMinPriceManwon: Long = 0L,
    val leaseMaxPriceManwon: Long = 0L,
    val leaseAvgPriceManwon: Long = 0L,
    /** 월세 광고 중 가장 낮은 보증금 */
    val rentMinDepositManwon: Long = 0L,
    /**
     * 월세 광고 중 가장 낮은 월세.
     * 보증금 최저값과는 따로 구한 값이라, 두 값이 같은 광고의 것이 아닐 수 있습니다.
     */
    val rentMinMonthlyManwon: Long = 0L
) {
    val unitCount: Int get() = dealCount + leaseCount + rentCount

    companion object {
        /** 세대 하나에서 집계에 쓰는 값 */
        private data class Point(
            val tradeTypeCode: String,
            val adCount: Int,
            val minPriceManwon: Long,
            val minRentPriceManwon: Long
        )

        fun ofSummaries(units: List<ListingUnitGrouper.UnitSummary>): TradeStats =
            of(units.map { Point(it.tradeTypeCode, it.adCount, it.minPriceManwon, it.minRentPriceManwon) })

        /** 노출 중인 세대만 넘기세요(종료된 세대는 현황에 넣지 않습니다). */
        fun ofUnits(units: List<ListingUnit>): TradeStats =
            of(units.map {
                Point(it.representative.tradeTypeCode, it.adCount, it.minPriceManwon, it.minRentPriceManwon)
            })

        private fun of(points: List<Point>): TradeStats {
            val deals = points.filter { it.tradeTypeCode == "A1" }
            val leases = points.filter { it.tradeTypeCode == "B1" }
            val rents = points.filter { it.tradeTypeCode == "B2" }

            val dealPrices = deals.map { it.minPriceManwon }.filter { it > 0L }
            val leasePrices = leases.map { it.minPriceManwon }.filter { it > 0L }

            return TradeStats(
                dealCount = deals.size,
                leaseCount = leases.size,
                rentCount = rents.size,
                adCount = points.sumOf { it.adCount },
                dealMinPriceManwon = dealPrices.minOrNull() ?: 0L,
                dealMaxPriceManwon = dealPrices.maxOrNull() ?: 0L,
                dealAvgPriceManwon = if (dealPrices.isNotEmpty()) dealPrices.average().roundToLong() else 0L,
                leaseMinPriceManwon = leasePrices.minOrNull() ?: 0L,
                leaseMaxPriceManwon = leasePrices.maxOrNull() ?: 0L,
                leaseAvgPriceManwon = if (leasePrices.isNotEmpty()) leasePrices.average().roundToLong() else 0L,
                rentMinDepositManwon = rents.map { it.minPriceManwon }.filter { it > 0L }.minOrNull() ?: 0L,
                rentMinMonthlyManwon = rents.map { it.minRentPriceManwon }.filter { it > 0L }.minOrNull() ?: 0L
            )
        }
    }
}
