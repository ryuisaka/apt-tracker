package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * 국토교통부 실거래가 내역과 앱 DB에 누적된 매물 스냅샷(세대 단위 이력)을 교차 대조해
 * 어떤 노출 종료 매물(세대)이 실제 거래된 것인지 추론하는 엔진.
 *
 * 판정 원리:
 * 1) 노출 종료 매물 한정 (현재 노출 중인 활성 매물 배제)
 *    - 실거래가에 등재되었다는 것은 이미 본계약서를 작성하고 실거래 신고까지 마쳤다는 뜻이며,
 *      계약 체결 후에는 매물 광고를 내리는 것이 원칙이므로 현재까지 노출 중인 매물은 매칭 대상에서 제외
 *    - 과거 일시 종료되었다가 최신 수집일 현재 다시 노출 중(동일 세대 ID 또는 동일 동·층·타입 정원 충족)인
 *      재등록·복귀 세대 역시 미거래 매물로 배제
 * 2) 하드 조건 필터링
 *    - 동일 거래유형(매매/전세/월세) 및 동일 세부 평형 타입(areaNo / areaName)
 *    - 층수 호환성: 구체 층수 매물(예: 15/29)은 실거래 층(15층)과 정확히 일치해야 하며,
 *      비노출 층수 매물(예: 중/29)은 총층수 대비 해당 저/중/고 비율 범위 안에 들어야 함
 *    - 공시가격 세대 구조 교차 검증: 동별 호수 공시가격이 수집된 단지에서는 해당 동·층에 해당 평형 세대가
 *      실제로 존재하는지 대조해 불가능한 동을 배제
 *    - 시점 타당성: 실거래 계약일(신고일이 아닌 실제 계약서 작성일) 전후 가계약~본계약 직후 광고 정리 범위
 *      (-14일 ~ +14일, 수집 공백이 있었던 경우 직전 수집일 다음 날~종료 감지일 구간 기준) 내 종료된 매물만 허용하며,
 *      계약일 이후에야 새로 확인·등록된 단기 매물은 배제
 *    - 호가 ↔ 실거래가 괴리율: 통상적인 네고·조정 범위 내인지 검증(특수관계인 저가 직거래 오매칭 방지)
 * 3) 다중 시그널 신뢰도 점수(Score) 산정 + 1:1 배타 매칭(동일 종료 매물이 여러 거래에 중복 배정되지 않도록 보장)
 */
object RealTxListingMatcher {

    enum class MatchConfidence(val label: String) {
        HIGH("유력"),
        MEDIUM("추정"),
        LOW("후보")
    }

    data class MatchedUnitCandidate(
        val unit: ListingUnit,
        val score: Int,
        val confidence: MatchConfidence,
        val isRemoved: Boolean,
        /** 노출 종료 감지일(YYYY-MM-DD) */
        val statusDate: String,
        val isExactFloorMatch: Boolean,
        /** 실거래가 - 기준 호가 (만원). 월세에서 보증금이 같으면 월세 차액 */
        val priceDiffFromAskManwon: Long,
        val isRentDiff: Boolean = false,
        /** 매칭 비교에 사용된 세대 기준 호가(보증금·매매가, 만원) */
        val matchedAskPriceManwon: Long = unit.minPriceManwon,
        /** 월세(B2)에서 매칭된 실제 광고 조건의 월세(만원) */
        val matchedAskRentManwon: Long = unit.representative.rentPriceManwon
    ) {
        fun describeUnit(): String {
            val rep = unit.representative
            val dong = rep.buildingName.trim()
            val floor = if (rep.floorInfo.isNotBlank()) "${rep.floorInfo}층" else ""
            return listOf(dong, floor).filter { it.isNotBlank() }.joinToString(" ")
                .ifBlank { rep.areaName }
        }

        fun describeStatusAndAsk(): String {
            val shortDate = statusDate.takeLast(5).replace("-", ".")
            val statusLabel = if (isRemoved) "$shortDate 종료" else "현재 노출 중"
            val askText = if (unit.representative.tradeTypeCode == "B2" && matchedAskRentManwon > 0L) {
                "${PriceParser.formatManwon(matchedAskPriceManwon)}/${matchedAskRentManwon}만"
            } else {
                PriceParser.formatManwon(matchedAskPriceManwon)
            }
            return "$statusLabel · 호가 $askText"
        }

        fun describePriceGap(): String {
            if (priceDiffFromAskManwon == 0L) return "호가 동일"
            val absVal = abs(priceDiffFromAskManwon)
            val formatted = if (isRentDiff) "${absVal}만" else PriceParser.formatManwon(absVal)
            return if (priceDiffFromAskManwon < 0L) "▼ $formatted" else "▲ $formatted"
        }
    }

    data class RealTxMatchResult(
        val txKey: String,
        val primary: MatchedUnitCandidate,
        val alternatives: List<MatchedUnitCandidate>
    )

    data class InferredUnitDeal(
        val transaction: RealTransactionEntity,
        val confidence: MatchConfidence,
        val score: Int,
        val priceDiffFromAskManwon: Long,
        val isRentDiff: Boolean,
        /** 이 실거래가 매칭된 세대의 최종 노출 종료일(YYYY-MM-DD) */
        val statusDate: String = ""
    )

    data class MatchingReport(
        val byTxKey: Map<String, RealTxMatchResult> = emptyMap(),
        val byUnitId: Map<String, InferredUnitDeal> = emptyMap()
    )

    private data class RentQuote(
        val depositManwon: Long,
        val monthlyRentManwon: Long
    )

