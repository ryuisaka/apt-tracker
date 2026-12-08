package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.util.ComplexComparisonEngine
import com.naverland.tracker.util.ComplexComparisonEngine.ComparisonSlotInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 다중 단지 시세·호가 비교 엔진 검증:
 * - 전용면적 대역별 평형 묶음(84A·84B·83C → 34평 묶음) 및 개별 타입 분리
 * - 기간 슬라이더 비율 변환 및 최소 구간 보장
 * - 기간 내 실거래가 추세·증감률, 호가 범위 합산 변화, 단지 간 가격 격차(Gap) 계산
 */
class ComplexComparisonEngineTest {

    private val complexAPyeongs = listOf(
        ComplexPyeongInfo("1", "59A㎡", 80.5, 59.92, "24평"),
        ComplexPyeongInfo("2", "59B㎡", 81.1, 59.97, "24평"),
        ComplexPyeongInfo("3", "74㎡", 99.8, 74.90, "30평"),
        ComplexPyeongInfo("4", "84A㎡", 112.2, 84.97, "34평"),
        ComplexPyeongInfo("5", "84B㎡", 112.8, 84.95, "34평"),
        ComplexPyeongInfo("6", "83C㎡", 111.5, 83.82, "34평")
    )

    private val complexBPyeongs = listOf(
        ComplexPyeongInfo("10", "81A㎡", 81.24, 59.80, "25평"),
        ComplexPyeongInfo("20", "114A㎡", 114.38, 84.99, "35평"),
        ComplexPyeongInfo("21", "113D㎡", 113.94, 84.77, "34평")
    )

    private fun deal(
        complexNo: String,
        areaNo: String,
        areaName: String,
        excl: Double,
        year: Int,
        month: Int,
        day: Int,
        price: Long,
        tradeType: String = "A1"
    ) = RealTransactionEntity(
        complexNo = complexNo,
        tradeTypeCode = tradeType,
        tradeTypeName = if (tradeType == "B1") "전세" else "매매",
        areaNo = areaNo,
        areaName = areaName,
        exclusiveArea = excl,
        tradeYear = year,
        tradeMonth = month,
        tradeDate = day,
        formattedDate = String.format("%04d.%02d.%02d", year, month, day),
        dealPriceManwon = price,
        formattedPrice = price.toString()
    )

    @Test
    fun groupIntoPyeongBands_groups84A_84B_83CTogetherInto34PyeongBundle() {
        val bands = ComplexComparisonEngine.groupIntoPyeongBands(complexAPyeongs)

        assertEquals(listOf(59, 74, 84), bands.map { it.bandKey })

        val band84 = bands.single { it.bandKey == 84 }
        assertEquals(setOf("4", "5", "6"), band84.areaNos)
        assertEquals("34평 묶음 (3타입)", band84.title)
        assertTrue(band84.subtitle.contains("84A㎡"))
        assertTrue(band84.subtitle.contains("84B㎡"))
        assertTrue(band84.subtitle.contains("83C㎡"))

        // 다른 단지(114A㎡·113D㎡)와 함께 84㎡ 대역 프리셋 적용 시 묶음/단일 모두 정확히 매칭
        assertEquals(setOf("4", "5", "6"), ComplexComparisonEngine.selectAreasForBand(complexAPyeongs, 84, asBundle = true))
        assertEquals(setOf("4"), ComplexComparisonEngine.selectAreasForBand(complexAPyeongs, 84, asBundle = false))
        assertEquals(setOf("20", "21"), ComplexComparisonEngine.selectAreasForBand(complexBPyeongs, 84, asBundle = true))
        assertEquals(setOf("20"), ComplexComparisonEngine.selectAreasForBand(complexBPyeongs, 84, asBundle = false))
    }

