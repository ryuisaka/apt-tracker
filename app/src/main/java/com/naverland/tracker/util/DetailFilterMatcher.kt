package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 단지 상세 화면의 평형·동 다중 선택 필터 판정 및 다중 평형 일별 추이 집계.
 * 순수 함수로 분리해 단위 테스트에서 직접 검증합니다.
 */
object DetailFilterMatcher {

    fun normalizeAreaName(name: String): String =
        name.trim().removeSuffix("㎡").trim()

    fun normalizeDong(dong: String): String =
        dong.trim().removeSuffix("동").trim()

    /** 공시가격의 "단지 전체"·"단지 평균"처럼 특정 동이 아닌 행의 이름인지 */
    fun isComplexWideLabel(dongName: String): Boolean =
        dongName.contains("전체") || dongName.contains("평균")

    fun containsDong(selectedBuildings: Set<String>, dong: String): Boolean {
        val target = normalizeDong(dong)
        if (target.isEmpty()) return false
        return selectedBuildings.any { normalizeDong(it) == target }
    }

    fun toggleAreaSelection(current: Set<String>, areaNo: String): Set<String> {
        if (areaNo == "ALL" || areaNo.isBlank()) return emptySet()
        return if (areaNo in current) current - areaNo else current + areaNo
    }

    fun toggleBuildingSelection(current: Set<String>, building: String): Set<String> {
        if (building == "ALL" || building.isBlank()) return emptySet()
        val target = normalizeDong(building)
        if (target.isEmpty()) return emptySet()
        val exists = current.any { normalizeDong(it) == target }
        return if (exists) {
            current.filterNot { normalizeDong(it) == target }.toSet()
        } else {
            current + building
        }
    }

    /**
     * 선택한 평형 집합([selectedAreaNos])에 항목이 해당하는지 판정합니다.
     *
     * 주의: 81A·82B·81C(전용 ~59.9㎡)나 84A·84B(전용 ~84.9㎡)처럼 같은 전용면적대에 여러 타입이 있는 단지에서
     * 전용면적 근사치(`abs(exclusiveArea - ...) < 1.0`)를 무조건 OR 조건으로 두면 다른 타입까지 모두 섞입니다.
     * 따라서 항목의 `areaNo` 또는 `areaName`으로 단지 평형([pyeongs])이 식별되면 반드시 해당 평형 ID로만 비교하고,
     * 번호·타입명이 모두 없거나 숫자 면적만 있는 미매핑 데이터에 한해서만 전용면적 근사 비교를 보조로 씁니다.
     */
    fun matchesArea(
        selectedAreaNos: Set<String>,
        pyeongs: List<ComplexPyeongInfo>,
        itemAreaNo: String,
        itemAreaName: String,
        itemExclusiveArea: Double = 0.0
    ): Boolean {
        if (selectedAreaNos.isEmpty()) return true

        val normalizedName = normalizeAreaName(itemAreaName)
        val byNo = if (itemAreaNo.isNotBlank()) {
            pyeongs.find { it.areaNo == itemAreaNo }
        } else {
            null
        }

        val resolvedPyeong: ComplexPyeongInfo? = when {
            byNo != null && (
                normalizedName.isEmpty() ||
                    normalizeAreaName(byNo.areaName).equals(normalizedName, ignoreCase = true)
                ) -> byNo
            normalizedName.isNotEmpty() -> pyeongs.find {
                normalizeAreaName(it.areaName).equals(normalizedName, ignoreCase = true)
            }
            else -> byNo
        }

        if (resolvedPyeong != null) {
            return resolvedPyeong.areaNo in selectedAreaNos
        }

        // 평형 목록이 아직 없거나 목록 밖의 ID가 직접 적혀 있는 경우
        if (itemAreaNo.isNotBlank()) {
            return itemAreaNo in selectedAreaNos
        }

        // 타입 문자(A/B/C 등)가 포함된 이름이 따로 있는데 평형 목록의 선택 항목과 이름이 다르면 다른 타입으로 판정
        val selectedPyeongs = pyeongs.filter { it.areaNo in selectedAreaNos }
        if (normalizedName.isNotEmpty()) {
            val matchedBySelectedName = selectedPyeongs.any {
                normalizeAreaName(it.areaName).equals(normalizedName, ignoreCase = true)
            }
            if (matchedBySelectedName) return true
            val isNumericOnly = normalizedName.toDoubleOrNull() != null
            if (!isNumericOnly) return false
        }

        // 번호와 타입명이 모두 없고 숫자 전용면적만 있는 미매핑 항목에 한한 보조 대조
        if (itemExclusiveArea > 0.0 && selectedPyeongs.isNotEmpty()) {
            return selectedPyeongs.any { abs(itemExclusiveArea - it.exclusiveAreaDouble) < 0.5 }
        }

        return false
    }

    /** 매물(세대) 동 필터: 선택된 동이 없으면 전체 통과, 있으면 정규화된 동 이름 일치 여부 확인 */
    fun matchesListingBuilding(selectedBuildings: Set<String>, buildingName: String): Boolean {
        if (selectedBuildings.isEmpty()) return true
        return containsDong(selectedBuildings, buildingName)
    }

    /** 실거래가 동 필터: 국토부 실거래 기록에 동 정보가 비어 있는 행은 동 선택 시에도 유지 */
    fun matchesTransactionBuilding(selectedBuildings: Set<String>, buildingName: String): Boolean {
        if (selectedBuildings.isEmpty()) return true
        if (buildingName.isBlank()) return true
        return containsDong(selectedBuildings, buildingName)
    }