    private data class CandidateEntry(
        val unit: ListingUnit,
        val statusDate: String,
        val removedDate: LocalDate,
        /** 직전 수집일 다음 날 또는 순차 광고 철회 시작일(수집 공백 최대 MAX_SYNC_GAP_SLACK_DAYS 한도) */
        val earliestRemovalDate: LocalDate,
        /** 앱 미실행으로 인한 순수 수집 공백 일수(매일 수집 시 0) */
        val syncGapDays: Long,
        /** 세대에 속했던 광고들의 가장 이른 확인매물일자(파싱 가능한 값이 없으면 null) */
        val earliestConfirmDate: LocalDate?,
        /** 월세(B2) 세대의 실제 개별 광고별 (보증금, 월세) 조건 목록 */
        val rentQuotes: List<RentQuote>
    )

    fun transactionKey(tx: RealTransactionEntity): String {
        if (tx.id > 0L) return "ID_${tx.id}"
        return "${tx.tradeTypeCode}|${tx.areaNo}|${tx.areaName}|${tx.buildingName}|${tx.formattedDate}|${tx.floor}|${tx.dealPriceManwon}|${tx.monthlyRentManwon}|${tx.isCancelled}"
    }

    fun matchAll(
        transactions: List<RealTransactionEntity>,
        removedArticles: List<ArticleSnapshotEntity>,
        latestArticles: List<ArticleSnapshotEntity>,
        pyeongs: List<ComplexPyeongInfo>,
        officialPrices: List<OfficialPriceEntity> = emptyList(),
        snapshotDates: List<String> = emptyList()
    ): MatchingReport {
        if (transactions.isEmpty() || (removedArticles.isEmpty() && latestArticles.isEmpty())) {
            return MatchingReport()
        }

        val structureIndex = DongFloorAreaIndex.build(officialPrices, pyeongs)
        val candidates = buildCandidatePool(
            removedArticles = removedArticles,
            latestArticles = latestArticles,
            pyeongs = pyeongs,
            structureIndex = structureIndex,
            snapshotDates = snapshotDates
        )
        if (candidates.isEmpty()) return MatchingReport()

        data class RawScore(
            val txIdx: Int,
            val candIdx: Int,
            override val score: Int,
            override val isExactFloorMatch: Boolean,
            val isPromptRemoval: Boolean,
            val daysDiffAbs: Long,
            override val priceDiff: Long,
            override val isRentDiff: Boolean,
            override val matchedAskPriceManwon: Long,
            override val matchedAskRentManwon: Long
        ) : AnyScore

        val rawScoresByTx = HashMap<Int, MutableList<RawScore>>()
        val rawScoresByCand = HashMap<Int, MutableList<RawScore>>()

        for (txIdx in transactions.indices) {
            val tx = transactions[txIdx]
            if (tx.isCancelled) continue
            val txDate = parseTxDate(tx) ?: continue
            val txFloorSpec = ArticleIdentityMatcher.parseFloorSpec(tx.floor)
            val txFloor = txFloorSpec.exactFloorNumber ?: continue

            for (candIdx in candidates.indices) {
                val entry = candidates[candIdx]
                val evaluated = evaluatePair(
                    tx = tx,
                    txDate = txDate,
                    txFloor = txFloor,
                    entry = entry,
                    pyeongs = pyeongs,
                    structureIndex = structureIndex
                ) ?: continue

                val raw = RawScore(
                    txIdx = txIdx,
                    candIdx = candIdx,
                    score = evaluated.score,
                    isExactFloorMatch = evaluated.isExactFloorMatch,
                    isPromptRemoval = evaluated.isPromptRemoval,
                    daysDiffAbs = evaluated.daysDiffAbs,
                    priceDiff = evaluated.priceDiff,
                    isRentDiff = evaluated.isRentDiff,
                    matchedAskPriceManwon = evaluated.matchedAskPriceManwon,
                    matchedAskRentManwon = evaluated.matchedAskRentManwon
                )
                rawScoresByTx.getOrPut(txIdx) { mutableListOf() }.add(raw)
                rawScoresByCand.getOrPut(candIdx) { mutableListOf() }.add(raw)
            }
        }

        if (rawScoresByTx.isEmpty()) return MatchingReport()

        // 모든 (실거래, 종료 후보 세대) 쌍을 점수 높은 순 → 계약일-종료일 간격 짧은 순으로 정렬해
        // 동일 종료 매물이 두 개의 다른 실거래에 중복으로 1순위 배정되지 않도록 1:1 배타 배정합니다.
        val allPairs = rawScoresByTx.values.flatten().sortedWith(
            compareByDescending<RawScore> { it.score }
                .thenBy { it.daysDiffAbs }
                .thenBy { abs(it.priceDiff) }
        )

        val assignedTxIndices = HashSet<Int>()
        val claimedRemovedCandIndices = HashSet<Int>()
        val primaryByTxIdx = HashMap<Int, RawScore>()

        for (pair in allPairs) {
            if (pair.txIdx in assignedTxIndices) continue
            if (pair.candIdx in claimedRemovedCandIndices) continue

            assignedTxIndices.add(pair.txIdx)
            claimedRemovedCandIndices.add(pair.candIdx)
            primaryByTxIdx[pair.txIdx] = pair
        }

        val byTxKey = HashMap<String, RealTxMatchResult>()
        val byUnitId = HashMap<String, InferredUnitDeal>()

        for ((txIdx, primaryRaw) in primaryByTxIdx) {
            val tx = transactions[txIdx]
            val txAll = rawScoresByTx[txIdx].orEmpty()
                .filter { raw ->
                    raw.candIdx == primaryRaw.candIdx ||
                        raw.candIdx !in claimedRemovedCandIndices
                }
                .sortedWith(
                    compareByDescending<RawScore> { it.candIdx == primaryRaw.candIdx }
                        .thenByDescending { it.score }
                        .thenBy { it.daysDiffAbs }
                )

            val secondCandScore = txAll.getOrNull(1)?.score ?: 0
            // 반대로 종료 매물은 1건인데 같은 층·인접 시점의 다른 미배정(또는 더 낮은 점수 배정) 실거래도 이 매물에 높은 점수를 받는 경우,
            // 어느 실거래가 이 매물인지 단정할 수 없으므로 경합 점수로 반영해 '유력' 과신을 방지합니다.
            val competingTxScore = rawScoresByCand[primaryRaw.candIdx].orEmpty()
                .filter { other ->
                    other.txIdx != txIdx &&
                        other.score > (primaryByTxIdx[other.txIdx]?.score ?: 0)
                }
                .maxOfOrNull { it.score } ?: 0
            val effectiveRunnerUpScore = maxOf(secondCandScore, competingTxScore)

            val primaryConf = classifyConfidence(
                primaryRaw.score,
                effectiveRunnerUpScore,
                primaryRaw.isPromptRemoval
            )
            val primaryCand = toCandidateModel(candidates[primaryRaw.candIdx], primaryRaw, primaryConf)

            val alternatives = txAll.drop(1)
                .filter { primaryRaw.score - it.score <= ALTERNATIVE_SCORE_WINDOW }
                .take(MAX_ALTERNATIVES)
                .map { altRaw ->
                    val altConf = classifyConfidence(altRaw.score, primaryRaw.score, altRaw.isPromptRemoval)
                    toCandidateModel(candidates[altRaw.candIdx], altRaw, altConf)
                }

            val key = transactionKey(tx)
            byTxKey[key] = RealTxMatchResult(
                txKey = key,
                primary = primaryCand,
                alternatives = alternatives
            )

            val unitId = primaryCand.unit.unitId
            if (primaryRaw.score >= REVERSE_BADGE_MIN_SCORE && unitId !in byUnitId) {
                byUnitId[unitId] = InferredUnitDeal(
                    transaction = tx,
                    confidence = primaryConf,
                    score = primaryRaw.score,
                    priceDiffFromAskManwon = primaryRaw.priceDiff,
                    isRentDiff = primaryRaw.isRentDiff,
                    statusDate = primaryCand.statusDate
                )
            }
        }

        return MatchingReport(byTxKey = byTxKey, byUnitId = byUnitId)
    }

