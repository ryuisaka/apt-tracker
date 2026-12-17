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
 * 어떤 매물(세대)이 실제 거래된 것인지 추론하는 엔진.
 *
 * 판정 원리:
 * 1) 하드 조건 필터링
 *    - 동일 거래유형(매매/전세/월세) 및 동일 세부 평형 타입(areaNo / areaName)
 *    - 층수 호환성: 구체 층수 매물(예: 15/29)은 실거래 층(15층)과 정확히 일치해야 하며,
 *      비노출 층수 매물(예: 중/29)은 총층수 대비 해당 저/중/고 비율 범위 안에 들어야 함
 *    - 공시가격 세대 구조 교차 검증: 동별 호수 공시가격이 수집된 단지에서는 해당 동·층에 해당 평형 세대가
 *      실제로 존재하는지 대조해 불가능한 동을 배제
 *    - 시점 타당성: 계약일 기준 가계약~실거래 신고 지연 범위를 감안한 노출 종료 시점(-14일 ~ +45일) 또는 최근 활성 매물
 *    - 호가 ↔ 실거래가 괴리율: 통상적인 네고·조정 범위 내인지 검증(특수관계인 저가 직거래 오매칭 방지)
 * 2) 다중 시그널 신뢰도 점수(Score) 산정 + 1:1 배타 매칭(동일 종료 매물이 여러 거래에 중복 배정되지 않도록 보장)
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
        /** 노출 종료일(YYYY-MM-DD) 또는 활성 매물의 마지막 수집일 */
        val statusDate: String,
        val isExactFloorMatch: Boolean,
        /** 실거래가 - 세대 최저 호가 (만원). 월세에서 보증금이 같으면 월세 차액 */
        val priceDiffFromAskManwon: Long,
        val isRentDiff: Boolean = false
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
            val askText = if (unit.representative.tradeTypeCode == "B2" && unit.minRentPriceManwon > 0L) {
                "${PriceParser.formatManwon(unit.minPriceManwon)}/${unit.minRentPriceManwon}만"
            } else {
                PriceParser.formatManwon(unit.minPriceManwon)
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
        val isRentDiff: Boolean
    )

    data class MatchingReport(
        val byTxKey: Map<String, RealTxMatchResult> = emptyMap(),
        val byUnitId: Map<String, InferredUnitDeal> = emptyMap()
    )

    private data class CandidateEntry(
        val unit: ListingUnit,
        val isRemoved: Boolean,
        val statusDate: String,
        val parsedDate: LocalDate?
    )

    fun transactionKey(tx: RealTransactionEntity): String {
        if (tx.id > 0L) return "ID_${tx.id}"
        return "${tx.tradeTypeCode}|${tx.areaNo}|${tx.areaName}|${tx.formattedDate}|${tx.floor}|${tx.dealPriceManwon}|${tx.monthlyRentManwon}"
    }

    fun matchAll(
        transactions: List<RealTransactionEntity>,
        removedArticles: List<ArticleSnapshotEntity>,
        latestArticles: List<ArticleSnapshotEntity>,
        pyeongs: List<ComplexPyeongInfo>,
        officialPrices: List<OfficialPriceEntity> = emptyList()
    ): MatchingReport {
        if (transactions.isEmpty() || (removedArticles.isEmpty() && latestArticles.isEmpty())) {
            return MatchingReport()
        }

        val candidates = buildCandidatePool(removedArticles, latestArticles)
        if (candidates.isEmpty()) return MatchingReport()

        val structureIndex = DongFloorAreaIndex.build(officialPrices, pyeongs)

        data class RawScore(
            val txIdx: Int,
            val candIdx: Int,
            override val score: Int,
            override val isExactFloorMatch: Boolean,
            val daysDiffAbs: Long,
            override val priceDiff: Long,
            override val isRentDiff: Boolean
        ) : AnyScore

        val rawScoresByTx = HashMap<Int, MutableList<RawScore>>()

        for (txIdx in transactions.indices) {
            val tx = transactions[txIdx]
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

                rawScoresByTx.getOrPut(txIdx) { mutableListOf() }.add(
                    RawScore(
                        txIdx = txIdx,
                        candIdx = candIdx,
                        score = evaluated.score,
                        isExactFloorMatch = evaluated.isExactFloorMatch,
                        daysDiffAbs = evaluated.daysDiffAbs,
                        priceDiff = evaluated.priceDiff,
                        isRentDiff = evaluated.isRentDiff
                    )
                )
            }
        }

        if (rawScoresByTx.isEmpty()) return MatchingReport()

        // 모든 (실거래, 후보 세대) 쌍을 점수 높은 순 → 계약일-종료일 간격 짧은 순으로 정렬해
        // 동일 종료 매물이 두 개의 다른 실거래에 중복으로 1순위 배정되지 않도록 1:1 우선 배정합니다.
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
            val cand = candidates[pair.candIdx]
            if (cand.isRemoved && pair.candIdx in claimedRemovedCandIndices) continue

            assignedTxIndices.add(pair.txIdx)
            if (cand.isRemoved) {
                claimedRemovedCandIndices.add(pair.candIdx)
            }
            primaryByTxIdx[pair.txIdx] = pair
        }

        val byTxKey = HashMap<String, RealTxMatchResult>()
        val byUnitId = HashMap<String, InferredUnitDeal>()

        for ((txIdx, primaryRaw) in primaryByTxIdx) {
            val tx = transactions[txIdx]
            val txAll = rawScoresByTx[txIdx].orEmpty()
                .filter { raw ->
                    raw.candIdx == primaryRaw.candIdx ||
                        !candidates[raw.candIdx].isRemoved ||
                        raw.candIdx !in claimedRemovedCandIndices
                }
                .sortedWith(
                    compareByDescending<RawScore> { it.candIdx == primaryRaw.candIdx }
                        .thenByDescending { it.score }
                        .thenBy { it.daysDiffAbs }
                )

            val secondScore = txAll.getOrNull(1)?.score ?: 0
            val primaryConf = classifyConfidence(primaryRaw.score, secondScore)
            val primaryCand = toCandidateModel(candidates[primaryRaw.candIdx], primaryRaw, primaryConf)

            val alternatives = txAll.drop(1)
                .filter { primaryRaw.score - it.score <= ALTERNATIVE_SCORE_WINDOW }
                .take(MAX_ALTERNATIVES)
                .map { altRaw ->
                    val altConf = classifyConfidence(altRaw.score, primaryRaw.score)
                    toCandidateModel(candidates[altRaw.candIdx], altRaw, altConf)
                }

            val key = transactionKey(tx)
            byTxKey[key] = RealTxMatchResult(
                txKey = key,
                primary = primaryCand,
                alternatives = alternatives
            )

            val unitId = primaryCand.unit.unitId
            if (primaryCand.isRemoved && primaryRaw.score >= REVERSE_BADGE_MIN_SCORE && unitId !in byUnitId) {
                byUnitId[unitId] = InferredUnitDeal(
                    transaction = tx,
                    confidence = primaryConf,
                    score = primaryRaw.score,
                    priceDiffFromAskManwon = primaryRaw.priceDiff,
                    isRentDiff = primaryRaw.isRentDiff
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
        isRemoved = entry.isRemoved,
        statusDate = entry.statusDate,
        isExactFloorMatch = raw.isExactFloorMatch,
        priceDiffFromAskManwon = raw.priceDiff,
        isRentDiff = raw.isRentDiff
    )

    private interface AnyScore {
        val score: Int
        val isExactFloorMatch: Boolean
        val priceDiff: Long
        val isRentDiff: Boolean
    }

    private data class PairEvaluation(
        override val score: Int,
        override val isExactFloorMatch: Boolean,
        val daysDiffAbs: Long,
        override val priceDiff: Long,
        override val isRentDiff: Boolean
    ) : AnyScore

    private fun buildCandidatePool(
        removedArticles: List<ArticleSnapshotEntity>,
        latestArticles: List<ArticleSnapshotEntity>
    ): List<CandidateEntry> {
        val latestDate = latestArticles.maxOfOrNull { it.date }.orEmpty()
        val activeLatest = latestArticles.filter { it.isActive }
        val activeUnits = ListingUnit.fromArticles(activeLatest)
        val activeUnitIds = activeUnits.map { it.unitId }.toHashSet()

        val combinedRemoved = (removedArticles + latestArticles.filter { it.changeStatus == ArticleSnapshotEntity.CHANGE_REMOVED })
            .distinctBy { "${it.date}|${it.articleNo}" }

        val entries = mutableListOf<CandidateEntry>()

        // 1) 노출 종료된 세대: 현재 다시 활성화된 세대(일시 미노출 후 복귀·재등록)는 제외하고,
        //    각 세대의 가장 최근 종료일 기록을 후보로 사용합니다.
        combinedRemoved
            .groupBy { it.effectiveUnitId }
            .forEach { (unitId, rows) ->
                val lastRemovedDate = rows.maxOf { it.date }
                if (unitId in activeUnitIds && latestDate > lastRemovedDate) {
                    return@forEach
                }
                val lastDayRows = rows.filter { it.date == lastRemovedDate }
                // 과거 광고 중 구체 층수가 있었는데 마지막 날 광고에만 비노출 층수가 남은 경우 층수 정보 보강
                val exactFloorFallback = rows.firstOrNull { it.isExactFloor && it.floorInfo.isNotBlank() }
                val enrichedRows = if (exactFloorFallback != null && lastDayRows.none { it.isExactFloor }) {
                    lastDayRows.map {
                        it.copy(floorInfo = exactFloorFallback.floorInfo, isExactFloor = true)
                    }
                } else {
                    lastDayRows
                }

                val unit = ListingUnit.fromArticles(enrichedRows).firstOrNull() ?: return@forEach
                entries.add(
                    CandidateEntry(
                        unit = unit,
                        isRemoved = true,
                        statusDate = lastRemovedDate,
                        parsedDate = parseIsoDate(lastRemovedDate)
                    )
                )
            }

        // 2) 아직 노출 중인 세대(계약 직후 중개사가 아직 광고를 내리지 않은 경우 대비)
        val parsedLatestDate = parseIsoDate(latestDate)
        activeUnits.forEach { unit ->
            entries.add(
                CandidateEntry(
                    unit = unit,
                    isRemoved = false,
                    statusDate = latestDate,
                    parsedDate = parsedLatestDate
                )
            )
        }

        return entries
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

        // 3. 동 정보 일치 (실거래에 동이 명시된 경우) 및 공시가격 동·층·평형 구조 교차 검증
        val candDong = DetailFilterMatcher.normalizeDong(rep.buildingName)
        if (tx.buildingName.isNotBlank() && candDong.isNotEmpty()) {
            if (DetailFilterMatcher.normalizeDong(tx.buildingName) != candDong) return null
        }

        val resolvedAreaKey = resolveCanonicalAreaKey(tx.areaNo, tx.areaName, pyeongs)
        if (candDong.isNotEmpty() && !structureIndex.isPossible(candDong, txFloor, resolvedAreaKey)) {
            return null
        }

        // 4. 층수 호환성 검증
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

        // 5. 계약일 ↔ 노출 종료일(또는 현재 노출일) 시점 타당성
        val statusDate = entry.parsedDate ?: return null
        val daysFromTx = ChronoUnit.DAYS.between(txDate, statusDate)
        val timingScore = if (entry.isRemoved) {
            when {
                daysFromTx in -3L..14L -> 30
                daysFromTx in -7L..-4L || daysFromTx in 15L..30L -> 22
                daysFromTx in -14L..-8L || daysFromTx in 31L..45L -> 14
                else -> return null
            }
        } else {
            // 아직 광고가 내려가지 않은 매물은 최근 계약 건(-3일 ~ +30일)에 한해서만 낮은 점수로 후보 허용
            if (daysFromTx in -3L..30L) 6 else return null
        }

        // 6. 호가 ↔ 실거래가 가격 근접도
        val priceEval = evaluatePriceProximity(tx, unit) ?: return null

        // 7. 동 구조 보너스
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

        return PairEvaluation(
            score = totalScore,
            isExactFloorMatch = isExactFloorMatch,
            daysDiffAbs = abs(daysFromTx),
            priceDiff = priceEval.diffManwon,
            isRentDiff = priceEval.isRentDiff
        )
    }

    private data class PriceEvaluation(
        val score: Int,
        val diffManwon: Long,
        val isRentDiff: Boolean
    )

    private fun evaluatePriceProximity(
        tx: RealTransactionEntity,
        unit: ListingUnit
    ): PriceEvaluation? {
        val minAsk = unit.minPriceManwon
        val maxAsk = unit.maxPriceManwon.coerceAtLeast(minAsk)

        if (tx.tradeTypeCode == "B2") {
            // 월세: 보증금+월세 환산보증금(전월세전환율 약 5.5% 기준: 월세 * 220)으로 전체 규모 유사도를 평가
            val askRent = unit.minRentPriceManwon
            if (minAsk <= 0L && askRent <= 0L) return null
            if (tx.dealPriceManwon <= 0L && tx.monthlyRentManwon <= 0L) return null

            val depositDiff = tx.dealPriceManwon - minAsk
            val rentDiff = tx.monthlyRentManwon - askRent
            val askConverted = minAsk + askRent * RENT_CONVERSION_MULTIPLIER
            val txConverted = tx.dealPriceManwon + tx.monthlyRentManwon * RENT_CONVERSION_MULTIPLIER
            if (askConverted <= 0L) return null

            val convGapRatio = abs(txConverted - askConverted).toDouble() / askConverted.toDouble()
            if (convGapRatio > 0.18) return null

            val score = when {
                depositDiff == 0L && abs(rentDiff) <= 5L -> 25
                abs(depositDiff) <= 1_000L && abs(rentDiff) <= 15L -> 22
                convGapRatio <= 0.05 -> 18
                convGapRatio <= 0.10 -> 12
                else -> 6
            }
            return if (depositDiff == 0L && askRent > 0L) {
                PriceEvaluation(score = score, diffManwon = rentDiff, isRentDiff = true)
            } else {
                PriceEvaluation(score = score, diffManwon = depositDiff, isRentDiff = false)
            }
        }

        // 매매(A1) · 전세(B1)
        if (minAsk <= 0L || tx.dealPriceManwon <= 0L) return null
        val deal = tx.dealPriceManwon
        val diffFromMin = deal - minAsk

        // 중개사별 최저~최고 호가 범위 안에 정확히 들어온 경우
        if (deal in minAsk..maxAsk) {
            return PriceEvaluation(score = 25, diffManwon = diffFromMin, isRentDiff = false)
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
        return PriceEvaluation(score = score, diffManwon = diffFromMin, isRentDiff = false)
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

    private fun classifyConfidence(topScore: Int, runnerUpScore: Int): MatchConfidence {
        val margin = topScore - runnerUpScore
        return when {
            topScore >= 85 && margin >= 12 -> MatchConfidence.HIGH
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

    /**
     * 공시가격의 동·호수(예: 104동 1502호 → 15층) 데이터를 활용해
     * 특정 동·층에 해당 평형 타입이 실제로 존재하는지 검증합니다.
     */
    private class DongFloorAreaIndex private constructor(
        private val dongsByFloorAndArea: Map<String, Set<String>>,
        private val coveredDongs: Set<String>
    ) {
        fun isPossible(normalizedDong: String, floor: Int, canonicalAreaKey: String): Boolean {
            if (canonicalAreaKey.isEmpty() || normalizedDong !in coveredDongs) return true
            val validDongs = dongsByFloorAndArea["$floor|$canonicalAreaKey"] ?: return true
            // 다른 동에는 해당 층·타입 세대가 분명히 존재하는데 이 동에만 없다면 구조상 불가능한 동으로 배제
            return validDongs.isEmpty() || normalizedDong in validDongs
        }

        fun structureBonus(normalizedDong: String, floor: Int, canonicalAreaKey: String): Int {
            if (canonicalAreaKey.isEmpty()) return 0
            val validDongs = dongsByFloorAndArea["$floor|$canonicalAreaKey"] ?: return 0
            if (normalizedDong !in validDongs) return 0
            return if (validDongs.size == 1) 14 else 6
        }

        companion object {
            private val digitsRegex = Regex("""^\d{3,4}$""")

            fun build(
                officialPrices: List<OfficialPriceEntity>,
                pyeongs: List<ComplexPyeongInfo>
            ): DongFloorAreaIndex {
                if (officialPrices.isEmpty()) return DongFloorAreaIndex(emptyMap(), emptySet())

                val map = HashMap<String, MutableSet<String>>()
                val dongUnitCounts = HashMap<String, Int>()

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
                    dongUnitCounts[dong] = (dongUnitCounts[dong] ?: 0) + 1
                }

                val covered = dongUnitCounts.filterValues { it >= 5 }.keys
                return DongFloorAreaIndex(map, covered)
            }
        }
    }

    private const val RENT_CONVERSION_MULTIPLIER = 220L
    private const val MIN_MATCH_SCORE = 55
    private const val REVERSE_BADGE_MIN_SCORE = 65
    private const val ALTERNATIVE_SCORE_WINDOW = 14
    private const val MAX_ALTERNATIVES = 2
}
