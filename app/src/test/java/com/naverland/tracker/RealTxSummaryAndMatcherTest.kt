package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.util.RealTransactionSummary
import com.naverland.tracker.util.RealTxListingMatcher
import com.naverland.tracker.util.RealTxListingMatcher.MatchConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealTxSummaryAndMatcherTest {

    private val pyeongs = listOf(
        ComplexPyeongInfo(areaNo = "1", areaName = "114A㎡", supplyAreaDouble = 114.1, exclusiveAreaDouble = 84.95, pyeongText = "34평"),
        ComplexPyeongInfo(areaNo = "2", areaName = "114B㎡", supplyAreaDouble = 114.3, exclusiveAreaDouble = 84.97, pyeongText = "34평"),
        ComplexPyeongInfo(areaNo = "3", areaName = "114C㎡", supplyAreaDouble = 114.5, exclusiveAreaDouble = 84.99, pyeongText = "34평"),
        ComplexPyeongInfo(areaNo = "4", areaName = "81C㎡", supplyAreaDouble = 81.4, exclusiveAreaDouble = 59.98, pyeongText = "25평")
    )

    private fun tx(
        id: Long = 0L,
        tradeTypeCode: String = "A1",
        areaNo: String = "3",
        areaName: String = "114C㎡",
        year: Int = 2026,
        month: Int = 12,
        day: Int = 2,
        dealPrice: Long = 158_500L,
        monthlyRent: Long = 0L,
        formattedPrice: String = "",
        floor: String = "15층",
        buildingName: String = ""
    ) = RealTransactionEntity(
        id = id,
        complexNo = "162257",
        tradeTypeCode = tradeTypeCode,
        tradeTypeName = when (tradeTypeCode) {
            "B1" -> "전세"
            "B2" -> "월세"
            else -> "매매"
        },
        areaNo = areaNo,
        areaName = areaName,
        exclusiveArea = 84.99,
        buildingName = buildingName,
        tradeYear = year,
        tradeMonth = month,
        tradeDate = day,
        formattedDate = String.format("%04d.%02d.%02d", year, month, day),
        dealPriceManwon = dealPrice,
        monthlyRentManwon = monthlyRent,
        formattedPrice = formattedPrice,
        floor = floor
    )

    private fun snapshot(
        date: String,
        articleNo: String,
        unitId: String,
        tradeTypeCode: String = "A1",
        areaNo: String = "3",
        areaName: String = "114C㎡",
        buildingName: String = "104동",
        floorInfo: String = "15/29",
        isExactFloor: Boolean = true,
        priceManwon: Long = 160_000L,
        rentPriceManwon: Long = 0L,
        changeStatus: String = ArticleSnapshotEntity.CHANGE_REMOVED
    ) = ArticleSnapshotEntity(
        complexNo = "162257",
        date = date,
        articleNo = articleNo,
        unitId = unitId,
        isExactFloor = isExactFloor,
        articleName = "e편한세상구성역플랫폼시티",
        tradeTypeCode = tradeTypeCode,
        tradeTypeName = when (tradeTypeCode) {
            "B1" -> "전세"
            "B2" -> "월세"
            else -> "매매"
        },
        areaNo = areaNo,
        areaName = areaName,
        supplyArea = 114.5,
        exclusiveArea = 84.99,
        buildingName = buildingName,
        floorInfo = floorInfo,
        direction = "남동향",
        dealOrWarrantPrc = "16억",
        priceManwon = priceManwon,
        rentPriceManwon = rentPriceManwon,
        changeStatus = changeStatus,
        unitChangeStatus = changeStatus
    )

    @Test
    fun `전세 실거래 선택 시 전세 보증금 기준으로 최근 전세가와 최고 전세가를 계산한다`() {
        val leases = listOf(
            tx(id = 1, tradeTypeCode = "B1", areaNo = "2", areaName = "114B㎡", day = 11, dealPrice = 78_000L, formattedPrice = "7억 8,000", floor = "4층"),
            tx(id = 2, tradeTypeCode = "B1", areaNo = "1", areaName = "114A㎡", day = 3, dealPrice = 68_250L, formattedPrice = "6억 8,250", floor = "17층"),
            tx(id = 3, tradeTypeCode = "B1", areaNo = "1", areaName = "114A㎡", day = 1, dealPrice = 80_000L, formattedPrice = "8억", floor = "12층")
        )

        val summary = RealTransactionSummary.summarize(leases, selectedTradeType = "B1")
        assertEquals("B1", summary.effectiveTradeTypeCode)
        assertEquals("최근 전세가", summary.latestLabel)
        assertEquals("7억 8,000", summary.latestPriceText)
        assertEquals("최고 전세가", summary.maxLabel)
        assertEquals("8억", summary.maxPriceText)
        assertEquals("2026.12.11", summary.latestDateText)
    }

    @Test
    fun `월세 실거래 선택 시 최근 월세가와 최고 월세 거래를 표시한다`() {
        val rents = listOf(
            tx(id = 1, tradeTypeCode = "B2", month = 12, day = 5, dealPrice = 10_000L, monthlyRent = 195L, formattedPrice = "1억/195", floor = "1층"),
            tx(id = 2, tradeTypeCode = "B2", month = 11, day = 4, dealPrice = 50_000L, monthlyRent = 100L, formattedPrice = "5억/100", floor = "1층"),
            tx(id = 3, tradeTypeCode = "B2", month = 10, day = 14, dealPrice = 10_000L, monthlyRent = 310L, formattedPrice = "1억/310", floor = "28층")
        )

        val summary = RealTransactionSummary.summarize(rents, selectedTradeType = "B2")
        assertEquals("B2", summary.effectiveTradeTypeCode)
        assertEquals("최근 월세가", summary.latestLabel)
        assertEquals("1억/195", summary.latestPriceText)
        assertEquals("최고 월세 거래", summary.maxLabel)
        assertEquals("1억/310", summary.maxPriceText)
        assertEquals("2026.12.05", summary.latestDateText)
    }

    @Test
    fun `전체 거래유형 선택 시 매매가 있으면 매매 기준으로 요약하고 매매가 없으면 전세로 대체한다`() {
        val mixed = listOf(
            tx(id = 1, tradeTypeCode = "B1", month = 12, day = 11, dealPrice = 78_000L),
            tx(id = 2, tradeTypeCode = "A1", month = 12, day = 2, dealPrice = 158_500L)
        )
        val mixedSummary = RealTransactionSummary.summarize(mixed, selectedTradeType = "ALL")
        assertEquals("A1", mixedSummary.effectiveTradeTypeCode)
        assertEquals("최근 매매가", mixedSummary.latestLabel)
        assertEquals("15억 8,500", mixedSummary.latestPriceText)
        assertEquals("2026.12.11", mixedSummary.latestDateText)

        val leaseOnly = mixed.filter { it.tradeTypeCode == "B1" }
        val fallbackSummary = RealTransactionSummary.summarize(leaseOnly, selectedTradeType = "ALL")
        assertEquals("B1", fallbackSummary.effectiveTradeTypeCode)
        assertEquals("7억 8,000", fallbackSummary.latestPriceText)
    }

    @Test
    fun `계약 직후 노출 종료된 동일 타입 구체 층수 매물을 유력 실거래 매물로 추론한다`() {
        val dealTx = tx(
            id = 101L,
            tradeTypeCode = "A1",
            areaNo = "3",
            areaName = "114C㎡",
            year = 2026,
            month = 12,
            day = 2,
            dealPrice = 158_500L,
            formattedPrice = "15억 8,500",
            floor = "15층"
        )
        val removed = listOf(
            // 다른 세부 타입(114A) 15층 매물은 혼입되면 안 됨
            snapshot(
                date = "2026-12-03",
                articleNo = "A_OTHER_TYPE",
                unitId = "U_114A_15F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "101동",
                floorInfo = "15/29",
                priceManwon = 159_000L
            ),
            // 실제 거래된 114C 15층 매물 (호가 16억 -> 15억 8,500 거래 후 다음날 광고 종료)
            snapshot(
                date = "2026-12-03",
                articleNo = "A_TARGET",
                unitId = "U_114C_15F",
                areaNo = "3",
                areaName = "114C㎡",
                buildingName = "104동",
                floorInfo = "15/29",
                priceManwon = 160_000L
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = removed,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )

        val match = report.byTxKey[RealTxListingMatcher.transactionKey(dealTx)]
        assertNotNull(match)
        assertEquals("U_114C_15F", match!!.primary.unit.unitId)
        assertEquals(MatchConfidence.HIGH, match.primary.confidence)
        assertEquals(-1_500L, match.primary.priceDiffFromAskManwon)
        assertTrue(match.alternatives.isEmpty())

        // 노출 종료 매물 카드용 역방향 매핑도 생성되어야 함
        val reverse = report.byUnitId["U_114C_15F"]
        assertNotNull(reverse)
        assertEquals(158_500L, reverse!!.transaction.dealPriceManwon)
    }

    @Test
    fun `동일 평형과 층 거래가 두 달 간격으로 2건 있을 때 최근 종료 매물은 시점이 맞는 거래 1건에만 배정된다`() {
        val novTx = tx(id = 1L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 157_000L, floor = "3층")
        val sepTx = tx(id = 2L, areaNo = "1", areaName = "114A㎡", month = 9, day = 23, dealPrice = 157_000L, floor = "3층")

        val removed = listOf(
            snapshot(
                date = "2026-11-28",
                articleNo = "A_NOV",
                unitId = "U_105_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "105동",
                floorInfo = "3/29",
                priceManwon = 160_000L
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(novTx, sepTx),
            removedArticles = removed,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )

        assertNotNull(report.byTxKey["ID_1"])
        assertNull(report.byTxKey["ID_2"])
    }

    @Test
    fun `비노출 층수 매물끼리 경합할 때 공시가격 동호수 구조로 불가능한 동을 배제한다`() {
        val dealTx = tx(id = 10L, areaNo = "3", areaName = "114C㎡", month = 12, day = 2, dealPrice = 158_500L, floor = "15층")
        val removed = listOf(
            snapshot(
                date = "2026-12-03",
                articleNo = "A_101",
                unitId = "U_101_MID",
                areaNo = "3",
                areaName = "114C㎡",
                buildingName = "101동",
                floorInfo = "중/25",
                isExactFloor = false,
                priceManwon = 160_000L
            ),
            snapshot(
                date = "2026-12-03",
                articleNo = "A_104",
                unitId = "U_104_MID",
                areaNo = "3",
                areaName = "114C㎡",
                buildingName = "104동",
                floorInfo = "중/29",
                isExactFloor = false,
                priceManwon = 160_000L
            )
        )

        // 101동은 공시가격이 5세대 이상 수집되었으나 114A(areaNo=1)만 있고, 114C(areaNo=3) 15층은 104동에만 존재
        val officialPrices = (1..6).map { floor ->
            OfficialPriceEntity(
                complexNo = "162257",
                baseYear = 2026,
                areaNo = "1",
                areaName = "114A㎡",
                dongName = "101동",
                hoName = "${floor * 100 + 1}호",
                officialPriceManwon = 100_000L
            )
        } + listOf(
            OfficialPriceEntity(
                complexNo = "162257",
                baseYear = 2026,
                areaNo = "3",
                areaName = "114C㎡",
                dongName = "104동",
                hoName = "1502호",
                officialPriceManwon = 110_000L
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = removed,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            officialPrices = officialPrices
        )

        val match = report.byTxKey["ID_10"]
        assertNotNull(match)
        assertEquals("U_104_MID", match!!.primary.unit.unitId)
        assertFalse(match.alternatives.any { it.unit.unitId == "U_101_MID" })
    }

    @Test
    fun `일시 종료되었다가 최신 수집일에 다시 노출 중인 세대는 종료 매물로 오인하지 않는다`() {
        val dealTx = tx(id = 20L, areaNo = "3", areaName = "114C㎡", month = 11, day = 10, dealPrice = 158_000L, floor = "15층")
        val removedEarlier = listOf(
            snapshot(
                date = "2026-11-11",
                articleNo = "A_OLD",
                unitId = "U_RELISTED",
                buildingName = "104동",
                floorInfo = "15/29",
                priceManwon = 160_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_REMOVED
            )
        )
        // 12월 17일 현재 동일 unitId 로 여전히 노출 중 -> 11월 10일 계약으로 팔려 나간 집이 아님
        val activeToday = listOf(
            snapshot(
                date = "2026-12-17",
                articleNo = "A_NEW",
                unitId = "U_RELISTED",
                buildingName = "104동",
                floorInfo = "15/29",
                priceManwon = 160_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_UNCHANGED
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = removedEarlier,
            latestArticles = activeToday,
            pyeongs = pyeongs
        )

        // 11월 10일 계약일로부터 최신 활성일(12월 17일)은 37일 경과해 활성 후보 기준(30일 이내)도 초과하므로 매칭 제외
        assertNull(report.byTxKey["ID_20"])
    }
}