    private fun toCandidateModel(
        entry: CandidateEntry,
        raw: AnyScore,
        confidence: MatchConfidence
    ): MatchedUnitCandidate = MatchedUnitCandidate(
        unit = entry.unit,
        score = raw.score,
        confidence = confidence,
        isRemoved = true,
        statusDate = entry.statusDate,
        isExactFloorMatch = raw.isExactFloorMatch,
        priceDiffFromAskManwon = raw.priceDiff,
        isRentDiff = raw.isRentDiff,
        matchedAskPriceManwon = raw.matchedAskPriceManwon,
        matchedAskRentManwon = raw.matchedAskRentManwon
    )

    private interface AnyScore {
        val score: Int
        val isExactFloorMatch: Boolean
        val priceDiff: Long
        val isRentDiff: Boolean
        val matchedAskPriceManwon: Long
        val matchedAskRentManwon: Long
    }

    private data class PairEvaluation(
        override val score: Int,
        override val isExactFloorMatch: Boolean,
        val isPromptRemoval: Boolean,
        val daysDiffAbs: Long,
        override val priceDiff: Long,
        override val isRentDiff: Boolean,
        override val matchedAskPriceManwon: Long,
        override val matchedAskRentManwon: Long
    ) : AnyScore

    private fun buildCandidatePool(
        removedArticles: List<ArticleSnapshotEntity>,
        latestArticles: List<ArticleSnapshotEntity>,
        pyeongs: List<ComplexPyeongInfo>,
        structureIndex: DongFloorAreaIndex,
        snapshotDates: List<String>
    ): List<CandidateEntry> {
        val latestDate = latestArticles.maxOfOrNull { it.date }.orEmpty()
        val parsedLatestDate = parseIsoDate(latestDate)
        val activeLatest = latestArticles.filter { it.isActive }
        val activeUnits = ListingUnit.fromArticles(activeLatest)
        val activeUnitIds = activeUnits.map { it.unitId }.toHashSet()
        val earliestActiveConfirmByUnitId: Map<String, LocalDate> = activeLatest
            .groupBy { it.effectiveUnitId }
            .mapNotNull { (unitId, ads) ->
                val minConfirm = ads.mapNotNull { parseConfirmDate(it.articleConfirmYmd) }.minOrNull()
                if (minConfirm != null) unitId to minConfirm else null
            }
            .toMap()

        // 최신 수집일에 노출 중인 구체 층수 세대를 (거래유형|동|층|평형) 별로 색인화:
        // 다른 중개사·변경된 호가로 재등록되어 새 unitId 를 부여받은 경우에도 현재 노출 중인 집이면 종료 후보에서 배제합니다.
        val activeExactBySlot = HashMap<String, MutableList<ListingUnit>>()
        for (activeUnit in activeUnits) {
            val rep = activeUnit.representative
            val dong = DetailFilterMatcher.normalizeDong(rep.buildingName)
            val floor = ArticleIdentityMatcher.parseFloorSpec(rep.floorInfo).exactFloorNumber
            val areaKey = resolveCanonicalAreaKey(rep.areaNo, rep.areaName, pyeongs)
            if (dong.isNotEmpty() && floor != null && areaKey.isNotEmpty()) {
                activeExactBySlot.getOrPut("${rep.tradeTypeCode}|$dong|$floor|$areaKey") { mutableListOf() }
                    .add(activeUnit)
            }
        }

        val combinedClosingRows = (
            removedArticles.filter {
                it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED ||
                    it.changeStatus == ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN
            } + latestArticles.filter {
                it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED ||
                    it.changeStatus == ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN
            }
            ).distinctBy { "${it.date}|${it.articleNo}|${it.changeStatus}" }
        if (combinedClosingRows.isEmpty()) return emptyList()

        val sortedSnapshotDates = (
            snapshotDates +
                latestArticles.map { it.date } +
                combinedClosingRows.map { it.date }
            )
            .mapNotNull { parseIsoDate(it) }
            .distinct()
            .sorted()

        val entries = mutableListOf<CandidateEntry>()

        // 실제로 최종 노출 종료(CHANGE_REMOVED)된 세대만 후보로 구성합니다.
        // 실거래에 등재된 계약 건은 이미 계약서를 작성하고 광고를 내린 상태여야 하므로 현재 노출 중인 매물은 포함하지 않습니다.
        combinedClosingRows
            .groupBy { it.effectiveUnitId }
            .forEach { (unitId, rows) ->
                val removedOnlyRows = rows.filter { it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED }
                if (removedOnlyRows.isEmpty()) return@forEach

                val lastRemovedDate = removedOnlyRows.maxOf { it.date }
                val parsedRemovedDate = parseIsoDate(lastRemovedDate) ?: return@forEach

                // 1) 동일 세대 ID 가 최신 수집일에 다시 활성화되어 노출 중이면 거래 완료 매물이 아님
                if (unitId in activeUnitIds && (latestDate.isEmpty() || latestDate >= lastRemovedDate)) {
                    return@forEach
                }

                // 여러 중개사가 올린 세대는 계약 직후 거래 중개사부터 먼저 광고를 내리고(AD_WITHDRAWN),
                // 며칠 뒤 마지막 중개사 광고가 내려갈 때 비로소 REMOVED 가 기록됩니다.
                // 최종 종료일 직전 CLOSING_WAVE_DAYS 이내에 먼저 내려간 같은 세대 광고들을 함께 묶어
                // 거래 중개사의 구체 층수·실제 최저 호가·광고 철회 시작일을 복원합니다.
                val waveStartFloor = parsedRemovedDate.minusDays(CLOSING_WAVE_DAYS)
                val closingWaveRows = rows
                    .filter { row ->
                        val d = parseIsoDate(row.date)
                        d != null && !d.isBefore(waveStartFloor) && !d.isAfter(parsedRemovedDate)
                    }
                    .ifEmpty { removedOnlyRows.filter { it.date == lastRemovedDate } }

                val firstWaveDate = closingWaveRows
                    .mapNotNull { parseIsoDate(it.date) }
                    .minOrNull() ?: parsedRemovedDate

                val dedupedWaveAds = closingWaveRows
                    .groupBy { it.articleNo }
                    .values
                    .map { sameNoRows -> sameNoRows.maxByOrNull { it.date }!! }

                // 동일 세대 광고 중 하나라도 구체 층수(예: 15/29)가 있었다면 비노출 층수(예: 중/29) 최저가 광고에도 층수를 보강해
                // 대표 광고가 최저 호가와 구체 층수를 모두 유지하도록 합니다.
                val exactFloorSource = dedupedWaveAds.firstOrNull { it.isExactFloor && it.floorInfo.isNotBlank() }
                    ?: rows.firstOrNull { it.isExactFloor && it.floorInfo.isNotBlank() }

                val normalizedForUnit = dedupedWaveAds.map { ad ->
                    val withFloor = if (exactFloorSource != null && !ad.isExactFloor) {
                        ad.copy(floorInfo = exactFloorSource.floorInfo, isExactFloor = true)
                    } else {
                        ad
                    }
                    withFloor.copy(
                        date = lastRemovedDate,
                        changeStatus = ArticleSnapshotEntity.CHANGE_REMOVED
                    )
                }

                val unit = ListingUnit.fromArticles(normalizedForUnit).firstOrNull() ?: return@forEach

                // 2) 새 unitId 로 재등록되어 현재 여전히 노출 중인 동일 세대인지 교차 검증
                if (parsedLatestDate != null && !parsedLatestDate.isBefore(parsedRemovedDate)) {
                    val daysSinceRemoved = ChronoUnit.DAYS.between(parsedRemovedDate, parsedLatestDate)
                    if (daysSinceRemoved <= RELIST_SUPPRESSION_DAYS &&
                        isPhysicalUnitStillActive(
                            removedUnit = unit,
                            parsedRemovedDate = parsedRemovedDate,
                            pyeongs = pyeongs,
                            structureIndex = structureIndex,
                            activeExactBySlot = activeExactBySlot,
                            earliestActiveConfirmByUnitId = earliestActiveConfirmByUnitId
                        )
                    ) {
                        return@forEach
                    }
                }

                val prevSnapshotDate = sortedSnapshotDates.lastOrNull { it.isBefore(firstWaveDate) }
                val earliestRemovalDate = if (prevSnapshotDate != null) {
                    maxOf(
                        prevSnapshotDate.plusDays(1),
                        firstWaveDate.minusDays(MAX_SYNC_GAP_SLACK_DAYS)
                    )
                } else {
                    firstWaveDate
                }
                val syncGapDays = ChronoUnit.DAYS.between(earliestRemovalDate, firstWaveDate).coerceAtLeast(0L)

                val earliestConfirmDate = rows
                    .mapNotNull { parseConfirmDate(it.articleConfirmYmd) }
                    .minOrNull()

                val rentQuotes = if (unit.representative.tradeTypeCode == "B2") {
                    normalizedForUnit
                        .filter { it.priceManwon > 0L || it.rentPriceManwon > 0L }
                        .map { RentQuote(it.priceManwon, it.rentPriceManwon) }
                        .distinct()
                } else {
                    emptyList()
                }

                entries.add(
                    CandidateEntry(
                        unit = unit,
                        statusDate = lastRemovedDate,
                        removedDate = parsedRemovedDate,
                        earliestRemovalDate = earliestRemovalDate,
                        syncGapDays = syncGapDays,
                        earliestConfirmDate = earliestConfirmDate,
                        rentQuotes = rentQuotes
                    )
                )
            }

        return entries
    }

