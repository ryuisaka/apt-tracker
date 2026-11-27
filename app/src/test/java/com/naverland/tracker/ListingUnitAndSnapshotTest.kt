package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.repository.SyncSnapshotBuilder
import com.naverland.tracker.util.ArticleIdentityMatcher
import com.naverland.tracker.util.ListingUnit
import com.naverland.tracker.util.TradeStats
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
        desc: String = "",
        direction: String = "남향"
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
        direction = direction,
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
        previous: List<ArticleSnapshotEntity> = emptyList(),
        // 직전 기록을 넘기면 이전 날짜의 수집이 있었던 것으로 봅니다.
        hasEarlierSnapshot: Boolean = previous.isNotEmpty()
    ) = SyncSnapshotBuilder.build(
        complexNo = complexNo,
        todayStr = date,
        pyeongList = pyeongs,
        remoteArticles = ads,
        previousActiveArticles = previous.filter { it.isActive },
        recentRemovedPool = emptyList(),
        hasEarlierSnapshot = hasEarlierSnapshot,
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
    fun firstListingInComplexThatHadNoListings_isNew() {
        // 등록 후 매물이 한 건도 없던 단지: 광고 기록은 없지만 수집 자체는 성공했던 상태
        val day1 = build("2026-11-09", emptyList())
        assertTrue(day1.articleEntities.isEmpty())

        val day2 = build(
            "2026-11-10",
            listOf(ad("1001", "101동", "10/20", 100000L, "가공인")),
            previous = day1.articleEntities,
            hasEarlierSnapshot = true
        )
        assertEquals(ArticleSnapshotEntity.CHANGE_NEW, day2.articleEntities.single().changeStatus)
        assertEquals(1, day2.total.newArticleCount)
        assertEquals(1, ListingUnit.fromArticles(day2.articleEntities).count { it.status == ArticleSnapshotEntity.CHANGE_NEW })
    }

    @Test
    fun veryFirstSync_recordsExistingListingsAsUnchanged_evenWhenRepeatedTheSameDay() {
        // 단지를 처음 등록한 날은 비교할 이전 기록이 없으므로, 같은 날 몇 번을 수집해도 "신규"로 세지 않음
        val first = build("2026-11-09", listOf(ad("1001", "101동", "10/20", 100000L, "가공인")))
        val again = build(
            "2026-11-09",
            listOf(
                ad("1001", "101동", "10/20", 100000L, "가공인"),
                ad("2001", "102동", "5/20", 90000L, "나공인")
            ),
            hasEarlierSnapshot = false
        )

        assertEquals(ArticleSnapshotEntity.CHANGE_UNCHANGED, first.articleEntities.single().changeStatus)
        assertTrue(again.articleEntities.all { it.changeStatus == ArticleSnapshotEntity.CHANGE_UNCHANGED })
        assertEquals(0, again.total.newArticleCount)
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
    fun monthlyRentMinimums_areTakenAcrossAllAdsOfTheUnit() {
        // 한 세대를 보증금 1억/월 200 과 보증금 5억/월 50 두 조건으로 올린 경우
        val day = build(
            "2026-11-10",
            listOf(
                ad("5001", "101동", "3/20", 10000L, "가공인", sameAddrCnt = 2, sameAddrMin = "1억", sameAddrMax = "5억", trade = "B2", rent = 200L),
                ad("5002", "101동", "3/20", 50000L, "나공인", sameAddrCnt = 2, sameAddrMin = "1억", sameAddrMax = "5억", trade = "B2", rent = 50L)
            )
        )

        assertEquals(1, day.total.rentCount)
        assertEquals("보증금 최저", 10000L, day.total.rentMinDepositManwon)
        assertEquals("월세 최저는 대표 광고가 아니라 세대의 모든 광고에서 구함", 50L, day.total.rentMinMonthlyManwon)

        // 화면 요약도 저장된 일별 기록과 같은 계산을 사용
        val stats = TradeStats.ofUnits(ListingUnit.fromArticles(day.articleEntities).filter { !it.isRemoved })
        assertEquals(day.total.rentCount, stats.rentCount)
        assertEquals(day.total.rentMinDepositManwon, stats.rentMinDepositManwon)
        assertEquals(day.total.rentMinMonthlyManwon, stats.rentMinMonthlyManwon)
        assertEquals(day.total.totalAdCount, stats.adCount)
    }

    @Test
    fun screenStats_matchStoredDailySnapshot() {
        val day = build(
            "2026-11-10",
            listOf(
                ad("1001", "101동", "10/20", 100000L, "가공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 5,000"),
                ad("1002", "101동", "10/20", 105000L, "나공인", sameAddrCnt = 2, sameAddrMin = "10억", sameAddrMax = "10억 5,000"),
                ad("2001", "102동", "5/20", 90000L, "다공인"),
                ad("3001", "102동", "7/20", 60000L, "다공인", trade = "B1")
            )
        )
        val units = ListingUnit.fromArticles(day.articleEntities).filter { !it.isRemoved }

        val all = TradeStats.ofUnits(units)
        assertEquals(day.total.dealCount, all.dealCount)
        assertEquals(day.total.leaseCount, all.leaseCount)
        assertEquals(day.total.dealMinPriceManwon, all.dealMinPriceManwon)
        assertEquals(day.total.dealMaxPriceManwon, all.dealMaxPriceManwon)
        assertEquals(day.total.dealAvgPriceManwon, all.dealAvgPriceManwon)
        assertEquals(day.total.leaseMinPriceManwon, all.leaseMinPriceManwon)
        assertEquals(day.total.totalAdCount, all.adCount)

        // 동을 고르면 그 동의 세대만으로 계산됨
        val dong102 = TradeStats.ofUnits(units.filter { it.representative.buildingName == "102동" })
        assertEquals(1, dong102.dealCount)
        assertEquals(1, dong102.leaseCount)
        assertEquals(90000L, dong102.dealMinPriceManwon)
        assertEquals(90000L, dong102.dealMaxPriceManwon)
        assertEquals(2, dong102.adCount)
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

    @Test
    fun sameUnitWithDifferentBrokerDirectionOrMaskedFloor_isMergedIntoOneUnit() {
        val snapshot = build(
            "2026-11-10",
            listOf(
                // 사례 1: 양창형이라 중개사 3곳은 남서향, 1곳은 북서향으로 올린 동일 세대 (sameAddrCnt = 4)
                ad("101", "101동", "저/32", 157000L, "가공인", sameAddrCnt = 4, sameAddrMin = "15억 7,000", sameAddrMax = "15억 7,000", direction = "남서향"),
                ad("102", "101동", "저/32", 157000L, "나공인", sameAddrCnt = 4, sameAddrMin = "15억 7,000", sameAddrMax = "15억 7,000", direction = "북서향"),
                ad("103", "101동", "저/32", 157000L, "다공인", sameAddrCnt = 4, sameAddrMin = "15억 7,000", sameAddrMax = "15억 7,000", direction = "남서향"),
                ad("104", "101동", "저/32", 157000L, "라공인", sameAddrCnt = 4, sameAddrMin = "15억 7,000", sameAddrMax = "15억 7,000", direction = "남서향"),
                // 사례 2: 중개사 2곳은 남서향, 1곳은 남향으로 올린 동일 세대 (sameAddrCnt = 3)
                ad("201", "101동", "중/32", 170000L, "마공인", sameAddrCnt = 3, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남서향", desc = "전망좋은 입구동"),
                ad("202", "101동", "중/32", 170000L, "바공인", sameAddrCnt = 3, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남향", desc = ""),
                ad("203", "101동", "중/32", 170000L, "사공인", sameAddrCnt = 3, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남서향", desc = "양창구조 개방감굿"),
                // 사례 3: 중개사 3곳은 구체 층수(27/29), 1곳은 비노출 고층(고/29)으로 올린 동일 전세 세대 (sameAddrCnt = 4)
                ad("301", "106동", "고/29", 75000L, "아공인", sameAddrCnt = 4, sameAddrMin = "7억 5,000", sameAddrMax = "7억 5,000", trade = "B1", direction = "남동향", desc = ""),
                ad("302", "106동", "27/29", 75000L, "자공인", sameAddrCnt = 4, sameAddrMin = "7억 5,000", sameAddrMax = "7억 5,000", trade = "B1", direction = "남동향", desc = "구성역 역세권 풀옵션"),
                ad("303", "106동", "27/29", 75000L, "차공인", sameAddrCnt = 4, sameAddrMin = "7억 5,000", sameAddrMax = "7억 5,000", trade = "B1", direction = "남동향", desc = "수영장 부대시설"),
                ad("304", "106동", "27/29", 75000L, "카공인", sameAddrCnt = 4, sameAddrMin = "7억 5,000", sameAddrMax = "7억 5,000", trade = "B1", direction = "남동향", desc = "전망좋음")
            )
        )

        assertEquals("매매는 2세대로 집계되어야 함", 2, snapshot.total.dealCount)
        assertEquals("전세는 1세대로 집계되어야 함", 1, snapshot.total.leaseCount)
        assertEquals("전체 광고 수는 11개", 11, snapshot.total.totalAdCount)

        val units = ListingUnit.fromArticles(snapshot.articleEntities)
        assertEquals(3, units.size)

        val leaseUnit = units.single { it.representative.tradeTypeCode == "B1" }
        assertEquals(4, leaseUnit.adCount)
        assertTrue("구체 층수(27/29) 광고가 비노출 층수(고/29)보다 대표 광고로 우선 선택되어야 함", leaseUnit.representative.isExactFloor)
        assertEquals("27/29", leaseUnit.representative.floorInfo)
    }

    @Test
    fun differentUnitsWithSameAddrCntAndPrice_areNeverOverMerged() {
        val snapshot = build(
            "2026-11-10",
            listOf(
                // 코너 케이스 A: 둘 다 중층 대역이지만 구체 층수가 다른 두 세대 (12/32 vs 18/32)
                ad("401", "101동", "12/32", 160000L, "가공인", sameAddrCnt = 2, sameAddrMin = "16억", sameAddrMax = "16억"),
                ad("402", "101동", "18/32", 160000L, "나공인", sameAddrCnt = 2, sameAddrMin = "16억", sameAddrMax = "16억"),
                // 코너 케이스 B: 이미 정원(sameAddrCnt = 2)을 다 채운 남동향 1세대 + 남서향 1세대 (총 2세대, 광고 4개)
                ad("501", "102동", "중/32", 170000L, "다공인", sameAddrCnt = 2, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남동향"),
                ad("502", "102동", "중/32", 170000L, "라공인", sameAddrCnt = 2, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남동향"),
                ad("503", "102동", "중/32", 170000L, "마공인", sameAddrCnt = 2, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남서향"),
                ad("504", "102동", "중/32", 170000L, "바공인", sameAddrCnt = 2, sameAddrMin = "17억", sameAddrMax = "17억", direction = "남서향")
            )
        )

        assertEquals("과병합 없이 총 4세대로 분리되어야 함", 4, snapshot.total.dealCount)
        assertEquals(6, snapshot.total.totalAdCount)
    }
}
