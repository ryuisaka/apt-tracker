package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.repository.SyncSnapshotBuilder
import com.naverland.tracker.util.AlertSettings
import com.naverland.tracker.util.ListingAlert
import com.naverland.tracker.util.ListingAlertEvaluator
import com.naverland.tracker.util.ListingUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 세대 기준 변동 판정 검증: 세대의 "최저 호가"가 직전 기록과 어떻게 달라졌는지로 판단합니다.
 * 값은 모두 테스트용 가상 데이터입니다.
 */
class UnitLevelChangeTest {

    private val complexNo = "999001"
    private val pyeongs = listOf(ComplexPyeongInfo("1", "84A㎡", 112.0, 84.9, "34평"))

    private fun ad(
        articleNo: String,
        price: Long,
        realtor: String,
        dong: String = "101동",
        floor: String = "10/20",
        sameAddrCnt: Int = 1,
        sameAddrMin: String = "",
        sameAddrMax: String = "",
        trade: String = "A1",
        rent: Long = 0L,
        desc: String = ""
    ) = RemoteArticleItem(
        articleNo = articleNo,
        articleName = "테스트단지",
        tradeTypeCode = trade,
        tradeTypeName = if (trade == "A1") "매매" else if (trade == "B1") "전세" else "월세",
        areaNo = "1",
        areaName = "84A㎡",
        supplyArea = 112.0,
        exclusiveArea = 84.9,
        buildingName = dong,
        floorInfo = floor,
        direction = "남향",
        dealOrWarrantPrc = price.toString(),
        priceManwon = price,
        rentPrc = if (rent > 0) rent.toString() else "",
        rentPriceManwon = rent,
        articleConfirmYmd = "20261110",
        articleFeatureDesc = desc,
        tagList = emptyList(),
        realtorName = realtor,
        sameAddrCnt = sameAddrCnt,
        sameAddrMaxPrc = sameAddrMax,
        sameAddrMinPrc = sameAddrMin
    )

    private fun build(
        date: String,
        ads: List<RemoteArticleItem>,
        previous: SyncSnapshotBuilder.Result? = null,
        removedPool: List<ArticleSnapshotEntity> = emptyList()
    ) = SyncSnapshotBuilder.build(
        complexNo = complexNo,
        todayStr = date,
        pyeongList = pyeongs,
        remoteArticles = ads,
        previousActiveArticles = previous?.articleEntities.orEmpty().filter { it.isActive },
        recentRemovedPool = removedPool,
        hasEarlierSnapshot = previous != null,
        syncedAt = 0L
    )

    private fun SyncSnapshotBuilder.Result.byNo() = articleEntities.associateBy { it.articleNo }
    private fun SyncSnapshotBuilder.Result.units() = ListingUnit.fromArticles(articleEntities)
    private fun SyncSnapshotBuilder.Result.removed() =
        articleEntities.filter { it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED }

    private fun alerts(result: SyncSnapshotBuilder.Result) =
        ListingAlertEvaluator.evaluate(result.units(), AlertSettings())

    @Test
    fun cheaperAdAddedByAnotherBroker_isUnitPriceDown() {
        val day1 = build("2026-11-09", listOf(ad("1001", 100000L, "가공인")))
        val day2 = build(
            "2026-11-10",
            listOf(
                ad("1001", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "9억 5,000", sameAddrMax = "10억"),
                ad("1002", 95000L, "나공인", sameAddrCnt = 2, sameAddrMin = "9억 5,000", sameAddrMax = "10억")
            ),
            previous = day1
        )

        // 광고 단위로는 "유지"와 "광고 추가"일 뿐
        assertEquals(ArticleSnapshotEntity.CHANGE_UNCHANGED, day2.byNo().getValue("1001").changeStatus)
        assertEquals(ArticleSnapshotEntity.CHANGE_AD_ADDED, day2.byNo().getValue("1002").changeStatus)

        // 세대로는 최저 호가가 10억 → 9억 5,000 으로 내려감
        val unit = day2.units().single()
        assertEquals(ArticleSnapshotEntity.CHANGE_PRICE_DOWN, unit.status)
        assertEquals(-5000L, unit.priceDiffManwon)
        assertEquals(95000L, unit.minPriceManwon)
        assertEquals(1, day2.total.priceChangedCount)

        val alert = alerts(day2).single()
        assertEquals(ListingAlert.Kind.PRICE_DOWN, alert.kind)
        assertTrue(alert.text, alert.text.contains("9억 5,000") && alert.text.contains("▼5,000만"))

        // 같은 세대의 모든 광고에 같은 세대 상태가 기록됨
        assertTrue(day2.articleEntities.all { it.unitChangeStatus == ArticleSnapshotEntity.CHANGE_PRICE_DOWN })
        assertTrue(day2.articleEntities.all { it.unitPriceDiffManwon == -5000L })
    }