    /**
     * 종료 기록된 구체 층수 세대가 다른 중개사·변경된 호가로 재등록되어(새 unitId)
     * 최신 수집일 현재 여전히 매물로 나와 있는지 판별합니다.
     */
    private fun isPhysicalUnitStillActive(
        removedUnit: ListingUnit,
        parsedRemovedDate: LocalDate,
        pyeongs: List<ComplexPyeongInfo>,
        structureIndex: DongFloorAreaIndex,
        activeExactBySlot: Map<String, List<ListingUnit>>,
        earliestActiveConfirmByUnitId: Map<String, LocalDate>
    ): Boolean {
        val rep = removedUnit.representative
        val dong = DetailFilterMatcher.normalizeDong(rep.buildingName)
        val floor = ArticleIdentityMatcher.parseFloorSpec(rep.floorInfo).exactFloorNumber
        val areaKey = resolveCanonicalAreaKey(rep.areaNo, rep.areaName, pyeongs)
        if (dong.isEmpty() || floor == null || areaKey.isEmpty()) return false

        val activeInSlot = activeExactBySlot["${rep.tradeTypeCode}|$dong|$floor|$areaKey"].orEmpty()
        if (activeInSlot.isEmpty()) return false

        val totalHouseholds = structureIndex.householdCount(dong, floor, areaKey)
        if (totalHouseholds != null && totalHouseholds > 0) {
            // 해당 동·층·평형의 전체 세대 수만큼 현재 매물이 모두 나와 있다면 팔려서 빠진 세대가 없음
            return activeInSlot.size >= totalHouseholds
        }

        // 공시가격 세대 구조가 아직 없는 경우:
        // 종료일 이전부터 이미 확인·노출 중이던 별개 옆집 매물(confirmDate < removedDate)은 제외하고,
        // 종료일 이후에 올라온 동일 동·층·평형·향(상충 속성 없음) 활성 세대가 있을 때만 재등록으로 간주합니다.
        val remDir = rep.direction.trim()
        return activeInSlot.any { active ->
            val activeConfirm = earliestActiveConfirmByUnitId[active.unitId]
            if (activeConfirm != null && activeConfirm.isBefore(parsedRemovedDate)) {
                return@any false
            }
            val actRep = active.representative
            val actDir = actRep.direction.trim()
            val sameDirection = remDir.isEmpty() || actDir.isEmpty() || remDir == actDir
            sameDirection && !ArticleIdentityMatcher.hasConflictingUnitAttributes(
                rep.articleFeatureDesc,
                actRep.articleFeatureDesc
            )
        }
    }

