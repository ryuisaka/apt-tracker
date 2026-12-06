package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.util.DetailFilterMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 단지 상세 화면의 평형·동 다중 선택 필터 및 동일 전용면적대(81A/82B/81C 등) 타입 분리 검증.
 */
class DetailFilterMatcherTest {

    // e편한세상구성역플랫폼시티처럼 공급면적 타입은 다르지만 전용면적이 모두 59㎡대(오차 < 1.0㎡)인 평형 구성
    private val platformCityPyeongs = listOf(
        ComplexPyeongInfo(areaNo = "1", areaName = "81A㎡", supplyAreaDouble = 81.24, exclusiveAreaDouble = 59.88, pyeongText = "25평"),
        ComplexPyeongInfo(areaNo = "2", areaName = "82B㎡", supplyAreaDouble = 82.10, exclusiveAreaDouble = 59.94, pyeongText = "25평"),
        ComplexPyeongInfo(areaNo = "3", areaName = "81C㎡", supplyAreaDouble = 81.18, exclusiveAreaDouble = 59.85, pyeongText = "25평"),
        ComplexPyeongInfo(areaNo = "4", areaName = "114A㎡", supplyAreaDouble = 114.38, exclusiveAreaDouble = 84.97, pyeongText = "35평"),
        ComplexPyeongInfo(areaNo = "5", areaName = "114B㎡", supplyAreaDouble = 114.82, exclusiveAreaDouble = 84.99, pyeongText = "35평")
    )

    private fun tx(areaNo: String, areaName: String, exclusiveArea: Double, dong: String = "") =
        RealTransactionEntity(
            complexNo = "162257",
            tradeTypeCode = "A1",
            tradeTypeName = "매매",
            areaNo = areaNo,
            areaName = areaName,
            exclusiveArea = exclusiveArea,
            buildingName = dong,
            tradeYear = 2026,
            tradeMonth = 11,
            tradeDate = 10,
            formattedDate = "2026.11.10",
            dealPriceManwon = 100000L,
            formattedPrice = "10억",
            floor = "15층"
        )

    private fun op(areaNo: String, areaName: String, exclusiveArea: Double, dong: String = "101동") =
        OfficialPriceEntity(
            complexNo = "162257",
            baseYear = 2026,
            areaNo = areaNo,
            areaName = areaName,
            exclusiveArea = exclusiveArea,
            dongName = dong,
            hoName = "1501호",
            officialPriceManwon = 70000L,
            formattedPrice = "7억"
        )

