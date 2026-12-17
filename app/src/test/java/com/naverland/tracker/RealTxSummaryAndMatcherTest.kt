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
        changeStatus: String = ArticleSnapshotEntity.CHANGE_REMOVED,
        articleConfirmYmd: String = "",
        articleFeatureDesc: String = ""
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
        articleConfirmYmd = articleConfirmYmd,
        articleFeatureDesc = articleFeatureDesc,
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
    fun `현재 노출 중인 활성 매물은 동일 평형과 층수 및 호가라도 실거래 매물로 매칭하지 않는다`() {
        // 사용자 실제 사례: 11월 27일 114A 3층 15억 7,000 실거래가 등재되었는데,
        // 12월 17일 현재까지 계속 매물로 나와 있는 103동 3/27층(호가 15억 6,000)이 매칭되면 안 됨
        val dealTx = tx(
            id = 30L,
            areaNo = "1",
            areaName = "114A㎡",
            year = 2026,
            month = 11,
            day = 27,
            dealPrice = 157_000L,
            formattedPrice = "15억 7,000",
            floor = "3층"
        )
        val activeToday = listOf(
            snapshot(
                date = "2026-12-17",
                articleNo = "A_103_3F",
                unitId = "U_103_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "103동",
                floorInfo = "3/27",
                priceManwon = 156_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_UNCHANGED
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = emptyList(),
            latestArticles = activeToday,
            pyeongs = pyeongs
        )

        assertNull(report.byTxKey["ID_30"])
    }

    @Test
    fun `일시 종료되었다가 최신 수집일에 동일 또는 새 unitId 로 다시 노출 중인 세대는 매칭에서 제외한다`() {
        val dealTx = tx(id = 20L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 157_000L, floor = "3층")
        val removedEarlier = listOf(
            snapshot(
                date = "2026-11-28",
                articleNo = "A_OLD",
                unitId = "U_OLD_103_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "103동",
                floorInfo = "3/27",
                priceManwon = 158_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_REMOVED
            )
        )
        // 호가·중개사를 바꿔 새 unitId 를 부여받았더라도 103동 3층 114A 세대가 현재 여전히 노출 중이면 거래 완료된 집이 아님
        val activeRelistedWithNewUnitId = listOf(
            snapshot(
                date = "2026-12-17",
                articleNo = "A_NEW",
                unitId = "U_NEW_103_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "103동",
                floorInfo = "3/27",
                priceManwon = 156_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_UNCHANGED
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = removedEarlier,
            latestArticles = activeRelistedWithNewUnitId,
            pyeongs = pyeongs
        )

        assertNull(report.byTxKey["ID_20"])
    }

    @Test
    fun `계약일 전후로 사라진 매물만 매칭하고 계약 후에도 장기간 노출되다 뒤늦게 종료된 매물은 배제한다`() {
        val dealTx = tx(id = 40L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 157_000L, floor = "3층")
        val dailyDates = (27..30).map { "2026-11-$it" } + (1..18).map { String.format("2026-12-%02d", it) }

        // 12월 17일까지 계속 노출되다가 12월 18일(+21일)에야 내려간 다른 동 매물은 11월 27일 계약 건이 아님
        val lateRemoved = listOf(
            snapshot(
                date = "2026-12-18",
                articleNo = "A_LATE",
                unitId = "U_LATE_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "103동",
                floorInfo = "3/27",
                priceManwon = 158_000L
            )
        )
        val lateReport = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = lateRemoved,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            snapshotDates = dailyDates
        )
        assertNull(lateReport.byTxKey["ID_40"])

        // 반면 가계약으로 계약 4일 전(11월 23일)에 내려간 매물은 정상적인 계약 전후 소멸 케이스로 매칭됨
        val preContractRemoved = listOf(
            snapshot(
                date = "2026-11-23",
                articleNo = "A_PRE",
                unitId = "U_PRE_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "105동",
                floorInfo = "3/29",
                priceManwon = 158_000L
            )
        )
        val normalReport = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = preContractRemoved,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )
        val matched = normalReport.byTxKey["ID_40"]
        assertNotNull(matched)
        assertEquals("U_PRE_3F", matched!!.primary.unit.unitId)
        assertEquals(MatchConfidence.HIGH, matched.primary.confidence)
    }

    @Test
    fun `앱 미실행 수집 공백 기간 중에 계약과 매물 종료가 함께 일어난 경우 공백 구간을 감안해 매칭한다`() {
        val dealTx = tx(id = 41L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 157_000L, floor = "3층")
        // 11월 25일 수집 후 12월 8일에 오랜만에 수집하여 종료가 12월 8일자로 기록된 경우 (실제 종료 가능 구간: 11.26 ~ 12.08)
        val removedAfterSyncGap = listOf(
            snapshot(
                date = "2026-12-08",
                articleNo = "A_GAP",
                unitId = "U_GAP_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "105동",
                floorInfo = "3/29",
                priceManwon = 158_000L
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = removedAfterSyncGap,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            snapshotDates = listOf("2026-11-25", "2026-12-08")
        )

        val matched = report.byTxKey["ID_41"]
        assertNotNull(matched)
        assertEquals("U_GAP_3F", matched!!.primary.unit.unitId)
    }

    @Test
    fun `계약일 이후에 새로 확인 등록되었다가 단기 종료된 매물은 이전 계약에 오매칭하지 않는다`() {
        val dealTx = tx(id = 50L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 157_000L, floor = "3층")
        val postTxShortLived = listOf(
            snapshot(
                date = "2026-12-06",
                articleNo = "A_POST",
                unitId = "U_POST_3F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "108동",
                floorInfo = "3/29",
                priceManwon = 158_000L,
                articleConfirmYmd = "20261203"
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = postTxShortLived,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )

        assertNull(report.byTxKey["ID_50"])
    }

    @Test
    fun `다중 중개사 세대에서 거래 중개사가 먼저 광고를 내리고 잔여 비노출 층수 광고만 늦게 종료돼도 구체 층수와 최저 호가를 복원한다`() {
        val dealTx = tx(
            id = 60L,
            areaNo = "3",
            areaName = "114C㎡",
            month = 12,
            day = 2,
            dealPrice = 158_500L,
            formattedPrice = "15억 8,500",
            floor = "15층"
        )
        val closingHistory = listOf(
            // 계약 다음날(12.03) 실제 거래 중개사 광고(구체 층수 15/29, 최저 호가 15억 8,500)가 먼저 AD_WITHDRAWN 으로 내려감
            snapshot(
                date = "2026-12-03",
                articleNo = "A_FIRST_REALTOR",
                unitId = "U_MULTI_15F",
                areaNo = "3",
                areaName = "114C㎡",
                buildingName = "104동",
                floorInfo = "15/29",
                isExactFloor = true,
                priceManwon = 158_500L,
                changeStatus = ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN
            ),
            // 연락이 늦은 타 중개사 광고(비노출 층수 중/29, 높은 호가 16억 5,000)는 5일 뒤(12.08) 마지막으로 REMOVED 됨
            snapshot(
                date = "2026-12-08",
                articleNo = "A_STRAGGLER_REALTOR",
                unitId = "U_MULTI_15F",
                areaNo = "3",
                areaName = "114C㎡",
                buildingName = "104동",
                floorInfo = "중/29",
                isExactFloor = false,
                priceManwon = 165_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_REMOVED
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = closingHistory,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            snapshotDates = (1..9).map { String.format("2026-12-%02d", it) }
        )

        val match = report.byTxKey["ID_60"]
        assertNotNull(match)
        assertTrue(match!!.primary.isExactFloorMatch)
        assertEquals(0L, match.primary.priceDiffFromAskManwon)
        assertEquals("호가 동일", match.primary.describePriceGap())
        assertEquals(MatchConfidence.HIGH, match.primary.confidence)
        assertEquals("2026-12-08", report.byUnitId["U_MULTI_15F"]?.statusDate)
    }

    @Test
    fun `월세 세대에 보증금과 월세 비율이 다른 복수 광고가 있을 때 실제 광고 조건 쌍 기준으로 매칭하고 표기한다`() {
        val rentTx = tx(
            id = 70L,
            tradeTypeCode = "B2",
            areaNo = "4",
            areaName = "81C㎡",
            month = 12,
            day = 5,
            dealPrice = 50_000L,
            monthlyRent = 45L,
            formattedPrice = "5억/45",
            floor = "10층"
        )
        val removedRentAds = listOf(
            // 조건 A: 보증금 1억 / 월세 200만
            snapshot(
                date = "2026-12-06",
                articleNo = "R_OPT_A",
                unitId = "U_RENT_10F",
                tradeTypeCode = "B2",
                areaNo = "4",
                areaName = "81C㎡",
                buildingName = "102동",
                floorInfo = "10/25",
                priceManwon = 10_000L,
                rentPriceManwon = 200L
            ),
            // 조건 B: 보증금 5억 / 월세 50만 -> 실제 5억/45만(월세 5만 네고)으로 거래됨
            snapshot(
                date = "2026-12-06",
                articleNo = "R_OPT_B",
                unitId = "U_RENT_10F",
                tradeTypeCode = "B2",
                areaNo = "4",
                areaName = "81C㎡",
                buildingName = "102동",
                floorInfo = "10/25",
                priceManwon = 50_000L,
                rentPriceManwon = 50L
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(rentTx),
            removedArticles = removedRentAds,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )

        val match = report.byTxKey["ID_70"]
        assertNotNull(match)
        assertTrue(match!!.primary.isRentDiff)
        assertEquals(-5L, match.primary.priceDiffFromAskManwon)
        assertEquals("12.06 종료 · 호가 5억/50만", match.primary.describeStatusAndAsk())
        assertEquals("▼ 5만", match.primary.describePriceGap())
    }

    @Test
    fun `공시가격 미수집 단지에서도 종료 전부터 이미 함께 노출 중이던 같은 층 옆집 매물은 재등록으로 오인하지 않는다`() {
        val dealTx = tx(id = 80L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 157_000L, floor = "3층")
        // 301호(확인일 11.10)는 11.27 계약 후 11.28 노출 종료됨
        val soldUnit = listOf(
            snapshot(
                date = "2026-11-28",
                articleNo = "A_301",
                unitId = "U_301",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "101동",
                floorInfo = "3/25",
                priceManwon = 158_000L,
                articleConfirmYmd = "20261110"
            )
        )
        // 같은 동·층·향의 옆집 303호(확인일 11.15 -> 301호 종료 전부터 동시에 나와 있던 별개 매물)는 12.17 현재도 노출 중
        val existingNeighborStillActive = listOf(
            snapshot(
                date = "2026-12-17",
                articleNo = "A_303",
                unitId = "U_303",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "101동",
                floorInfo = "3/25",
                priceManwon = 160_000L,
                changeStatus = ArticleSnapshotEntity.CHANGE_UNCHANGED,
                articleConfirmYmd = "20261115"
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(dealTx),
            removedArticles = soldUnit,
            latestArticles = existingNeighborStillActive,
            pyeongs = pyeongs
        )

        val match = report.byTxKey["ID_80"]
        assertNotNull(match)
        assertEquals("U_301", match!!.primary.unit.unitId)
    }

    @Test
    fun `종료 매물 1건에 인접 시점 동일 층 실거래 2건이 경합하면 유력 대신 추정 등급으로 과신을 방지한다`() {
        val txDay26 = tx(id = 91L, areaNo = "1", areaName = "114A㎡", month = 11, day = 26, dealPrice = 158_000L, floor = "10층")
        val txDay27 = tx(id = 92L, areaNo = "1", areaName = "114A㎡", month = 11, day = 27, dealPrice = 158_000L, floor = "10층")
        val singleRemoved = listOf(
            snapshot(
                date = "2026-11-28",
                articleNo = "A_10F",
                unitId = "U_104_10F",
                areaNo = "1",
                areaName = "114A㎡",
                buildingName = "104동",
                floorInfo = "10/29",
                priceManwon = 160_000L
            )
        )

        val report = RealTxListingMatcher.matchAll(
            transactions = listOf(txDay26, txDay27),
            removedArticles = singleRemoved,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )

        // 시점이 더 가까운 11.27 거래 1건에만 배정되되, 11.26 거래와의 경합 때문에 HIGH(유력)가 아닌 MEDIUM(추정)이어야 함
        assertNull(report.byTxKey["ID_91"])
        val matched = report.byTxKey["ID_92"]
        assertNotNull(matched)
        assertEquals(MatchConfidence.MEDIUM, matched!!.primary.confidence)
    }
}