    private fun evaluatePair(
        tx: RealTransactionEntity,
        txDate: LocalDate,
        txFloor: Int,
        entry: CandidateEntry,
        pyeongs: List<ComplexPyeongInfo>,
        structureIndex: DongFloorAreaIndex
    ): PairEvaluation? {
        val unit = entry.unit
        val rep = unit.representative

        // 1. 거래유형 일치
        if (tx.tradeTypeCode != rep.tradeTypeCode) return null

        // 2. 평형(세부 타입) 일치
        if (!isSameAreaType(tx, rep, pyeongs)) return null

        // 3. 계약일 이후에야 새로 확인·등록된 매물 배제 (계약 시점에 존재하지 않던 단기 매물 오매칭 방지)
        if (entry.earliestConfirmDate != null && entry.earliestConfirmDate.isAfter(txDate.plusDays(1))) {
            return null
        }

        // 4. 동 정보 일치 (실거래에 동이 명시된 경우) 및 공시가격 동·층·평형 구조 교차 검증
        val candDong = DetailFilterMatcher.normalizeDong(rep.buildingName)
        if (tx.buildingName.isNotBlank() && candDong.isNotEmpty()) {
            if (DetailFilterMatcher.normalizeDong(tx.buildingName) != candDong) return null
        }

        val resolvedAreaKey = resolveCanonicalAreaKey(tx.areaNo, tx.areaName, pyeongs)
        if (candDong.isNotEmpty() && !structureIndex.isPossible(candDong, txFloor, resolvedAreaKey)) {
            return null
        }

        // 5. 층수 호환성 검증
        val candFloorSpec = ArticleIdentityMatcher.parseFloorSpec(rep.floorInfo)
        val candTotalFloor = candFloorSpec.totalFloorPart.removeSuffix("층").toIntOrNull()
        if (candTotalFloor != null && candTotalFloor > 0 && txFloor > candTotalFloor) {
            return null
        }

        val floorScore: Int
        val isExactFloorMatch: Boolean
        if (candFloorSpec.isExactFloor) {
            if (candFloorSpec.exactFloorNumber != txFloor) return null
            floorScore = 45
            isExactFloorMatch = true
        } else {
            val syntheticExact = if (candFloorSpec.totalFloorPart.isNotBlank()) {
                "$txFloor/${candFloorSpec.totalFloorPart}"
            } else {
                "$txFloor"
            }
            if (!ListingUnitGrouper.areFloorsCompatible(syntheticExact, rep.floorInfo)) {
                return null
            }
            floorScore = 22
            isExactFloorMatch = false
        }

        // 6. 계약일 ↔ 노출 종료일 시점 타당성
        // 실거래 계약일은 신고일이 아닌 실제 계약서 작성일이므로, 가계약~본계약 직후(계약일 전후 2주 이내)에 매물이 내려가야 합니다.
        val effectiveDaysFromTx = when {
            txDate.isBefore(entry.earliestRemovalDate) -> ChronoUnit.DAYS.between(txDate, entry.earliestRemovalDate)
            txDate.isAfter(entry.removedDate) -> ChronoUnit.DAYS.between(txDate, entry.removedDate)
            else -> 0L
        }
        val baseTimingScore = when {
            effectiveDaysFromTx in -5L..5L -> 30
            effectiveDaysFromTx in -10L..-6L || effectiveDaysFromTx in 6L..9L -> 22
            effectiveDaysFromTx in -14L..-11L || effectiveDaysFromTx in 10L..14L -> 14
            else -> return null
        }
        val gapPenalty = ((entry.syncGapDays * 2L) / 3L).toInt().coerceAtMost(10)
        val timingScore = (baseTimingScore - gapPenalty).coerceAtLeast(8)
        val isPromptRemoval = effectiveDaysFromTx in -10L..9L && entry.syncGapDays <= 5L

        // 7. 호가 ↔ 실거래가 가격 근접도
        val priceEval = evaluatePriceProximity(tx, unit, entry.rentQuotes) ?: return null

        // 8. 동 구조 보너스
        var structureBonus = 0
        if (tx.buildingName.isNotBlank() && candDong.isNotEmpty() &&
            DetailFilterMatcher.normalizeDong(tx.buildingName) == candDong
        ) {
            structureBonus += 15
        }
        if (candDong.isNotEmpty()) {
            structureBonus += structureIndex.structureBonus(candDong, txFloor, resolvedAreaKey)
        }

        val totalScore = floorScore + timingScore + priceEval.score + structureBonus
        if (totalScore < MIN_MATCH_SCORE) return null

        val daysToFinalRemoved = abs(ChronoUnit.DAYS.between(txDate, entry.removedDate))
        return PairEvaluation(
            score = totalScore,
            isExactFloorMatch = isExactFloorMatch,
            isPromptRemoval = isPromptRemoval,
            daysDiffAbs = abs(effectiveDaysFromTx) * 10L + entry.syncGapDays * 5L + daysToFinalRemoved,
            priceDiff = priceEval.diffManwon,
            isRentDiff = priceEval.isRentDiff,
            matchedAskPriceManwon = priceEval.matchedAskPriceManwon,
            matchedAskRentManwon = priceEval.matchedAskRentManwon
        )
    }