    @Test
    fun realTransactions_selecting81A_doesNotInclude82BOr81CWithSimilarExclusiveArea() {
        val transactions = listOf(
            tx("1", "81A㎡", 59.88),
            tx("2", "82B㎡", 59.94),
            tx("3", "81C㎡", 59.85),
            tx("4", "114A㎡", 84.97)
        )

        val only81A = transactions.filter {
            DetailFilterMatcher.matchesArea(setOf("1"), platformCityPyeongs, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals(listOf("81A㎡"), only81A.map { it.areaName })

        val multi81AAnd81C = transactions.filter {
            DetailFilterMatcher.matchesArea(setOf("1", "3"), platformCityPyeongs, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals(listOf("81A㎡", "81C㎡"), multi81AAnd81C.map { it.areaName })

        val allSelected = transactions.filter {
            DetailFilterMatcher.matchesArea(emptySet(), platformCityPyeongs, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals(4, allSelected.size)
    }

    @Test
    fun officialPrices_separatesSubtypesAndPreventsSubstringOrBlankLeakage() {
        val pyeongsWithSubstring = platformCityPyeongs + listOf(
            ComplexPyeongInfo(areaNo = "6", areaName = "84㎡", supplyAreaDouble = 110.0, exclusiveAreaDouble = 84.50, pyeongText = "33평"),
            ComplexPyeongInfo(areaNo = "7", areaName = "84A㎡", supplyAreaDouble = 112.0, exclusiveAreaDouble = 84.90, pyeongText = "34평")
        )

        val items = listOf(
            op("1", "81A㎡", 59.88),
            op("2", "82B㎡", 59.94),
            op("3", "81C㎡", 59.85),
            op("", "81C㎡", 59.85), // areaNo 없이 이름만 있는 레거시/보조 데이터
            op("6", "84㎡", 84.50),
            op("7", "84A㎡", 84.90),
            op("", "", 0.0) // 빈 areaName 행이 contains("")로 모든 필터에 섞이지 않아야 함
        )

        val for81A = items.filter {
            DetailFilterMatcher.matchesArea(setOf("1"), pyeongsWithSubstring, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals(1, for81A.size)
        assertEquals("81A㎡", for81A.single().areaName)

        val for81C = items.filter {
            DetailFilterMatcher.matchesArea(setOf("3"), pyeongsWithSubstring, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals("areaNo 일치 행과 areaName 일치 행 모두 81C로만 매칭", 2, for81C.size)
        assertTrue(for81C.all { it.areaName == "81C㎡" })

        val for84Plain = items.filter {
            DetailFilterMatcher.matchesArea(setOf("6"), pyeongsWithSubstring, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals(listOf("84㎡"), for84Plain.map { it.areaName })

        val for84A = items.filter {
            DetailFilterMatcher.matchesArea(setOf("7"), pyeongsWithSubstring, it.areaNo, it.areaName, it.exclusiveArea)
        }
        assertEquals(listOf("84A㎡"), for84A.map { it.areaName })
    }

    @Test
    fun multiSelectToggle_andBuildingFilters_workIndependentlyAndResetOnAll() {
        var areas = emptySet<String>()
        areas = DetailFilterMatcher.toggleAreaSelection(areas, "1")
        areas = DetailFilterMatcher.toggleAreaSelection(areas, "3")
        assertEquals(setOf("1", "3"), areas)

        // 이미 선택된 항목을 다시 누르면 해당 항목만 해제
        areas = DetailFilterMatcher.toggleAreaSelection(areas, "1")
        assertEquals(setOf("3"), areas)

        // "ALL"(전체 평형)을 누르면 전체 선택 해제
        areas = DetailFilterMatcher.toggleAreaSelection(areas, "ALL")
        assertTrue(areas.isEmpty())

        var dongs = emptySet<String>()
        dongs = DetailFilterMatcher.toggleBuildingSelection(dongs, "101동")
        dongs = DetailFilterMatcher.toggleBuildingSelection(dongs, "103동")
        assertEquals(setOf("101동", "103동"), dongs)

        assertTrue(DetailFilterMatcher.matchesListingBuilding(dongs, "101동"))
        assertTrue(DetailFilterMatcher.matchesListingBuilding(dongs, "103"))
        assertFalse(DetailFilterMatcher.matchesListingBuilding(dongs, "102동"))
        assertFalse("'1동'과 '101동'은 서로 다른 동", DetailFilterMatcher.matchesListingBuilding(setOf("1동"), "101동"))

        // 실거래가는 동 정보가 비어 있는 행을 유지하고, 동 정보가 있는 행은 선택한 동만 통과
        assertTrue(DetailFilterMatcher.matchesTransactionBuilding(dongs, ""))
        assertTrue(DetailFilterMatcher.matchesTransactionBuilding(dongs, "103동"))
        assertFalse(DetailFilterMatcher.matchesTransactionBuilding(dongs, "105동"))

        // 공시가격은 "단지 전체"·"단지 평균" 행을 함께 유지
        assertTrue(DetailFilterMatcher.matchesOfficialPriceBuilding(dongs, "단지 전체"))
        assertTrue(DetailFilterMatcher.matchesOfficialPriceBuilding(dongs, "101동"))
        assertFalse(DetailFilterMatcher.matchesOfficialPriceBuilding(dongs, "104동"))

        // 같은 동을 다시 누르면 해제("동" 접미사 유무 무관)
        dongs = DetailFilterMatcher.toggleBuildingSelection(dongs, "101")
        assertEquals(setOf("103동"), dongs)
        dongs = DetailFilterMatcher.toggleBuildingSelection(dongs, "103동")
        assertTrue(dongs.isEmpty())
    }

    @Test
    fun aggregateDailySnapshots_combinesMultipleSelectedAreasByDateInAscendingOrder() {
        val snapshots = listOf(
            DailySnapshotEntity(
                complexNo = "162257", date = "2026-12-06", areaNo = "1", areaName = "81A㎡",
                dealCount = 2, leaseCount = 1, rentCount = 1, totalAdCount = 4,
                dealMinPriceManwon = 91000L, dealMaxPriceManwon = 95000L, dealAvgPriceManwon = 93000L,
                leaseMinPriceManwon = 52000L, leaseMaxPriceManwon = 52000L, leaseAvgPriceManwon = 52000L,
                rentMinDepositManwon = 10000L, rentMinMonthlyManwon = 175L,
                newArticleCount = 1, relistedArticleCount = 0, removedArticleCount = 1, priceChangedCount = 0
            ),
            DailySnapshotEntity(
                complexNo = "162257", date = "2026-12-06", areaNo = "2", areaName = "82B㎡",
                dealCount = 1, leaseCount = 2, rentCount = 0, totalAdCount = 3,
                dealMinPriceManwon = 89500L, dealMaxPriceManwon = 89500L, dealAvgPriceManwon = 89500L,
                leaseMinPriceManwon = 50000L, leaseMaxPriceManwon = 54000L, leaseAvgPriceManwon = 52000L,
                rentMinDepositManwon = 0L, rentMinMonthlyManwon = 0L,
                newArticleCount = 0, relistedArticleCount = 1, removedArticleCount = 0, priceChangedCount = 1
            ),
            DailySnapshotEntity(
                complexNo = "162257", date = "2026-12-05", areaNo = "1", areaName = "81A㎡",
                dealCount = 1, leaseCount = 0, rentCount = 0, totalAdCount = 1,
                dealMinPriceManwon = 92000L, dealMaxPriceManwon = 92000L, dealAvgPriceManwon = 92000L
            ),
            DailySnapshotEntity(
                complexNo = "162257", date = "2026-12-06", areaNo = "3", areaName = "81C㎡",
                dealCount = 5, dealMinPriceManwon = 80000L, dealMaxPriceManwon = 99000L, dealAvgPriceManwon = 90000L
            )
        )

        val aggregated = DetailFilterMatcher.aggregateDailySnapshots(snapshots, setOf("1", "2"))

        assertEquals("날짜별로 1행씩 오름차순 정렬되어야 함", listOf("2026-12-05", "2026-12-06"), aggregated.map { it.date })

        val dec6 = aggregated[1]
        assertEquals(3, dec6.dealCount)
        assertEquals(3, dec6.leaseCount)
        assertEquals(1, dec6.rentCount)
        assertEquals(7, dec6.totalAdCount)
        assertEquals(89500L, dec6.dealMinPriceManwon)
        assertEquals(95000L, dec6.dealMaxPriceManwon)
        assertEquals(91833L, dec6.dealAvgPriceManwon)
        assertEquals(50000L, dec6.leaseMinPriceManwon)
        assertEquals(54000L, dec6.leaseMaxPriceManwon)
        assertEquals(10000L, dec6.rentMinDepositManwon)
        assertEquals(175L, dec6.rentMinMonthlyManwon)
        assertEquals(1, dec6.newArticleCount)
        assertEquals(1, dec6.relistedArticleCount)
        assertEquals(1, dec6.removedArticleCount)
        assertEquals(1, dec6.priceChangedCount)
    }

    @Test
    fun formatLabels_handlesZeroOneTwoAndManySelections() {
        assertEquals("전체", DetailFilterMatcher.formatAreaLabel(emptySet(), platformCityPyeongs))
        assertEquals("81A㎡", DetailFilterMatcher.formatAreaLabel(setOf("1"), platformCityPyeongs))
        assertEquals("81A㎡·81C㎡", DetailFilterMatcher.formatAreaLabel(setOf("3", "1"), platformCityPyeongs))
        assertEquals("81A㎡ 외 2개", DetailFilterMatcher.formatAreaLabel(setOf("1", "2", "3"), platformCityPyeongs))

        val buildings = listOf("101동", "102동", "103동", "104동")
        assertEquals("전체 동", DetailFilterMatcher.formatBuildingLabel(emptySet(), buildings))
        assertEquals("102동", DetailFilterMatcher.formatBuildingLabel(setOf("102동"), buildings))
        assertEquals("101동·103동", DetailFilterMatcher.formatBuildingLabel(setOf("103동", "101동"), buildings))
        assertEquals("101동 외 2개", DetailFilterMatcher.formatBuildingLabel(setOf("101동", "102동", "104동"), buildings))
    }
}
