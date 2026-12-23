package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 다중 단지·평형(개별 타입 및 평형대 묶음)의 기간별 실거래가 추이, 호가 범위 추이,
 * 그리고 단지 간 가격 격차(Gap) 변화를 계산하는 순수 도메인 엔진.
 */
object ComplexComparisonEngine {

    enum class PeriodPreset(val label: String, val months: Long) {
        MONTH_1("1개월", 1),
        MONTH_3("3개월", 3),
        MONTH_6("6개월", 6),
        YEAR_1("1년", 12),
        YEAR_3("3년", 36),
        YEAR_5("5년", 60)
    }

    /**
     * 전용면적 기준 평형대 묶음 (예: 84A·84B·83C → 34평대 묶음, 81A·82B·81C → 25평대 묶음).
     */
    data class PyeongBand(
        val bandKey: Int, // 대표 전용면적 대역 키 (예: 59, 74, 84, 114)
        val title: String, // 예: "34평대 묶음" 또는 "25평대"
        val subtitle: String, // 예: "전용 84㎡대 · 84A㎡, 84B㎡, 83C㎡"
        val shortPresetLabel: String, // 상단 공통 프리셋 칩 라벨 (예: "전용 84㎡ (34평대)")
        val pyeongs: List<ComplexPyeongInfo>
    ) {
        val areaNos: Set<String> get() = pyeongs.map { it.areaNo }.toSet()
    }

    data class ComparisonSlotInput(
        val slotId: String,
        val colorIndex: Int,
        val complexNo: String,
        val complexName: String,
        val isRegistered: Boolean,
        val pyeongList: List<ComplexPyeongInfo>,
        val selectedAreaNos: Set<String>,
        val isBundleSelection: Boolean,
        val realTransactions: List<RealTransactionEntity>,
        val dailySnapshots: List<DailySnapshotEntity>
    )

    data class DealScatterPoint(
        val date: LocalDate,
        val epochDay: Long,
        val priceManwon: Long,
        val areaName: String,
        val floor: String
    )

    data class RealTxTrendPoint(
        val date: LocalDate,
        val epochDay: Long,
        val bucketLabel: String,
        val avgPriceManwon: Long,
        val minPriceManwon: Long,
        val maxPriceManwon: Long,
        val dealCount: Int
    )

    data class AskingRangePoint(
        val date: LocalDate,
        val epochDay: Long,
        val dateLabel: String,
        val minPriceManwon: Long,
        val maxPriceManwon: Long,
        val avgPriceManwon: Long,
        val unitCount: Int
    )

    data class SlotComparisonSummary(
        val slotId: String,
        val colorIndex: Int,
        val complexNo: String,
        val complexName: String,
        val areaSummaryLabel: String,
        val isRegistered: Boolean,
        // 실거래 요약
        val scatterPoints: List<DealScatterPoint>,
        val trendPoints: List<RealTxTrendPoint>,
        val totalDealCount: Int,
        val startRealPriceManwon: Long,
        val endRealPriceManwon: Long,
        val latestSingleDealManwon: Long,
        val latestSingleDealDate: String,
        val realPriceDiffManwon: Long,
        val realPriceChangeRate: Double,
        val hasRealPriceChange: Boolean,
        val periodHighDealManwon: Long,
        val periodLowDealManwon: Long,
        // 호가 범위 요약
        val askingPoints: List<AskingRangePoint>,
        val startMinAskingManwon: Long,
        val startMaxAskingManwon: Long,
        val endMinAskingManwon: Long,
        val endMaxAskingManwon: Long,
        val askingMinDiffManwon: Long,
        val askingMaxDiffManwon: Long,
        val hasAskingChange: Boolean,
        val latestAskingUnitCount: Int
    )

    data class PairwiseGapSummary(
        val baseSlotId: String,
        val baseLabel: String,
        val targetSlotId: String,
        val targetLabel: String,
        val targetColorIndex: Int,
        /** 최근 실거래 기준 가격 차이 (target - base) */
        val endRealGapManwon: Long?,
        /** 기간 시작 시점 실거래 차이 (target - base) */
        val startRealGapManwon: Long?,
        /** 기간 동안 실거래 격차 변화량 (endGap - startGap) */
        val realGapDeltaManwon: Long?,
        /** 최신 최저호가 기준 가격 차이 (target - base) */
        val currentAskingMinGapManwon: Long?
    )

