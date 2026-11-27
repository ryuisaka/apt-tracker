package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity

/**
 * 세대 기준 변동 판정: 세대의 "최저 호가"를 직전 기록과 비교합니다.
 *
 * 광고 단위 상태만으로는 세대의 변화를 알 수 없습니다.
 * - 다른 중개사가 같은 세대를 더 낮은 호가로 새로 올리면 그 광고는 "광고 추가"일 뿐이지만,
 *   세대의 최저 호가는 내려간 것입니다(호가 인하).
 * - 반대로 호가가 더 높던 중개사만 가격을 내리면 광고는 "인하"지만 세대의 최저 호가는 그대로입니다.
 *
 * DB·네트워크에 의존하지 않는 순수 계산입니다.
 */
object UnitChangeResolver {

    data class UnitChange(
        /** 세대 기준 변동 상태 (ArticleSnapshotEntity.CHANGE_* 중 NEW / RELISTED* / PRICE_* / UNCHANGED) */
        val status: String,
        /** 세대 최저 호가의 변동액(만원). 월세에서 보증금이 같으면 월세 변동액. */
        val priceDiffManwon: Long
    )

    /**
     * @param todayActive 오늘 노출 중인 광고. 광고 단위 상태(changeStatus)와 세대 ID 가 정해진 상태여야 합니다.
     * @param previousActive 직전 기록에서 노출 중이던 광고
     * @return 세대 ID → 세대 기준 변동
     */
    fun resolve(
        todayActive: List<ArticleSnapshotEntity>,
        previousActive: List<ArticleSnapshotEntity>
    ): Map<String, UnitChange> {
        val previousByUnit = previousActive.groupBy { it.effectiveUnitId }
        return todayActive.groupBy { it.effectiveUnitId }.mapValues { (unitId, members) ->
            resolveUnit(members, previousByUnit[unitId].orEmpty())
        }
    }

    private fun resolveUnit(
        members: List<ArticleSnapshotEntity>,
        previousMembers: List<ArticleSnapshotEntity>
    ): UnitChange {
        val today = ListingUnitGrouper.summarize(members).first()
        val relistedAds = members.filter { it.changeStatus in ListingUnitGrouper.RELISTED_STATUSES }

        if (previousMembers.isNotEmpty()) {
            // 직전에도 매물로 나와 있던 세대: 세대의 최저 호가끼리 비교합니다.
            val previous = ListingUnitGrouper.summarize(previousMembers).first()
            val diff = lowestAskDiff(
                todayPrice = today.minPriceManwon,
                todayRent = today.representative.rentPriceManwon,
                previousPrice = previous.minPriceManwon,
                previousRent = previous.representative.rentPriceManwon
            )
            // 직전 광고가 같은 번호로 하나도 이어지지 않고 모두 새 번호로 다시 올라온 경우에만 "재등록"입니다.
            // (이어지는 광고가 있으면 중개사 한 곳이 광고를 교체한 것이지 세대가 다시 나온 것이 아님)
            val hasContinuingAd = members.any { it.changeStatus in CONTINUING_STATUSES }
            val relisted = !hasContinuingAd && relistedAds.isNotEmpty()
            return UnitChange(statusFor(diff, relisted), diff)
        }

        if (relistedAds.isNotEmpty()) {
            // 직전에는 없었지만, 예전에 종료됐던 세대가 다시 나온 경우: 종료 당시의 호가와 비교합니다.
            val reference = relistedAds.filter { it.priceManwon > 0L }.minByOrNull { it.priceManwon }
                ?: relistedAds.first()
            val previousPrice = relistedAds.map { it.previousPriceManwon }.filter { it > 0L }.minOrNull() ?: 0L
            val depositDiff = if (today.minPriceManwon > 0L && previousPrice > 0L) {
                today.minPriceManwon - previousPrice
            } else {
                0L
            }
            val diff = when {
                depositDiff != 0L -> depositDiff
                // 보증금·매매가가 그대로면, 그 광고에 기록된 변동액은 월세 변동액입니다.
                reference.priceManwon == reference.previousPriceManwon -> reference.priceDiffManwon
                else -> 0L
            }
            return UnitChange(statusFor(diff, relisted = true), diff)
        }

        // 처음 나온 세대. 단지의 최초 수집에서는 광고가 "유지"로 기록되므로 세대도 "유지"입니다.
        val isNew = members.any { it.changeStatus == ArticleSnapshotEntity.CHANGE_NEW }
        return UnitChange(
            status = if (isNew) ArticleSnapshotEntity.CHANGE_NEW else ArticleSnapshotEntity.CHANGE_UNCHANGED,
            priceDiffManwon = 0L
        )
    }

    /** 호가가 없는(0) 쪽이 있으면 비교하지 않습니다. 보증금·매매가가 같으면 월세를 비교합니다. */
    private fun lowestAskDiff(todayPrice: Long, todayRent: Long, previousPrice: Long, previousRent: Long): Long {
        if (todayPrice <= 0L || previousPrice <= 0L) return 0L
        if (todayPrice != previousPrice) return todayPrice - previousPrice
        return if (todayRent > 0L && previousRent > 0L) todayRent - previousRent else 0L
    }

    private fun statusFor(diff: Long, relisted: Boolean): String = when {
        relisted && diff < 0L -> ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN
        relisted && diff > 0L -> ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
        relisted -> ArticleSnapshotEntity.CHANGE_RELISTED
        diff < 0L -> ArticleSnapshotEntity.CHANGE_PRICE_DOWN
        diff > 0L -> ArticleSnapshotEntity.CHANGE_PRICE_UP
        else -> ArticleSnapshotEntity.CHANGE_UNCHANGED
    }

    /** 직전 광고가 같은 매물번호로 오늘도 이어지고 있음을 뜻하는 광고 단위 상태 */
    val CONTINUING_STATUSES = setOf(
        ArticleSnapshotEntity.CHANGE_UNCHANGED,
        ArticleSnapshotEntity.CHANGE_PRICE_DOWN,
        ArticleSnapshotEntity.CHANGE_PRICE_UP
    )
}