    private data class PriceEvaluation(
        val score: Int,
        val diffManwon: Long,
        val isRentDiff: Boolean,
        val matchedAskPriceManwon: Long,
        val matchedAskRentManwon: Long = 0L
    )

    private fun evaluatePriceProximity(
        tx: RealTransactionEntity,
        unit: ListingUnit,
        rentQuotes: List<RentQuote>
    ): PriceEvaluation? {
        val minAsk = unit.minPriceManwon
        val maxAsk = unit.maxPriceManwon.coerceAtLeast(minAsk)

        if (tx.tradeTypeCode == "B2") {
            if (tx.dealPriceManwon <= 0L && tx.monthlyRentManwon <= 0L) return null
            val quotes = rentQuotes.ifEmpty {
                val rep = unit.representative
                if (rep.priceManwon > 0L || rep.rentPriceManwon > 0L) {
                    listOf(RentQuote(rep.priceManwon, rep.rentPriceManwon))
                } else {
                    emptyList()
                }
            }
            if (quotes.isEmpty()) return null

            val txConverted = tx.dealPriceManwon + tx.monthlyRentManwon * RENT_CONVERSION_MULTIPLIER
            val convertedValues = quotes.map { it.depositManwon + it.monthlyRentManwon * RENT_CONVERSION_MULTIPLIER }
            val minConverted = convertedValues.minOrNull() ?: 0L
            val maxConverted = convertedValues.maxOrNull() ?: 0L
            val isBetweenAdvertisedOptions = quotes.size >= 2 && txConverted in minConverted..maxConverted

            // 세대에 등록된 실제 개별 광고의 (보증금, 월세) 쌍 각각과 대조해 가장 잘 맞는 조건을 선택합니다.
            var bestEval: PriceEvaluation? = null
            var bestConvGap = Double.MAX_VALUE

            for (quote in quotes) {
                val askDeposit = quote.depositManwon
                val askRent = quote.monthlyRentManwon
                val askConverted = askDeposit + askRent * RENT_CONVERSION_MULTIPLIER
                if (askConverted <= 0L) continue

                val depositDiff = tx.dealPriceManwon - askDeposit
                val rentDiff = tx.monthlyRentManwon - askRent
                val convGapRatio = abs(txConverted - askConverted).toDouble() / askConverted.toDouble()
                if (convGapRatio > 0.18 && !isBetweenAdvertisedOptions) continue

                val baseScore = when {
                    depositDiff == 0L && abs(rentDiff) <= 5L -> 25
                    abs(depositDiff) <= 1_000L && abs(rentDiff) <= 15L -> 22
                    convGapRatio <= 0.05 -> 18
                    convGapRatio <= 0.10 -> 12
                    else -> 6
                }
                // 두 보증금/월세 광고 조건 사이로 보증금·월세 비율을 조율해 계약한 경우(환산보증금 범위 내) 점수 보정
                val score = if (isBetweenAdvertisedOptions) maxOf(baseScore, 20) else baseScore
                val candidateEval = if (depositDiff == 0L && askRent > 0L) {
                    PriceEvaluation(
                        score = score,
                        diffManwon = rentDiff,
                        isRentDiff = true,
                        matchedAskPriceManwon = askDeposit,
                        matchedAskRentManwon = askRent
                    )
                } else {
                    PriceEvaluation(
                        score = score,
                        diffManwon = depositDiff,
                        isRentDiff = false,
                        matchedAskPriceManwon = askDeposit,
                        matchedAskRentManwon = askRent
                    )
                }

                if (bestEval == null ||
                    candidateEval.score > bestEval.score ||
                    (candidateEval.score == bestEval.score && convGapRatio < bestConvGap)
                ) {
                    bestEval = candidateEval
                    bestConvGap = convGapRatio
                }
            }
            return bestEval
        }

        // 매매(A1) · 전세(B1)
        if (minAsk <= 0L || tx.dealPriceManwon <= 0L) return null
        val deal = tx.dealPriceManwon
        val diffFromMin = deal - minAsk

        // 중개사별 최저~최고 호가 범위 안에 정확히 들어온 경우
        if (deal in minAsk..maxAsk) {
            return PriceEvaluation(
                score = 25,
                diffManwon = diffFromMin,
                isRentDiff = false,
                matchedAskPriceManwon = minAsk
            )
        }

        val ratioFromMin = diffFromMin.toDouble() / minAsk.toDouble()
        val ratioFromMax = (deal - maxAsk).toDouble() / maxAsk.toDouble()

        // 최저 호가 대비 12% 초과 급락(특수관계인 직거래 등) 또는 최고 호가 대비 5% 초과 급등은 다른 조건 거래로 배제
        if (ratioFromMin < -0.12 || ratioFromMax > 0.05) return null

        val score = when {
            ratioFromMin in -0.03..0.0 -> 23 // 0~3% 일반 네고
            ratioFromMin in -0.06..-0.03 || ratioFromMax in 0.0..0.02 -> 17
            ratioFromMin in -0.09..-0.06 || ratioFromMax in 0.02..0.05 -> 10
            else -> 4
        }
        return PriceEvaluation(
            score = score,
            diffManwon = diffFromMin,
            isRentDiff = false,
            matchedAskPriceManwon = minAsk
        )
    }