    data class ComparisonAnalysis(
        val tradeTypeCode: String,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val slots: List<SlotComparisonSummary>,
        val gapsFromFirstSlot: List<PairwiseGapSummary>
    )

    /** 전용면적을 표준 평형 대역 키(예: 59, 74, 84, 101, 114)로 변환합니다. */
    fun exclusiveAreaToBandKey(exclusiveArea: Double): Int {
        if (exclusiveArea <= 0.0) return 0
        return when {
            exclusiveArea < 36.0 -> ((exclusiveArea / 8.0).roundToInt() * 8).coerceAtLeast(16)
            exclusiveArea < 44.0 -> 39
            exclusiveArea < 54.0 -> 49
            exclusiveArea < 65.0 -> 59
            exclusiveArea < 71.0 -> 68
            exclusiveArea < 79.5 -> 74
            exclusiveArea < 91.0 -> 84
            exclusiveArea < 107.0 -> 101
            exclusiveArea < 123.0 -> 114
            exclusiveArea < 145.0 -> 135
            else -> (exclusiveArea / 15.0).roundToInt() * 15
        }
    }

    /** 한 단지의 평형 목록을 전용면적 대역별 묶음(예: 25평대 묶음, 34평대 묶음)으로 그룹화합니다. */
    fun groupIntoPyeongBands(pyeongList: List<ComplexPyeongInfo>): List<PyeongBand> {
        if (pyeongList.isEmpty()) return emptyList()

        return pyeongList
            .groupBy { exclusiveAreaToBandKey(it.exclusiveAreaDouble) }
            .entries
            .sortedBy { it.key }
            .map { (bandKey, members) ->
                val pyeongNums = members.mapNotNull { info ->
                    info.pyeongText.takeWhile { it.isDigit() }.toIntOrNull()
                        ?: (info.supplyAreaDouble / 3.3058).roundToInt().takeIf { it > 0 }
                }
                val modePyeong = pyeongNums
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key
                val minPyeong = pyeongNums.minOrNull()
                val maxPyeong = pyeongNums.maxOrNull()

                val pyeongRangeText = when {
                    minPyeong == null || maxPyeong == null -> "전용 ${bandKey}㎡대"
                    minPyeong == maxPyeong -> "${minPyeong}평"
                    maxPyeong - minPyeong <= 2 && modePyeong != null -> "${modePyeong}평대"
                    else -> "${minPyeong}~${maxPyeong}평"
                }

                val title = if (members.size > 1) {
                    "${pyeongRangeText} 묶음 (${members.size}타입)"
                } else {
                    "${members.first().areaName} (${members.first().pyeongText})"
                }

                val typeNames = members.joinToString(", ") { it.areaName }
                val subtitle = if (bandKey > 0) {
                    "전용 ${bandKey}㎡대 · $typeNames"
                } else {
                    typeNames
                }

                val presetLabel = if (modePyeong != null && bandKey > 0) {
                    "전용 ${bandKey}㎡ (${modePyeong}평대)"
                } else if (bandKey > 0) {
                    "전용 ${bandKey}㎡대"
                } else {
                    pyeongRangeText
                }

                PyeongBand(
                    bandKey = bandKey,
                    title = title,
                    subtitle = subtitle,
                    shortPresetLabel = presetLabel,
                    pyeongs = members
                )
            }
    }

    /** 여러 단지의 평형 목록에서 공통/대표 전용면적 대역 프리셋 목록을 추출합니다. */
    fun extractCommonBandPresets(pyeongLists: List<List<ComplexPyeongInfo>>): List<PyeongBand> {
        val allBands = pyeongLists.map { groupIntoPyeongBands(it) }
        val nonEmpty = allBands.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()

        val byKey = LinkedHashMap<Int, MutableList<PyeongBand>>()
        nonEmpty.flatten().forEach { band ->
            byKey.getOrPut(band.bandKey) { mutableListOf() }.add(band)
        }

        return byKey.entries
            .sortedBy { it.key }
            .map { (key, bands) ->
                // 가장 흔한 평수 표기를 대표 프리셋 라벨로 사용
                val representative = bands.maxByOrNull { it.pyeongs.size } ?: bands.first()
                representative.copy(bandKey = key)
            }
    }

