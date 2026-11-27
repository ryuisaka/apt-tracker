package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity

/**
 * 화면에 카드 1장으로 보여줄 매물 세대.
 * 같은 세대를 여러 중개사가 올린 광고를 하나로 묶은 것으로, 대표 광고는 호가가 가장 낮은 광고입니다.
 */
data class ListingUnit(
    val unitId: String,
    val representative: ArticleSnapshotEntity,
    /** 재등록 정보(이전 매물번호·이전 호가)를 표시할 때 근거가 되는 광고 */
    val statusArticle: ArticleSnapshotEntity,
    /** 세대 기준 변동 상태 */
    val status: String,
    val adCount: Int,
    val minPriceManwon: Long,
    val maxPriceManwon: Long,
    /** 세대의 광고 중 가장 낮은 월세(없으면 0) */
    val minRentPriceManwon: Long = 0L,
    /** 세대 최저 호가의 직전 대비 변동액(만원). 월세에서 보증금이 같으면 월세 변동액. */
    val priceDiffManwon: Long = 0L
) {
    val isRemoved: Boolean get() = status == ArticleSnapshotEntity.CHANGE_REMOVED
    val isRelisted: Boolean get() = status in ListingUnitGrouper.RELISTED_STATUSES
    val isPriceDown: Boolean
        get() = status == ArticleSnapshotEntity.CHANGE_PRICE_DOWN ||
            status == ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN
    val isPriceUp: Boolean
        get() = status == ArticleSnapshotEntity.CHANGE_PRICE_UP ||
            status == ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP

    companion object {
        /**
         * 하루치 광고 기록을 세대 목록으로 바꿉니다.
         * 노출 중인 세대가 먼저(변동이 있는 세대 → 호가 낮은 순), 종료된 세대가 뒤에 옵니다.
         * "광고 내림(AD_WITHDRAWN)" 기록은 세대가 여전히 매물이므로 목록에 따로 나오지 않습니다.
         */
        fun fromArticles(articles: List<ArticleSnapshotEntity>): List<ListingUnit> {
            val active = articles.filter { it.isActive }
            val removed = articles.filter { it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED }
            return group(active, removed = false).sortedWith(RECOMMENDED_ORDER) +
                group(removed, removed = true).sortedWith(RECOMMENDED_ORDER)
        }

        private fun group(articles: List<ArticleSnapshotEntity>, removed: Boolean): List<ListingUnit> {
            return ListingUnitGrouper.summarize(articles).map { summary ->
                ListingUnit(
                    unitId = summary.unitId,
                    representative = summary.representative,
                    statusArticle = summary.statusArticle,
                    status = if (removed) ArticleSnapshotEntity.CHANGE_REMOVED else summary.status,
                    adCount = summary.adCount,
                    minPriceManwon = summary.minPriceManwon,
                    maxPriceManwon = summary.maxPriceManwon,
                    minRentPriceManwon = summary.minRentPriceManwon,
                    priceDiffManwon = if (removed) 0L else summary.priceDiffManwon
                )
            }
        }

        // 기본("변동·추천순") 정렬: 재등록·신규·호가 변동 세대를 위로, 같은 상태에서는 호가가 낮은 순
        private fun recommendedRank(status: String): Int = when (status) {
            ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN -> 1
            ArticleSnapshotEntity.CHANGE_RELISTED -> 2
            ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP -> 3
            ArticleSnapshotEntity.CHANGE_NEW -> 4
            ArticleSnapshotEntity.CHANGE_PRICE_DOWN -> 5
            ArticleSnapshotEntity.CHANGE_PRICE_UP -> 6
            else -> 8
        }

        private val RECOMMENDED_ORDER: Comparator<ListingUnit> =
            compareBy<ListingUnit> { recommendedRank(it.status) }
                .thenBy { it.representative.priceManwon }
                .thenBy { it.representative.rentPriceManwon }
                .thenBy { it.unitId }
    }
}

/** 한 세대의 하루치 호가 기록 */
data class UnitHistoryPoint(
    val date: String,
    /** false 이면 그날 노출이 종료된 것으로 기록된 날 */
    val isListed: Boolean,
    val minPriceManwon: Long,
    val maxPriceManwon: Long,
    val rentPriceManwon: Long,
    val adCount: Int,
    val realtorNames: List<String>,
    /** 직전 기록 대비 최저 호가 변동(만원). 보증금이 같고 월세만 바뀌었으면 월세 변동액. */
    val diffFromPreviousManwon: Long
)

object UnitHistoryBuilder {

    /** 한 세대(unitId)에 속한 모든 날짜의 광고 기록 → 날짜순 호가 이력 */
    fun build(rows: List<ArticleSnapshotEntity>): List<UnitHistoryPoint> {
        val result = mutableListOf<UnitHistoryPoint>()
        var previousListed: UnitHistoryPoint? = null

        rows.groupBy { it.date }.toSortedMap().forEach { (date, dayRows) ->
            val active = dayRows.filter { it.isActive }
            if (active.isEmpty()) {
                // 그날은 종료 기록만 있음 (광고 내림 기록만 있는 날은 세대가 계속 노출 중이므로 건너뜀)
                if (dayRows.any { it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED }) {
                    result.add(
                        UnitHistoryPoint(
                            date = date,
                            isListed = false,
                            minPriceManwon = 0L,
                            maxPriceManwon = 0L,
                            rentPriceManwon = 0L,
                            adCount = 0,
                            realtorNames = emptyList(),
                            diffFromPreviousManwon = 0L
                        )
                    )
                    previousListed = null
                }
                return@forEach
            }

            val summary = ListingUnitGrouper.summarize(active).first()
            val rent = summary.representative.rentPriceManwon
            val prev = previousListed
            val diff = when {
                prev == null -> 0L
                summary.minPriceManwon != prev.minPriceManwon -> summary.minPriceManwon - prev.minPriceManwon
                else -> rent - prev.rentPriceManwon
            }
            val point = UnitHistoryPoint(
                date = date,
                isListed = true,
                minPriceManwon = summary.minPriceManwon,
                maxPriceManwon = summary.maxPriceManwon,
                rentPriceManwon = rent,
                adCount = active.size,
                realtorNames = active.map { it.realtorName }.filter { it.isNotBlank() }.distinct(),
                diffFromPreviousManwon = diff
            )
            result.add(point)
            previousListed = point
        }
        return result
    }
}