    private fun isSameAreaType(
        tx: RealTransactionEntity,
        article: ArticleSnapshotEntity,
        pyeongs: List<ComplexPyeongInfo>
    ): Boolean {
        val txKey = resolveCanonicalAreaKey(tx.areaNo, tx.areaName, pyeongs)
        val artKey = resolveCanonicalAreaKey(article.areaNo, article.areaName, pyeongs)
        if (txKey.isNotEmpty() && artKey.isNotEmpty()) {
            return txKey.equals(artKey, ignoreCase = true)
        }
        if (tx.exclusiveArea > 0.0 && article.exclusiveArea > 0.0) {
            return abs(tx.exclusiveArea - article.exclusiveArea) < 0.5
        }
        return false
    }

    private fun resolveCanonicalAreaKey(
        areaNo: String,
        areaName: String,
        pyeongs: List<ComplexPyeongInfo>
    ): String {
        val normName = DetailFilterMatcher.normalizeAreaName(areaName)
        if (areaNo.isNotBlank()) {
            val byNo = pyeongs.find { it.areaNo == areaNo }
            if (byNo != null) return byNo.areaNo
        }
        if (normName.isNotEmpty()) {
            val byName = pyeongs.find {
                DetailFilterMatcher.normalizeAreaName(it.areaName).equals(normName, ignoreCase = true)
            }
            if (byName != null) return byName.areaNo
        }
        return areaNo.ifBlank { normName }
    }

    private fun classifyConfidence(
        topScore: Int,
        runnerUpScore: Int,
        isPromptRemoval: Boolean
    ): MatchConfidence {
        val margin = topScore - runnerUpScore
        return when {
            topScore >= 85 && margin >= 12 && isPromptRemoval -> MatchConfidence.HIGH
            topScore >= 65 -> MatchConfidence.MEDIUM
            else -> MatchConfidence.LOW
        }
    }