    /**
     * 단지에 특정 전용면적 대역([targetBandKey])을 적용할 때 선택할 `areaNo` 집합을 고릅니다.
     * - [asBundle] = true 이면 해당 대역의 모든 타입(예: 84A·84B·83C 전체)을 묶음으로 반환
     * - [asBundle] = false 이면 해당 대역의 대표 단일 타입 1개만 반환
     * - 단지에 정확히 같은 대역이 없으면 전용면적 차이가 8㎡ 이내인 가장 가까운 대역을 대신 고르고,
     *   그마저 없으면 `null`을 돌려 기존 선택을 유지하게 합니다.
     */
    fun selectAreasForBand(
        pyeongList: List<ComplexPyeongInfo>,
        targetBandKey: Int,
        asBundle: Boolean
    ): Set<String>? {
        if (pyeongList.isEmpty()) return null
        val bands = groupIntoPyeongBands(pyeongList)
        val exact = bands.find { it.bandKey == targetBandKey }
        val chosenBand = exact ?: bands
            .minByOrNull { abs(it.bandKey - targetBandKey) }
            ?.takeIf { abs(it.bandKey - targetBandKey) <= 8 }
            ?: return null

        return if (asBundle) {
            chosenBand.areaNos
        } else {
            setOf(chosenBand.pyeongs.first().areaNo)
        }
    }

    /** 초기 슬롯 생성 시 기본으로 고를 평형(국민평형 84㎡대 우선 → 없으면 59㎡대 → 첫 번째 대역). */
    fun defaultAreaSelection(
        pyeongList: List<ComplexPyeongInfo>,
        preferBundle: Boolean = true
    ): Set<String> {
        if (pyeongList.isEmpty()) return emptySet()
        val bands = groupIntoPyeongBands(pyeongList)
        val preferred = bands.find { it.bandKey == 84 }
            ?: bands.find { it.bandKey == 59 }
            ?: bands.first()
        return if (preferBundle) preferred.areaNos else setOf(preferred.pyeongs.first().areaNo)
    }

    /** 슬롯에 표시할 선택 평형 요약 문구 (묶음 선택인지 개별 타입 선택인지 명확히 구분). */
    fun formatSlotAreaLabel(
        pyeongList: List<ComplexPyeongInfo>,
        selectedAreaNos: Set<String>,
        isBundleSelection: Boolean
    ): String {
        if (pyeongList.isEmpty()) return "평형 정보 없음"
        if (selectedAreaNos.isEmpty()) return "전체 평형"

        val selected = pyeongList.filter { it.areaNo in selectedAreaNos }
        if (selected.isEmpty()) return "선택 평형"

        if (selected.size == 1) {
            val p = selected.first()
            return "${p.areaName} (${p.pyeongText})"
        }

        // 같은 전용면적 대역 전체를 묶음으로 고른 경우 "34평대 묶음 (84A㎡ 외 2개)" 형태로 표시
        val matchingBand = groupIntoPyeongBands(pyeongList).find { it.areaNos == selectedAreaNos }
        if (matchingBand != null && isBundleSelection) {
            return matchingBand.title
        }

        return if (selected.size == 2) {
            "${selected[0].areaName}·${selected[1].areaName}"
        } else {
            "${selected[0].areaName} 외 ${selected.size - 1}개"
        }
    }

    /** 기간 슬라이더 비율(0f..1f)을 시작일·종료일로 변환합니다 (최소 7일 간격 보장). */
    fun fractionsToDates(
        minBound: LocalDate,
        maxBound: LocalDate,
        startFraction: Float,
        endFraction: Float,
        minSpanDays: Long = 7L
    ): Pair<LocalDate, LocalDate> {
        val totalDays = ChronoUnit.DAYS.between(minBound, maxBound).coerceAtLeast(1L)
        val rawStart = (totalDays * startFraction.coerceIn(0f, 1f)).roundToLong()
        val rawEnd = (totalDays * endFraction.coerceIn(0f, 1f)).roundToLong()

        val effectiveSpan = minSpanDays.coerceAtMost(totalDays)
        var s = minOf(rawStart, rawEnd)
        var e = maxOf(rawStart, rawEnd)
        if (e - s < effectiveSpan) {
            if (s + effectiveSpan <= totalDays) {
                e = s + effectiveSpan
            } else {
                e = totalDays
                s = (totalDays - effectiveSpan).coerceAtLeast(0L)
            }
        }
        return minBound.plusDays(s) to minBound.plusDays(e)
    }