    @Test
    fun sliderFractions_roundTripAndEnforceMinimumSevenDaySpan() {
        val minDate = LocalDate.of(2021, 12, 6)
        val maxDate = LocalDate.of(2026, 12, 6)
        val start = LocalDate.of(2025, 6, 6)
        val end = LocalDate.of(2026, 12, 6)

        val range = ComplexComparisonEngine.datesToFractions(minDate, maxDate, start, end)
        val (restoredStart, restoredEnd) = ComplexComparisonEngine.fractionsToDates(
            minDate,
            maxDate,
            range.start,
            range.endInclusive
        )
        assertEquals(start, restoredStart)
        assertEquals(end, restoredEnd)

        // 두 핸들을 완전히 겹쳐도 최소 7일 간격 보장
        val (clampedS, clampedE) = ComplexComparisonEngine.fractionsToDates(minDate, maxDate, 0.5f, 0.5f, minSpanDays = 7L)
        assertEquals(7L, clampedE.toEpochDay() - clampedS.toEpochDay())
    }

    @Test
    fun analyze_computesBundleVsComplexRealPriceChanges_askingRange_andGapDelta() {
        val slotA = ComparisonSlotInput(
            slotId = "slotA",
            colorIndex = 0,
            complexNo = "A",
            complexName = "단지A",
            isRegistered = true,
            pyeongList = complexAPyeongs,
            selectedAreaNos = setOf("4", "5", "6"), // 34평 묶음 (84A + 84B + 83C)
            isBundleSelection = true,
            realTransactions = listOf(
                deal("A", "4", "84A㎡", 84.97, 2026, 1, 15, 100000L), // 1월 10억
                deal("A", "6", "83C㎡", 83.82, 2026, 1, 20, 100000L), // 1월 10억 (묶음 포함)
                deal("A", "5", "84B㎡", 84.95, 2026, 11, 10, 110000L), // 11월 11억 (+10%)
                deal("A", "1", "59A㎡", 59.92, 2026, 11, 12, 70000L)   // 다른 평형은 제외되어야 함
            ),
            dailySnapshots = listOf(
                DailySnapshotEntity(
                    complexNo = "A", date = "2026-11-25", areaNo = "4", areaName = "84A㎡",
                    dealCount = 2, dealMinPriceManwon = 112000L, dealMaxPriceManwon = 118000L, dealAvgPriceManwon = 115000L
                ),
                DailySnapshotEntity(
                    complexNo = "A", date = "2026-11-25", areaNo = "6", areaName = "83C㎡",
                    dealCount = 1, dealMinPriceManwon = 108000L, dealMaxPriceManwon = 110000L, dealAvgPriceManwon = 109000L
                ),
                DailySnapshotEntity(
                    complexNo = "A", date = "2026-12-06", areaNo = "4", areaName = "84A㎡",
                    dealCount = 2, dealMinPriceManwon = 115000L, dealMaxPriceManwon = 120000L, dealAvgPriceManwon = 117500L
                ),
                DailySnapshotEntity(
                    complexNo = "A", date = "2026-12-06", areaNo = "6", areaName = "83C㎡",
                    dealCount = 1, dealMinPriceManwon = 111000L, dealMaxPriceManwon = 114000L, dealAvgPriceManwon = 112500L
                )
            )
        )

        val slotB = ComparisonSlotInput(
            slotId = "slotB",
            colorIndex = 1,
            complexNo = "B",
            complexName = "단지B",
            isRegistered = true,
            pyeongList = complexBPyeongs,
            selectedAreaNos = setOf("20", "21"), // 34~35평 묶음
            isBundleSelection = true,
            realTransactions = listOf(
                deal("B", "20", "114A㎡", 84.99, 2026, 1, 18, 120000L), // 1월 12억 (단지A 대비 +2억)
                deal("B", "21", "113D㎡", 84.77, 2026, 11, 15, 140000L) // 11월 14억 (단지A 대비 +3억 → 격차 +1억 확대)
            ),
            dailySnapshots = listOf(
                DailySnapshotEntity(
                    complexNo = "B", date = "2026-12-06", areaNo = "20", areaName = "114A㎡",
                    dealCount = 3, dealMinPriceManwon = 145000L, dealMaxPriceManwon = 160000L, dealAvgPriceManwon = 152000L
                )
            )
        )

        val result = ComplexComparisonEngine.analyze(
            slots = listOf(slotA, slotB),
            tradeTypeCode = "A1",
            startDate = LocalDate.of(2026, 1, 1),
            endDate = LocalDate.of(2026, 12, 6)
        )

        val sumA = result.slots[0]
        assertEquals("34평 묶음 (3타입)", sumA.areaSummaryLabel)
        assertEquals("59A는 제외되고 84A·83C·84B 3건만 집계", 3, sumA.totalDealCount)
        assertEquals(100000L, sumA.startRealPriceManwon)
        assertEquals(110000L, sumA.endRealPriceManwon)
        assertEquals(10000L, sumA.realPriceDiffManwon)
        assertEquals(10.0, sumA.realPriceChangeRate, 0.01)

        // 호가 범위: 11/25(10.8억~11.8억) → 12/06(11.1억~12.0억), 최저호가 +3,000만 상승
        assertTrue(sumA.hasAskingChange)
        assertEquals(108000L, sumA.startMinAskingManwon)
        assertEquals(118000L, sumA.startMaxAskingManwon)
        assertEquals(111000L, sumA.endMinAskingManwon)
        assertEquals(120000L, sumA.endMaxAskingManwon)
        assertEquals(3000L, sumA.askingMinDiffManwon)
        assertEquals(3, sumA.latestAskingUnitCount)

        // 단지A 대비 단지B 격차(Gap) 변화 검증: 기간 초 +2억 → 종료 +3억 (격차 +1억 확대)
        val gap = result.gapsFromFirstSlot.single()
        assertEquals(20000L, gap.startRealGapManwon)
        assertEquals(30000L, gap.endRealGapManwon)
        assertEquals(10000L, gap.realGapDeltaManwon)
        assertEquals(34000L, gap.currentAskingMinGapManwon) // 14.5억 - 11.1억 = +3.4억
    }