    private fun parseTxDate(tx: RealTransactionEntity): LocalDate? {
        return try {
            if (tx.tradeYear > 0 && tx.tradeMonth in 1..12 && tx.tradeDate in 1..31) {
                LocalDate.of(tx.tradeYear, tx.tradeMonth, tx.tradeDate)
            } else {
                parseIsoDate(tx.formattedDate.replace(".", "-"))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseIsoDate(dateStr: String): LocalDate? {
        if (dateStr.length < 10) return null
        return try {
            LocalDate.parse(dateStr.take(10))
        } catch (_: Exception) {
            null
        }
    }

    private fun parseConfirmDate(raw: String): LocalDate? {
        if (raw.isBlank()) return null
        val digits = raw.filter { it.isDigit() }
        return try {
            when (digits.length) {
                8 -> LocalDate.of(
                    digits.substring(0, 4).toInt(),
                    digits.substring(4, 6).toInt(),
                    digits.substring(6, 8).toInt()
                )
                6 -> LocalDate.of(
                    2000 + digits.substring(0, 2).toInt(),
                    digits.substring(2, 4).toInt(),
                    digits.substring(4, 6).toInt()
                )
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 공시가격 테이블의 (동, 호수, 평형) 세대 지도를 이용해
     * 등기 완료로 확정된 `(동, 층, 세부 타입)`에 실제 존재하는 호수 목록(오름차순, 예: `["301호"]` 또는 `["301호", "304호"]`)을 역산합니다.
     */
    fun resolveHoCandidates(
        buildingName: String,
        floorText: String,
        areaNo: String,
        areaName: String,
        officialPrices: List<OfficialPriceEntity>,
        pyeongs: List<ComplexPyeongInfo>
    ): List<String> {
        val dong = DetailFilterMatcher.normalizeDong(buildingName)
        if (dong.isEmpty() || officialPrices.isEmpty()) return emptyList()
        val floor = ArticleIdentityMatcher.parseFloorSpec(floorText).exactFloorNumber ?: return emptyList()
        val areaKey = resolveCanonicalAreaKey(areaNo, areaName, pyeongs)
        if (areaKey.isEmpty()) return emptyList()

        val index = DongFloorAreaIndex.build(officialPrices, pyeongs)
        return index.hoCandidates(dong, floor, areaKey)
    }

    internal fun canonicalAreaKey(
        areaNo: String,
        areaName: String,
        pyeongs: List<ComplexPyeongInfo>
    ): String = resolveCanonicalAreaKey(areaNo, areaName, pyeongs)

    /**
     * 공시가격의 동·호수(예: 104동 1502호 → 15층) 데이터를 활용해
     * 특정 동·층에 해당 평형 타입이 실제로 존재하는지 및 몇 세대(어떤 호수)가 존재하는지 검증합니다.
     */
    private class DongFloorAreaIndex private constructor(
        private val dongsByFloorAndArea: Map<String, Set<String>>,
        private val hoSetByDongFloorArea: Map<String, Set<String>>,
        private val coveredDongs: Set<String>,
        private val hoIndexedDongs: Set<String>
    ) {
        fun isPossible(normalizedDong: String, floor: Int, canonicalAreaKey: String): Boolean {
            if (canonicalAreaKey.isEmpty() || normalizedDong !in coveredDongs) return true
            val validDongs = dongsByFloorAndArea["$floor|$canonicalAreaKey"] ?: return true
            // 다른 동에는 해당 층·타입 세대가 분명히 존재하는데 이 동에만 없다면 구조상 불가능한 동으로 배제
            return validDongs.isEmpty() || normalizedDong in validDongs
        }

        fun householdCount(normalizedDong: String, floor: Int, canonicalAreaKey: String): Int? {
            if (canonicalAreaKey.isEmpty() || normalizedDong !in coveredDongs) return null
            return hoSetByDongFloorArea["$normalizedDong|$floor|$canonicalAreaKey"]?.size ?: 0
        }

        fun hoCandidates(normalizedDong: String, floor: Int, canonicalAreaKey: String): List<String> {
            if (canonicalAreaKey.isEmpty() || normalizedDong !in hoIndexedDongs) return emptyList()
            val rawHos = hoSetByDongFloorArea["$normalizedDong|$floor|$canonicalAreaKey"] ?: return emptyList()
            return rawHos
                .sortedWith(compareBy<String> { it.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it })
                .map { "${it}호" }
        }

        fun structureBonus(normalizedDong: String, floor: Int, canonicalAreaKey: String): Int {
            if (canonicalAreaKey.isEmpty()) return 0
            val validDongs = dongsByFloorAndArea["$floor|$canonicalAreaKey"] ?: return 0
            if (normalizedDong !in validDongs) return 0
            return if (validDongs.size == 1) 14 else 6
        }

        companion object {
            private val digitsRegex = Regex("""^\d{3,5}$""")

            fun build(
                officialPrices: List<OfficialPriceEntity>,
                pyeongs: List<ComplexPyeongInfo>
            ): DongFloorAreaIndex {
                if (officialPrices.isEmpty()) {
                    return DongFloorAreaIndex(emptyMap(), emptyMap(), emptySet(), emptySet())
                }

                val map = HashMap<String, MutableSet<String>>()
                val hoMap = HashMap<String, MutableSet<String>>()
                val dongDistinctHos = HashMap<String, MutableSet<String>>()

                for (op in officialPrices) {
                    if (DetailFilterMatcher.isComplexWideLabel(op.dongName)) continue
                    val dong = DetailFilterMatcher.normalizeDong(op.dongName)
                    if (dong.isEmpty()) continue
                    val hoDigits = op.hoName.trim().removeSuffix("호").trim()
                    if (!digitsRegex.matches(hoDigits)) continue
                    val hoNum = hoDigits.toIntOrNull() ?: continue
                    val floor = hoNum / 100
                    if (floor <= 0) continue

                    val areaKey = resolveCanonicalAreaKey(op.areaNo, op.areaName, pyeongs)
                    if (areaKey.isEmpty()) continue

                    map.getOrPut("$floor|$areaKey") { HashSet() }.add(dong)
                    hoMap.getOrPut("$dong|$floor|$areaKey") { HashSet() }.add(hoDigits)
                    dongDistinctHos.getOrPut(dong) { HashSet() }.add(hoDigits)
                }

                val covered = dongDistinctHos.filterValues { it.size >= 5 }.keys
                val hoIndexed = dongDistinctHos.filterValues { it.size >= 2 }.keys
                return DongFloorAreaIndex(map, hoMap, covered, hoIndexed)
            }
        }
    }

    private const val RENT_CONVERSION_MULTIPLIER = 220L
    private const val RELIST_SUPPRESSION_DAYS = 60L
    private const val MAX_SYNC_GAP_SLACK_DAYS = 14L
    private const val CLOSING_WAVE_DAYS = 10L
    private const val MIN_MATCH_SCORE = 55
    private const val REVERSE_BADGE_MIN_SCORE = 65
    private const val ALTERNATIVE_SCORE_WINDOW = 14
    private const val MAX_ALTERNATIVES = 2
}