    fun datesToFractions(
        minBound: LocalDate,
        maxBound: LocalDate,
        startDate: LocalDate,
        endDate: LocalDate
    ): ClosedFloatingPointRange<Float> {
        val totalDays = ChronoUnit.DAYS.between(minBound, maxBound).coerceAtLeast(1L).toFloat()
        val sDays = ChronoUnit.DAYS.between(minBound, startDate).toFloat().coerceIn(0f, totalDays)
        val eDays = ChronoUnit.DAYS.between(minBound, endDate).toFloat().coerceIn(sDays, totalDays)
        return (sDays / totalDays)..(eDays / totalDays)
    }

    fun formatDurationSummary(startDate: LocalDate, endDate: LocalDate): String {
        val days = ChronoUnit.DAYS.between(startDate, endDate).coerceAtLeast(0L)
        val totalMonths = ChronoUnit.MONTHS.between(startDate, endDate)
        val durationLabel = when {
            totalMonths >= 12 -> {
                val yrs = totalMonths / 12
                val remMonths = totalMonths % 12
                if (remMonths > 0) "${yrs}년 ${remMonths}개월" else "${yrs}년"
            }
            totalMonths >= 1 -> "${totalMonths}개월"
            else -> "${days + 1}일"
        }
        return "${formatDotDate(startDate)} ~ ${formatDotDate(endDate)} ($durationLabel)"
    }

    private fun formatDotDate(date: LocalDate): String =
        String.format("%04d.%02d.%02d", date.year, date.monthValue, date.dayOfMonth)

    /**
     * 모든 비교 슬롯의 실거래가·호가 범위 시계열과 기간 변화·단지 간 격차를 한 번에 계산합니다.
     */
    fun analyze(
        slots: List<ComparisonSlotInput>,
        tradeTypeCode: String,
        startDate: LocalDate,
        endDate: LocalDate
    ): ComparisonAnalysis {
        val spanDays = ChronoUnit.DAYS.between(startDate, endDate).coerceAtLeast(1L)
        val summaries = slots.map { slot ->
            buildSlotSummary(slot, tradeTypeCode, startDate, endDate, spanDays)
        }
        val gaps = buildPairwiseGaps(summaries)
        return ComparisonAnalysis(
            tradeTypeCode = tradeTypeCode,
            startDate = startDate,
            endDate = endDate,
            slots = summaries,
            gapsFromFirstSlot = gaps
        )
    }