    @Test
    fun higherPricedAdLoweredWithoutChangingLowestAsk_isUnchangedForTheUnit() {
        val day1 = build(
            "2026-11-09",
            listOf(
                ad("1001", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 5,000"),
                ad("1002", 105000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 5,000")
            )
        )
        val day2 = build(
            "2026-11-10",
            listOf(
                ad("1001", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 3,000"),
                ad("1002", 103000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 3,000")
            ),
            previous = day1
        )

        assertEquals("그 광고 자체는 인하", ArticleSnapshotEntity.CHANGE_PRICE_DOWN, day2.byNo().getValue("1002").changeStatus)
        val unit = day2.units().single()
        assertEquals("세대 최저 호가는 10억 그대로", ArticleSnapshotEntity.CHANGE_UNCHANGED, unit.status)
        assertEquals(0L, unit.priceDiffManwon)
        assertEquals(0, day2.total.priceChangedCount)
        assertTrue(alerts(day2).isEmpty())
    }

    @Test
    fun cheapestAdWithdrawn_isUnitPriceUp() {
        val day1 = build(
            "2026-11-09",
            listOf(
                ad("1001", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 5,000"),
                ad("1002", 105000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 5,000")
            )
        )
        val day2 = build("2026-11-10", listOf(ad("1002", 105000L, "나공인")), previous = day1)

        val unit = day2.units().single()
        assertEquals(ArticleSnapshotEntity.CHANGE_PRICE_UP, unit.status)
        assertEquals(5000L, unit.priceDiffManwon)
        assertEquals(1, day2.total.priceChangedCount)
        assertEquals(0, day2.total.removedArticleCount)

        // 내려간 광고 기록에도 세대의 오늘 상태가 남음
        val withdrawn = day2.byNo().getValue("1001")
        assertEquals(ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN, withdrawn.changeStatus)
        assertEquals(ArticleSnapshotEntity.CHANGE_PRICE_UP, withdrawn.unitChangeStatus)
    }

    @Test
    fun unitRepostedUnderNewNumber_isRelistedWithLowestAskComparison() {
        val day1 = build("2026-11-09", listOf(ad("1001", 100000L, "가공인", desc = "올수리 입주협의")))

        val samePrice = build(
            "2026-11-10",
            listOf(ad("1002", 100000L, "가공인", desc = "올수리 입주협의")),
            previous = day1
        )
        assertEquals(ArticleSnapshotEntity.CHANGE_RELISTED, samePrice.units().single().status)
        assertEquals(0, samePrice.total.removedArticleCount)
        assertEquals(1, samePrice.total.relistedArticleCount)

        val lowered = build(
            "2026-11-10",
            listOf(ad("1002", 98000L, "가공인", desc = "올수리 입주협의")),
            previous = day1
        )
        val unit = lowered.units().single()
        assertEquals(ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN, unit.status)
        assertEquals(-2000L, unit.priceDiffManwon)
        assertEquals("재등록 정보는 다시 올라온 광고에서 가져옴", "1001", unit.statusArticle.previousArticleNo)
        assertEquals(ListingAlert.Kind.PRICE_DOWN, alerts(lowered).single().kind)
    }

    @Test
    fun oneBrokerRepostingWhileAnotherAdContinues_isNotARelistedUnit() {
        val day1 = build(
            "2026-11-09",
            listOf(
                ad("1001", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억"),
                ad("1002", 100000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억")
            )
        )
        val day2 = build(
            "2026-11-10",
            listOf(
                ad("1001", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억"),
                ad("1003", 100000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억")
            ),
            previous = day1
        )

        val unit = day2.units().single()
        assertEquals(ArticleSnapshotEntity.CHANGE_UNCHANGED, unit.status)
        assertEquals(0, day2.total.relistedArticleCount)
        assertEquals(0, day2.total.newArticleCount)
        assertEquals(0, day2.total.removedArticleCount)
    }

    @Test
    fun unitReturningAfterRemoval_isComparedWithItsPriceWhenItEnded() {
        val day1 = build("2026-11-08", listOf(ad("1001", 100000L, "가공인", desc = "올수리 입주협의")))
        val day2 = build("2026-11-09", emptyList(), previous = day1)
        assertEquals(1, day2.total.removedArticleCount)
        assertEquals(ArticleSnapshotEntity.CHANGE_REMOVED, day2.removed().single().unitChangeStatus)

        val day3 = build(
            "2026-11-10",
            listOf(ad("1002", 98000L, "가공인", desc = "올수리 입주협의")),
            previous = day2,
            removedPool = day2.removed()
        )

        val unit = day3.units().single()
        assertEquals(ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN, unit.status)
        assertEquals(-2000L, unit.priceDiffManwon)
        assertEquals("종료 전의 세대로 이어짐", day1.articleEntities.single().unitId, unit.unitId)
        assertEquals(0, day3.total.newArticleCount)
        assertEquals(1, day3.total.relistedArticleCount)
    }

    @Test
    fun sameArticleNumberComingBack_isLinkedWithoutSimilarityCheck() {
        val listing = ad("1001", 100000L, "가공인", desc = "올수리 입주협의")
        val other = ad("2001", 90000L, "나공인", dong = "102동", floor = "5/20")
        val day1 = build("2026-11-08", listOf(listing, other))
        // 어느 날 수집에서 빠졌다가(일시 미노출 또는 수집 누락)
        val day2 = build("2026-11-09", listOf(other), previous = day1)
        assertEquals(1, day2.removed().size)

        // 같은 매물번호로 돌아옴. 호가·설명이 크게 달라 유사도 기준으로는 다른 매물로 보일 조건
        val back = ad("1001", 85000L, "다공인", desc = "급매 가격조정")
        val day3 = build("2026-11-10", listOf(back, other), previous = day2, removedPool = day2.removed())

        val record = day3.byNo().getValue("1001")
        assertEquals(ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN, record.changeStatus)
        assertEquals("이전 매물번호가 자기 번호와 같으면 같은 광고가 다시 노출된 것", "1001", record.previousArticleNo)
        assertEquals("새 번호로 다시 올린 것이 아니므로 횟수는 그대로", 0, record.relistCount)
        assertEquals(100000L, record.previousPriceManwon)
        assertEquals(-15000L, record.priceDiffManwon)
        assertEquals(day1.byNo().getValue("1001").unitId, record.unitId)
        assertEquals(0, day3.total.newArticleCount)
    }

    @Test
    fun monthlyRentUnit_lowerRentFromAnotherBrokerWithSameDeposit_isPriceDown() {
        val day1 = build("2026-11-09", listOf(ad("5001", 10000L, "가공인", trade = "B2", rent = 200L)))
        val day2 = build(
            "2026-11-10",
            listOf(
                ad("5001", 10000L, "가공인", trade = "B2", rent = 200L, sameAddrCnt = 2, sameAddrMin = "1억", sameAddrMax = "1억"),
                ad("5002", 10000L, "나공인", trade = "B2", rent = 180L, sameAddrCnt = 2, sameAddrMin = "1억", sameAddrMax = "1억")
            ),
            previous = day1
        )

        val unit = day2.units().single()
        assertEquals(ArticleSnapshotEntity.CHANGE_PRICE_DOWN, unit.status)
        assertEquals("보증금이 같으면 월세 변동액", -20L, unit.priceDiffManwon)
    }

    @Test
    fun firstSnapshot_marksEveryUnitUnchanged() {
        val day1 = build(
            "2026-11-09",
            listOf(ad("1001", 100000L, "가공인"), ad("2001", 90000L, "나공인", dong = "102동", floor = "5/20"))
        )

        assertTrue(day1.units().all { it.status == ArticleSnapshotEntity.CHANGE_UNCHANGED })
        assertTrue(day1.articleEntities.all { it.unitChangeStatus == ArticleSnapshotEntity.CHANGE_UNCHANGED })
        assertTrue(alerts(day1).isEmpty())
    }

    @Test
    fun recommendedOrder_putsChangedUnitsFirstThenLowestPrice() {
        val day1 = build(
            "2026-11-09",
            listOf(
                ad("1001", 100000L, "가공인"),
                ad("2001", 90000L, "나공인", dong = "102동", floor = "5/20"),
                ad("3001", 80000L, "다공인", dong = "103동", floor = "7/20")
            )
        )
        val day2 = build(
            "2026-11-10",
            listOf(
                ad("1001", 97000L, "가공인"),
                ad("2001", 90000L, "나공인", dong = "102동", floor = "5/20"),
                ad("3001", 80000L, "다공인", dong = "103동", floor = "7/20"),
                ad("4001", 120000L, "라공인", dong = "104동", floor = "9/20")
            ),
            previous = day1
        )

        val order = day2.units().map { it.representative.articleNo to it.status }
        assertEquals(
            listOf(
                "4001" to ArticleSnapshotEntity.CHANGE_NEW,
                "1001" to ArticleSnapshotEntity.CHANGE_PRICE_DOWN,
                "3001" to ArticleSnapshotEntity.CHANGE_UNCHANGED,
                "2001" to ArticleSnapshotEntity.CHANGE_UNCHANGED
            ),
            order
        )
    }
}