    @Test
    fun analyze_canCompareIndividualSubtypesWithinSameComplexSeparately() {
        val txs = listOf(
            deal("A", "4", "84A㎡", 84.97, 2026, 10, 1, 118000L),
            deal("A", "6", "83C㎡", 83.82, 2026, 10, 1, 111000L)
        )
        val slot84A = ComparisonSlotInput(
            slotId = "s1", colorIndex = 0, complexNo = "A", complexName = "단지A",
            isRegistered = true, pyeongList = complexAPyeongs,
            selectedAreaNos = setOf("4"), isBundleSelection = false,
            realTransactions = txs, dailySnapshots = emptyList()
        )
        val slot83C = ComparisonSlotInput(
            slotId = "s2", colorIndex = 1, complexNo = "A", complexName = "단지A",
            isRegistered = true, pyeongList = complexAPyeongs,
            selectedAreaNos = setOf("6"), isBundleSelection = false,
            realTransactions = txs, dailySnapshots = emptyList()
        )

        val result = ComplexComparisonEngine.analyze(
            slots = listOf(slot84A, slot83C),
            tradeTypeCode = "A1",
            startDate = LocalDate.of(2026, 1, 1),
            endDate = LocalDate.of(2026, 12, 6)
        )

        assertEquals("84A㎡ (34평)", result.slots[0].areaSummaryLabel)
        assertEquals(118000L, result.slots[0].endRealPriceManwon)
        assertEquals("83C㎡ (34평)", result.slots[1].areaSummaryLabel)
        assertEquals(111000L, result.slots[1].endRealPriceManwon)
        assertEquals(-7000L, result.gapsFromFirstSlot.single().endRealGapManwon)
    }
}