    private fun buildSlotSummary(
        slot: ComparisonSlotInput,
        tradeTypeCode: String,
        startDate: LocalDate,
        endDate: LocalDate,
        spanDays: Long
    ): SlotComparisonSummary {
        val areaLabel = formatSlotAreaLabel(slot.pyeongList, slot.selectedAreaNos, slot.isBundleSelection)

        // 1) 실거래가 필터링 및 시간순 정렬 (해제/취소 거래 제외)
        val matchedDeals = slot.realTransactions
            .asSequence()
            .filter { tx ->
                !tx.isCancelled &&
                    tx.tradeTypeCode == tradeTypeCode &&
                    tx.dealPriceManwon > 0L &&
                    DetailFilterMatcher.matchesArea(
                        selectedAreaNos = slot.selectedAreaNos,
                        pyeongs = slot.pyeongList,
                        itemAreaNo = tx.areaNo,
                        itemAreaName = tx.areaName,
                        itemExclusiveArea = tx.exclusiveArea
                    )
            }
            .mapNotNull { tx ->
                val date = runCatching { LocalDate.of(tx.tradeYear, tx.tradeMonth, tx.tradeDate) }.getOrNull()
                    ?: return@mapNotNull null
                if (date < startDate || date > endDate) return@mapNotNull null
                DealScatterPoint(
                    date = date,
                    epochDay = date.toEpochDay(),
                    priceManwon = tx.dealPriceManwon,
                    areaName = tx.areaName,
                    floor = tx.floor
                )
            }
            .sortedBy { it.epochDay }
            .toList()

        val trendPoints = bucketDealsIntoTrend(matchedDeals, spanDays)

        val startRealPrice = trendPoints.firstOrNull()?.avgPriceManwon ?: 0L
        val endRealPrice = trendPoints.lastOrNull()?.avgPriceManwon ?: 0L
        val hasRealChange = trendPoints.size >= 2 && startRealPrice > 0L && endRealPrice > 0L
        val realDiff = if (hasRealChange) endRealPrice - startRealPrice else 0L
        val realRate = if (hasRealChange) {
            kotlin.math.round((realDiff.toDouble() / startRealPrice.toDouble()) * 1000.0) / 10.0
        } else {
            0.0
        }
        val latestDeal = matchedDeals.lastOrNull()
        val highDeal = matchedDeals.maxOfOrNull { it.priceManwon } ?: 0L
        val lowDeal = matchedDeals.minOfOrNull { it.priceManwon } ?: 0L

        // 2) 호가 범위 집계 (선택한 평형/묶음 기준)
        val aggregatedSnapshots = DetailFilterMatcher.aggregateDailySnapshots(
            allSnapshots = slot.dailySnapshots,
            selectedAreaNos = slot.selectedAreaNos
        )

        val askingPoints = aggregatedSnapshots.mapNotNull { snap ->
            val date = runCatching { LocalDate.parse(snap.date) }.getOrNull() ?: return@mapNotNull null
            if (date < startDate || date > endDate) return@mapNotNull null

            val minP = if (tradeTypeCode == "B1") snap.leaseMinPriceManwon else snap.dealMinPriceManwon
            val maxP = if (tradeTypeCode == "B1") snap.leaseMaxPriceManwon else snap.dealMaxPriceManwon
            val avgP = if (tradeTypeCode == "B1") snap.leaseAvgPriceManwon else snap.dealAvgPriceManwon
            val cnt = if (tradeTypeCode == "B1") snap.leaseCount else snap.dealCount
            if (minP <= 0L || maxP <= 0L) return@mapNotNull null

            AskingRangePoint(
                date = date,
                epochDay = date.toEpochDay(),
                dateLabel = String.format("%02d.%02d", date.monthValue, date.dayOfMonth),
                minPriceManwon = minP,
                maxPriceManwon = maxOf(minP, maxP),
                avgPriceManwon = if (avgP > 0L) avgP else (minP + maxP) / 2L,
                unitCount = cnt
            )
        }.sortedBy { it.epochDay }

        val firstAsk = askingPoints.firstOrNull()
        val lastAsk = askingPoints.lastOrNull()
        val hasAskingChange = askingPoints.size >= 2 && firstAsk != null && lastAsk != null

        return SlotComparisonSummary(
            slotId = slot.slotId,
            colorIndex = slot.colorIndex,
            complexNo = slot.complexNo,
            complexName = slot.complexName,
            areaSummaryLabel = areaLabel,
            isRegistered = slot.isRegistered,
            scatterPoints = matchedDeals,
            trendPoints = trendPoints,
            totalDealCount = matchedDeals.size,
            startRealPriceManwon = startRealPrice,
            endRealPriceManwon = endRealPrice,
            latestSingleDealManwon = latestDeal?.priceManwon ?: 0L,
            latestSingleDealDate = latestDeal?.date?.let { formatDotDate(it) }.orEmpty(),
            realPriceDiffManwon = realDiff,
            realPriceChangeRate = realRate,
            hasRealPriceChange = hasRealChange,
            periodHighDealManwon = highDeal,
            periodLowDealManwon = lowDeal,
            askingPoints = askingPoints,
            startMinAskingManwon = firstAsk?.minPriceManwon ?: 0L,
            startMaxAskingManwon = firstAsk?.maxPriceManwon ?: 0L,
            endMinAskingManwon = lastAsk?.minPriceManwon ?: 0L,
            endMaxAskingManwon = lastAsk?.maxPriceManwon ?: 0L,
            askingMinDiffManwon = if (hasAskingChange) lastAsk!!.minPriceManwon - firstAsk!!.minPriceManwon else 0L,
            askingMaxDiffManwon = if (hasAskingChange) lastAsk!!.maxPriceManwon - firstAsk!!.maxPriceManwon else 0L,
            hasAskingChange = hasAskingChange,
            latestAskingUnitCount = lastAsk?.unitCount ?: 0
        )
    }

