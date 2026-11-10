package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.repository.SyncSnapshotBuilder
import com.naverland.tracker.util.ArticleIdentityMatcher
import com.naverland.tracker.util.ListingUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 중복 매물(같은 세대를 여러 중개사가 올린 광고) 처리와 세대 기준 통계 검증.
 * 값은 모두 테스트용 가상 데이터입니다.
 */
class ListingUnitAndSnapshotTest {

    private val complexNo = "999001"
    private val pyeongs = listOf(ComplexPyeongInfo("1", "84A㎡", 112.0, 84.9, "34평"))

    private fun ad(
        articleNo: String,
        dong: String,
        floor: String,
        price: Long,
        realtor: String,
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
        previous: List<ArticleSnapshotEntity> = emptyList()
    ) = SyncSnapshotBuilder.build(
        complexNo = complexNo,
        todayStr = date,
        pyeongList = pyeongs,
        remoteArticles = ads,
        previousActiveArticles = previous.filter { it.isActive },
        recentRemovedPool = emptyList(),
        syncedAt = 0L
    )

    @Test
    fun duplicateAdsOfSameUnit_areCountedOnce() {
        val day1 = build(
            "2026-11-09",
            listOf(
                // 같은 세대를 중개사 두 곳이 올림
                ad("1001", "101동", "10/20", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억"),
                ad("1002", "101동", "10/20", 100000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억"),
                // 다른 세대
                ad("2001", "102동", "5/20", 90000L, "다공인")
            )
        )

        assertEquals("세대 기준 매매 2건", 2, day1.total.dealCount)
        assertEquals("광고는 3개", 3, day1.total.totalAdCount)
        assertEquals(90000L, day1.total.dealMinPriceManwon)
        assertEquals(100000L, day1.total.dealMaxPriceManwon)

        val byNo = day1.articleEntities.associateBy { it.articleNo }
        assertEquals(byNo.getValue("1001").unitId, byNo.getValue("1002").unitId)
        assertFalse(byNo.getValue("1001").unitId == byNo.getValue("2001").unitId)
    }

    @Test
    fun brokerChurnWithinUnit_isNotNewOrRemoved_butRealChangesAre() {
        val day1 = build(
            "2026-11-09",
            listOf(
                ad("1001", "101동", "10/20", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억"),
                ad("1002", "101동", "10/20", 100000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억"),
                ad("2001", "102동", "5/20", 90000L, "다공인")
            )
        )

        val day2 = build(
            "2026-11-10",
            listOf(
                // 세대 A: 가공인 광고는 유지, 나공인 광고(1002)는 내려가고 라공인이 다른 호가로 새 광고(1003)를 올림
                ad("1001", "101동", "10/20", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "11억 5,000"),
                ad("1003", "101동", "10/20", 115000L, "라공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "11억 5,000"),
                // 세대 B(2001)는 사라지고, 새 세대 C 가 등장
                ad("3001", "103동", "7/20", 80000L, "마공인")
            ),
            previous = day1.articleEntities
        )

        val byNo = day2.articleEntities.associateBy { it.articleNo }
        val unitA = byNo.getValue("1001").unitId

        // 같은 세대에 광고만 추가/내림 → 세대 기준 신규·종료가 아님
        assertEquals(ArticleSnapshotEntity.CHANGE_UNCHANGED, byNo.getValue("1001").changeStatus)
        assertEquals(ArticleSnapshotEntity.CHANGE_AD_ADDED, byNo.getValue("1003").changeStatus)
        assertEquals(unitA, byNo.getValue("1003").unitId)
        assertEquals(ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN, byNo.getValue("1002").changeStatus)
        assertEquals(unitA, byNo.getValue("1002").unitId)

        // 실제 변화
        assertEquals(ArticleSnapshotEntity.CHANGE_REMOVED, byNo.getValue("2001").changeStatus)
        assertEquals(ArticleSnapshotEntity.CHANGE_NEW, byNo.getValue("3001").changeStatus)

        assertEquals(2, day2.total.dealCount)
        assertEquals(3, day2.total.totalAdCount)
        assertEquals(1, day2.total.newArticleCount)
        assertEquals(1, day2.total.removedArticleCount)
        assertEquals(80000L, day2.total.dealMinPriceManwon)

        // 화면용 세대 목록: 노출 중 2세대 + 종료 1세대, 광고 내림 기록은 카드로 나오지 않음
        val units = ListingUnit.fromArticles(day2.articleEntities)
        assertEquals(3, units.size)
        val cardA = units.first { it.unitId == unitA }
        assertEquals(2, cardA.adCount)
        assertEquals(100000L, cardA.minPriceManwon)
        assertEquals(115000L, cardA.maxPriceManwon)
        assertEquals("대표 광고는 최저 호가", "1001", cardA.representative.articleNo)
        assertEquals(ArticleSnapshotEntity.CHANGE_UNCHANGED, cardA.status)
        assertEquals(1, units.count { it.isRemoved })
        assertEquals(1, units.count { it.status == ArticleSnapshotEntity.CHANGE_NEW })
    }

    @Test
    fun monthlyRentChangeWithSameDeposit_isDetectedAsPriceChange() {
        val day1 = build(
            "2026-11-09",
            listOf(ad("5001", "101동", "3/20", 10000L, "가공인", trade = "B2", rent = 180L))
        )
        val day2 = build(
            "2026-11-10",
            listOf(ad("5001", "101동", "3/20", 10000L, "가공인", trade = "B2", rent = 170L)),
            previous = day1.articleEntities
        )

        val entity = day2.articleEntities.single()
        assertEquals(ArticleSnapshotEntity.CHANGE_PRICE_DOWN, entity.changeStatus)
        assertEquals("보증금이 같으면 월세 차액을 기록", -10L, entity.priceDiffManwon)
        assertEquals(1, day2.total.priceChangedCount)
    }

    @Test
    fun sameFloorNeighbourWithDifferentPriceAndBroker_isNotTreatedAsRelisted() {
        val day1 = build(
            "2026-11-09",
            listOf(ad("7001", "101동", "10/20", 100000L, "가공인", desc = "올수리 입주협의"))
        )
        // 같은 동·층·평형·향이지만 호가가 5% 다르고 중개사·설명도 다른 광고 → 옆 세대일 수 있으므로 신규로 봄
        val day2 = build(
            "2026-11-10",
            listOf(ad("7002", "101동", "10/20", 105000L, "나공인", desc = "세입자 거주중 갭투자")),
            previous = day1.articleEntities
        )

        val byNo = day2.articleEntities.associateBy { it.articleNo }
        assertEquals(ArticleSnapshotEntity.CHANGE_NEW, byNo.getValue("7002").changeStatus)
        assertEquals(ArticleSnapshotEntity.CHANGE_REMOVED, byNo.getValue("7001").changeStatus)
    }

    @Test
    fun firstFloorConflictCheck_doesNotMatchInsideOtherFloorNumbers() {
        assertFalse(
            "'11층'은 1층 표기가 아님",
            ArticleIdentityMatcher.hasConflictingUnitAttributes("11층 남향 로얄층", "탑층 조망 좋음")
        )
        assertFalse(ArticleIdentityMatcher.hasConflictingUnitAttributes("21층 고층", "최상층 펜트"))
        assertTrue(ArticleIdentityMatcher.hasConflictingUnitAttributes("1층 필로티 위", "탑층 조망 좋음"))
    }
}