    /** 공시가격 동 필터: "단지 전체"·"단지 평균" 대표 행은 어느 동을 골라도 함께 표시 */
    fun matchesOfficialPriceBuilding(selectedBuildings: Set<String>, dongName: String): Boolean {
        if (selectedBuildings.isEmpty()) return true
        if (isComplexWideLabel(dongName)) return true
        return containsDong(selectedBuildings, dongName)
    }

    /**
     * 복수 평형을 선택했을 때 일별 스냅샷을 날짜별로 합산·집계해 오름차순(date ASC)으로 돌려줍니다.
     * 각 세대는 하나의 평형에만 속하므로 평형별 세대 수 합산과 최저/최고가 비교가 정확히 일치합니다.
     */
    fun aggregateDailySnapshots(
        allSnapshots: List<DailySnapshotEntity>,
        selectedAreaNos: Set<String>
    ): List<DailySnapshotEntity> {
        if (selectedAreaNos.isEmpty()) {
            return allSnapshots.filter { it.areaNo == "ALL" }.sortedBy { it.date }
        }
        if (selectedAreaNos.size == 1) {
            val target = selectedAreaNos.first()
            return allSnapshots.filter { it.areaNo == target }.sortedBy { it.date }
        }

        val combinedKey = selectedAreaNos.sorted().joinToString(",")
        return allSnapshots
            .filter { it.areaNo in selectedAreaNos }
            .groupBy { it.date }
            .entries
            .sortedBy { it.key }
            .map { (date, rows) ->
                val first = rows.first()
                val dealRowsWithPrice = rows.filter { it.dealCount > 0 && it.dealAvgPriceManwon > 0L }
                val leaseRowsWithPrice = rows.filter { it.leaseCount > 0 && it.leaseAvgPriceManwon > 0L }

                val dealAvg = if (dealRowsWithPrice.isNotEmpty()) {
                    val totalWeight = dealRowsWithPrice.sumOf { it.dealCount }
                    val weightedSum = dealRowsWithPrice.sumOf { it.dealAvgPriceManwon * it.dealCount }
                    (weightedSum.toDouble() / totalWeight).roundToLong()
                } else {
                    0L
                }

                val leaseAvg = if (leaseRowsWithPrice.isNotEmpty()) {
                    val totalWeight = leaseRowsWithPrice.sumOf { it.leaseCount }
                    val weightedSum = leaseRowsWithPrice.sumOf { it.leaseAvgPriceManwon * it.leaseCount }
                    (weightedSum.toDouble() / totalWeight).roundToLong()
                } else {
                    0L
                }

                DailySnapshotEntity(
                    complexNo = first.complexNo,
                    date = date,
                    areaNo = combinedKey,
                    areaName = rows.map { it.areaName }.distinct().joinToString("·"),
                    dealCount = rows.sumOf { it.dealCount },
                    leaseCount = rows.sumOf { it.leaseCount },
                    rentCount = rows.sumOf { it.rentCount },
                    totalAdCount = rows.sumOf { it.totalAdCount },
                    dealMinPriceManwon = rows.map { it.dealMinPriceManwon }.filter { it > 0L }.minOrNull() ?: 0L,
                    dealMaxPriceManwon = rows.maxOfOrNull { it.dealMaxPriceManwon } ?: 0L,
                    dealAvgPriceManwon = dealAvg,
                    leaseMinPriceManwon = rows.map { it.leaseMinPriceManwon }.filter { it > 0L }.minOrNull() ?: 0L,
                    leaseMaxPriceManwon = rows.maxOfOrNull { it.leaseMaxPriceManwon } ?: 0L,
                    leaseAvgPriceManwon = leaseAvg,
                    rentMinDepositManwon = rows.map { it.rentMinDepositManwon }.filter { it > 0L }.minOrNull() ?: 0L,
                    rentMinMonthlyManwon = rows.map { it.rentMinMonthlyManwon }.filter { it > 0L }.minOrNull() ?: 0L,
                    newArticleCount = rows.sumOf { it.newArticleCount },
                    relistedArticleCount = rows.sumOf { it.relistedArticleCount },
                    removedArticleCount = rows.sumOf { it.removedArticleCount },
                    priceChangedCount = rows.sumOf { it.priceChangedCount },
                    syncedAt = rows.maxOf { it.syncedAt }
                )
            }
    }

    fun formatAreaLabel(
        selectedAreaNos: Set<String>,
        pyeongList: List<ComplexPyeongInfo>,
        emptyLabel: String = "전체"
    ): String {
        if (selectedAreaNos.isEmpty()) return emptyLabel
        val names = pyeongList
            .filter { it.areaNo in selectedAreaNos }
            .map { it.areaName }
            .ifEmpty { selectedAreaNos.sorted() }
        return formatCompactNames(names, emptyLabel)
    }

    fun formatBuildingLabel(
        selectedBuildings: Set<String>,
        buildingList: List<String>,
        emptyLabel: String = "전체 동"
    ): String {
        if (selectedBuildings.isEmpty()) return emptyLabel
        val names = buildingList
            .filter { containsDong(selectedBuildings, it) }
            .ifEmpty { selectedBuildings.toList() }
        return formatCompactNames(names, emptyLabel)
    }

    private fun formatCompactNames(names: List<String>, emptyLabel: String): String = when (names.size) {
        0 -> emptyLabel
        1 -> names[0]
        2 -> "${names[0]}·${names[1]}"
        else -> "${names[0]} 외 ${names.size - 1}개"
    }
}