    /**
     * 조회 기간 길이에 맞춰 실거래 점들을 일별 / 주별 / 월별 대표 시계열로 묶습니다.
     */
    private fun bucketDealsIntoTrend(
        deals: List<DealScatterPoint>,
        spanDays: Long
    ): List<RealTxTrendPoint> {
        if (deals.isEmpty()) return emptyList()

        return when {
            spanDays <= 62L -> {
                deals.groupBy { it.date }.entries.sortedBy { it.key }.map { (date, group) ->
                    toTrendPoint(
                        representativeDate = date,
                        label = String.format("%02d.%02d", date.monthValue, date.dayOfMonth),
                        group = group
                    )
                }
            }
            spanDays <= 210L -> {
                // 7일 단위 버킷 (주가 흐름처럼 단기 추세를 매끄럽게 연결)
                val originEpoch = deals.first().epochDay
                deals.groupBy { (it.epochDay - originEpoch) / 7L }.entries.sortedBy { it.key }.map { (_, group) ->
                    val avgEpoch = group.map { it.epochDay }.average().roundToLong()
                    val repDate = LocalDate.ofEpochDay(avgEpoch)
                    toTrendPoint(
                        representativeDate = repDate,
                        label = String.format("%02d.%02d", repDate.monthValue, repDate.dayOfMonth),
                        group = group
                    )
                }
            }
            else -> {
                deals.groupBy { YearMonth.from(it.date) }.entries.sortedBy { it.key }.map { (ym, group) ->
                    val avgEpoch = group.map { it.epochDay }.average().roundToLong()
                    val repDate = LocalDate.ofEpochDay(avgEpoch)
                    toTrendPoint(
                        representativeDate = repDate,
                        label = String.format("%02d.%02d", ym.year % 100, ym.monthValue),
                        group = group
                    )
                }
            }
        }
    }

    private fun toTrendPoint(
        representativeDate: LocalDate,
        label: String,
        group: List<DealScatterPoint>
    ): RealTxTrendPoint {
        val avg = group.map { it.priceManwon }.average().roundToLong()
        val min = group.minOf { it.priceManwon }
        val max = group.maxOf { it.priceManwon }
        return RealTxTrendPoint(
            date = representativeDate,
            epochDay = representativeDate.toEpochDay(),
            bucketLabel = label,
            avgPriceManwon = avg,
            minPriceManwon = min,
            maxPriceManwon = max,
            dealCount = group.size
        )
    }

    private fun buildPairwiseGaps(summaries: List<SlotComparisonSummary>): List<PairwiseGapSummary> {
        if (summaries.size < 2) return emptyList()
        val base = summaries.first()
        val baseShort = "${base.complexName} (${base.areaSummaryLabel})"

        return summaries.drop(1).map { target ->
            val targetShort = "${target.complexName} (${target.areaSummaryLabel})"
            val endRealGap = if (base.endRealPriceManwon > 0L && target.endRealPriceManwon > 0L) {
                target.endRealPriceManwon - base.endRealPriceManwon
            } else {
                null
            }
            val startRealGap = if (base.hasRealPriceChange && target.hasRealPriceChange) {
                target.startRealPriceManwon - base.startRealPriceManwon
            } else {
                null
            }
            val realGapDelta = if (endRealGap != null && startRealGap != null) {
                endRealGap - startRealGap
            } else {
                null
            }
            val askingMinGap = if (base.endMinAskingManwon > 0L && target.endMinAskingManwon > 0L) {
                target.endMinAskingManwon - base.endMinAskingManwon
            } else {
                null
            }

            PairwiseGapSummary(
                baseSlotId = base.slotId,
                baseLabel = baseShort,
                targetSlotId = target.slotId,
                targetLabel = targetShort,
                targetColorIndex = target.colorIndex,
                endRealGapManwon = endRealGap,
                startRealGapManwon = startRealGap,
                realGapDeltaManwon = realGapDelta,
                currentAskingMinGapManwon = askingMinGap
            )
        }
    }
}
