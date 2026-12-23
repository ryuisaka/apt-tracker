package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.local.entity.RealTxInferenceEntity
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.round

/**
 * 1) 미등기(동 미공개) 시점의 매물 추론 결과를 안정 자연키로 박제(Pinning)하고,
 * 2) 소유권 이전 등기가 완료되어 실제 `동`이 공개되었을 때 과거 추론과 일치하는지 사후 교차검증하며,
 * 3) 공시가격 동·호수 세대 지도로부터 실제 거래된 세대의 단일/후보 `호수`를 역산하는 엔진.
 */
object RealTxVerificationEngine {

    enum class VerificationStatus(val badgeLabel: String) {
        /** 등기 전 1순위로 추론했던 매물의 동이 실제 등기 공개 동과 정확히 일치 */
        VERIFIED_PRIMARY_HIT("등기 검증 · 추론 적중"),

        /** 등기 전 1순위는 다른 동이었으나, 함께 기록한 차순위 후보 매물의 동이 실제 등기 동과 일치 */
        VERIFIED_ALT_HIT("등기 검증 · 후보 적중"),

        /** 등기 전 추론했던 매물의 동(및 차순위 후보)이 실제 등기 공개 동과 불일치 */
        VERIFIED_MISS("등기 검증 · 추론 불일치"),

        /** 미등기 시점 박제 기록은 없으나(처음부터 등기 완료로 수집), 등기 동과 일치하는 종료 매물 존재 */
        REGISTERED_DONG_MATCH("등기 동 매물"),

        /** 아직 미등기(동 미공개) 상태이며 추론 매물이 존재 */
        UNVERIFIED_INFERRED(""),

        /** 매칭·검증 기록 없음 */
        NONE("")
    }

    data class HoEstimate(
        val candidateHos: List<String> = emptyList()
    ) {
        /** 해당 동·층·세부 타입에 세대가 1개뿐이어서 100% 단일 특정된 호수 (예: "301호") */
        val exactHo: String?
            get() = candidateHos.singleOrNull()

        /** 해당 동·층·세부 타입에 세대가 2~3개여서 압축된 후보 호수인지 여부 */
        val isNarrowedCandidates: Boolean
            get() = candidateHos.size in 2..3

        fun compactLabel(): String = when {
            exactHo != null -> exactHo!!
            isNarrowedCandidates ->
                "${candidateHos.joinToString("·") { it.removeSuffix("호") }}호 후보"
            else -> ""
        }
    }

    data class PinnedAlternative(
        val unitId: String,
        val dong: String,
        val floorInfo: String,
        val askPriceManwon: Long,
        val statusDate: String,
        val score: Int
    )

    data class TxVerificationInsight(
        val txKey: String,
        val status: VerificationStatus,
        val hoEstimate: HoEstimate = HoEstimate(),
        val pinnedInference: RealTxInferenceEntity? = null,
        val matchedPinnedAlternative: PinnedAlternative? = null,
        val liveMatch: RealTxListingMatcher.RealTxMatchResult? = null
    ) {
        fun describePinnedPrediction(): String {
            val pin = pinnedInference ?: return ""
            val floorPart = if (pin.primaryFloorInfo.isNotBlank()) "${pin.primaryFloorInfo}층" else ""
            val unitText = listOf(pin.primaryDong.trim(), floorPart)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val askText = if (pin.primaryAskPriceManwon > 0L) {
                "호가 ${PriceParser.formatManwon(pin.primaryAskPriceManwon)}"
            } else {
                ""
            }
            val closeDate = pin.statusDate.takeLast(5).replace("-", ".")
                .let { if (it.isNotBlank()) "$it 종료" else "" }
            return listOf(unitText, closeDate, askText).filter { it.isNotBlank() }.joinToString(" · ")
        }
    }

    data class VerificationSummaryStats(
        val validCount: Int = 0,
        val cancelledCount: Int = 0,
        val registeredSaleCount: Int = 0,
        val auditedCount: Int = 0,
        val primaryHitCount: Int = 0,
        val altHitCount: Int = 0,
        val missCount: Int = 0
    ) {
        val primaryHitRatePercent: Double
            get() = if (auditedCount > 0) {
                round((primaryHitCount.toDouble() / auditedCount.toDouble()) * 1000.0) / 10.0
            } else {
                0.0
            }

        val candidateHitRatePercent: Double
            get() = if (auditedCount > 0) {
                round(((primaryHitCount + altHitCount).toDouble() / auditedCount.toDouble()) * 1000.0) / 10.0
            } else {
                0.0
            }
    }

    data class VerificationReport(
        val byTxKey: Map<String, TxVerificationInsight> = emptyMap(),
        val verifiedStatusByUnitId: Map<String, VerificationStatus> = emptyMap()
    ) {
        fun summarize(scopedTransactions: List<RealTransactionEntity>): VerificationSummaryStats {
            var validCount = 0
            var cancelledCount = 0
            var registeredSaleCount = 0
            var auditedCount = 0
            var primaryHits = 0
            var altHits = 0
            var misses = 0

            for (tx in scopedTransactions) {
                if (tx.isCancelled) {
                    cancelledCount++
                    continue
                }
                validCount++
                if (tx.isRegistered) {
                    registeredSaleCount++
                }
                val insight = byTxKey[RealTxListingMatcher.transactionKey(tx)] ?: continue
                when (insight.status) {
                    VerificationStatus.VERIFIED_PRIMARY_HIT -> {
                        auditedCount++
                        primaryHits++
                    }
                    VerificationStatus.VERIFIED_ALT_HIT -> {
                        auditedCount++
                        altHits++
                    }
                    VerificationStatus.VERIFIED_MISS -> {
                        auditedCount++
                        misses++
                    }
                    else -> Unit
                }
            }

            return VerificationSummaryStats(
                validCount = validCount,
                cancelledCount = cancelledCount,
                registeredSaleCount = registeredSaleCount,
                auditedCount = auditedCount,
                primaryHitCount = primaryHits,
                altHitCount = altHits,
                missCount = misses
            )
        }
    }

    /**
     * 미등기(동 미공개) 상태인 실거래에 대해서만 현재 추론 결과를 박제 레코드로 생성합니다.
     * 이미 등기일자나 동이 공개된 실거래는 정답이 노출된 상태이므로 박제 레코드를 새로 만들거나 덮어쓰지 않습니다.
     */
    fun collectInferencesToPin(
        transactions: List<RealTransactionEntity>,
        matchingReport: RealTxListingMatcher.MatchingReport,
        existingPins: List<RealTxInferenceEntity>,
        pyeongs: List<ComplexPyeongInfo>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<RealTxInferenceEntity> {
        if (transactions.isEmpty() || matchingReport.byTxKey.isEmpty()) return emptyList()

        val existingByKey = existingPins.associateBy { it.inferenceKey }
        val keyByTxKey = assignStableInferenceKeys(transactions, existingByKey, pyeongs)
        val toUpsert = mutableListOf<RealTxInferenceEntity>()

        for (tx in transactions) {
            if (tx.isCancelled) continue
            // 동이나 등기일자가 이미 공개된 거래는 '등기 전 사전 추론'이 아니므로 박제 대상에서 제외
            if (tx.buildingName.isNotBlank() || tx.registrationDate.isNotBlank()) continue

            val txKey = RealTxListingMatcher.transactionKey(tx)
            val match = matchingReport.byTxKey[txKey] ?: continue
            val infKey = keyByTxKey[txKey] ?: continue

            val existing = existingByKey[infKey]
            // 이미 박제된 미등기 거래는 광고 순차 철회 등으로 점수가 같거나 더 높아진 경우에만 갱신
            if (existing != null && match.primary.score < existing.score) continue

            val rep = match.primary.unit.representative
            val canonicalArea = RealTxListingMatcher.canonicalAreaKey(tx.areaNo, tx.areaName, pyeongs)
            val entity = RealTxInferenceEntity(
                inferenceKey = infKey,
                complexNo = tx.complexNo,
                tradeTypeCode = tx.tradeTypeCode,
                areaNo = canonicalArea,
                formattedDate = tx.formattedDate,
                floor = normalizeFloorText(tx.floor),
                dealPriceManwon = tx.dealPriceManwon,
                monthlyRentManwon = tx.monthlyRentManwon,
                primaryUnitId = match.primary.unit.unitId,
                primaryDong = rep.buildingName.trim(),
                primaryFloorInfo = rep.floorInfo.trim(),
                primaryDirection = rep.direction.trim(),
                primaryAskPriceManwon = match.primary.matchedAskPriceManwon,
                primaryAskRentManwon = match.primary.matchedAskRentManwon,
                priceDiffFromAskManwon = match.primary.priceDiffFromAskManwon,
                isRentDiff = match.primary.isRentDiff,
                statusDate = match.primary.statusDate,
                confidence = match.primary.confidence.name,
                score = match.primary.score,
                alternativesJson = serializeAlternatives(match.alternatives),
                pinnedAt = existing?.pinnedAt ?: nowMillis
            )
            if (existing != entity) {
                toUpsert.add(entity)
            }
        }
        return toUpsert
    }

    fun evaluate(
        transactions: List<RealTransactionEntity>,
        matchingReport: RealTxListingMatcher.MatchingReport,
        pinnedInferences: List<RealTxInferenceEntity>,
        officialPrices: List<OfficialPriceEntity>,
        pyeongs: List<ComplexPyeongInfo>
    ): VerificationReport {
        if (transactions.isEmpty()) return VerificationReport()

        val existingByKey = pinnedInferences.associateBy { it.inferenceKey }
        val keyByTxKey = assignStableInferenceKeys(transactions, existingByKey, pyeongs)

        val insights = HashMap<String, TxVerificationInsight>(transactions.size)
        val verifiedStatusByUnitId = HashMap<String, VerificationStatus>()

        for (tx in transactions) {
            val txKey = RealTxListingMatcher.transactionKey(tx)
            if (tx.isCancelled) {
                insights[txKey] = TxVerificationInsight(
                    txKey = txKey,
                    status = VerificationStatus.NONE
                )
                continue
            }

            val liveMatch = matchingReport.byTxKey[txKey]
            val infKey = keyByTxKey[txKey]
            val pinned = if (infKey != null) existingByKey[infKey] else null

            val hoCandidates = if (tx.buildingName.isNotBlank()) {
                RealTxListingMatcher.resolveHoCandidates(
                    buildingName = tx.buildingName,
                    floorText = tx.floor,
                    areaNo = tx.areaNo,
                    areaName = tx.areaName,
                    officialPrices = officialPrices,
                    pyeongs = pyeongs
                )
            } else {
                emptyList()
            }
            val hoEstimate = HoEstimate(hoCandidates)

            val actualDong = DetailFilterMatcher.normalizeDong(tx.buildingName)
            var matchedAlt: PinnedAlternative? = null

            val status = if (actualDong.isNotEmpty()) {
                val predictedDong = pinned?.let { DetailFilterMatcher.normalizeDong(it.primaryDong) }.orEmpty()
                if (pinned != null && predictedDong.isNotEmpty()) {
                    if (predictedDong == actualDong) {
                        VerificationStatus.VERIFIED_PRIMARY_HIT
                    } else {
                        val alts = parseAlternatives(pinned.alternativesJson)
                        matchedAlt = alts.firstOrNull { DetailFilterMatcher.normalizeDong(it.dong) == actualDong }
                        if (matchedAlt != null) {
                            VerificationStatus.VERIFIED_ALT_HIT
                        } else {
                            VerificationStatus.VERIFIED_MISS
                        }
                    }
                } else if (liveMatch != null) {
                    VerificationStatus.REGISTERED_DONG_MATCH
                } else {
                    VerificationStatus.NONE
                }
            } else {
                if (liveMatch != null) VerificationStatus.UNVERIFIED_INFERRED else VerificationStatus.NONE
            }

            if (actualDong.isNotEmpty() && liveMatch != null) {
                val matchedUnitDong = DetailFilterMatcher.normalizeDong(liveMatch.primary.unit.representative.buildingName)
                if (matchedUnitDong.isEmpty() || matchedUnitDong == actualDong) {
                    val unitId = liveMatch.primary.unit.unitId
                    val unitVerdict = when (status) {
                        VerificationStatus.VERIFIED_PRIMARY_HIT,
                        VerificationStatus.VERIFIED_ALT_HIT -> status
                        else -> VerificationStatus.REGISTERED_DONG_MATCH
                    }
                    verifiedStatusByUnitId[unitId] = unitVerdict
                }
            }

            insights[txKey] = TxVerificationInsight(
                txKey = txKey,
                status = status,
                hoEstimate = hoEstimate,
                pinnedInference = pinned,
                matchedPinnedAlternative = matchedAlt,
                liveMatch = liveMatch
            )
        }

        return VerificationReport(
            byTxKey = insights,
            verifiedStatusByUnitId = verifiedStatusByUnitId
        )
    }

    /**
     * 각 유효 실거래에 동을 제외한 안정 자연키(`baseSig|ordinal`)를 부여합니다.
     * 동일 계약일·평형·층·금액 거래가 2건 이상 있는 드문 경우에도, 등기 후 공개된 동과
     * 이미 박제된 추론 동이 일치하는 쌍을 우선 연결해 순서 뒤바뀜을 방지합니다.
     */
    internal fun assignStableInferenceKeys(
        transactions: List<RealTransactionEntity>,
        existingByKey: Map<String, RealTxInferenceEntity>,
        pyeongs: List<ComplexPyeongInfo>
    ): Map<String, String> {
        val valid = transactions.filter { !it.isCancelled }
        val grouped = valid.groupBy { baseSignature(it, pyeongs) }
        val result = HashMap<String, String>(valid.size)

        for ((baseSig, group) in grouped) {
            if (group.size == 1) {
                val tx = group.single()
                result[RealTxListingMatcher.transactionKey(tx)] = "$baseSig|0"
                continue
            }

            val candidateKeys = (0 until group.size).map { "$baseSig|$it" }
            val unassignedTxs = group.toMutableList()
            val unassignedKeys = candidateKeys.toMutableList()

            // 1차: 등기로 동이 공개된 거래와 기존 박제 레코드의 추론 동이 일치하는 쌍 우선 고정
            val iterator = unassignedTxs.iterator()
            while (iterator.hasNext()) {
                val tx = iterator.next()
                val txDong = DetailFilterMatcher.normalizeDong(tx.buildingName)
                if (txDong.isEmpty()) continue
                val matchingKey = unassignedKeys.firstOrNull { k ->
                    val pin = existingByKey[k]
                    pin != null && DetailFilterMatcher.normalizeDong(pin.primaryDong) == txDong
                }
                if (matchingKey != null) {
                    result[RealTxListingMatcher.transactionKey(tx)] = matchingKey
                    unassignedKeys.remove(matchingKey)
                    iterator.remove()
                }
            }

            // 2차: 나머지는 순서대로 배정
            for (i in unassignedTxs.indices) {
                val tx = unassignedTxs[i]
                val key = unassignedKeys.getOrElse(i) { "$baseSig|$i" }
                result[RealTxListingMatcher.transactionKey(tx)] = key
            }
        }
        return result
    }

    internal fun baseSignature(
        tx: RealTransactionEntity,
        pyeongs: List<ComplexPyeongInfo>
    ): String {
        val canonicalArea = RealTxListingMatcher.canonicalAreaKey(tx.areaNo, tx.areaName, pyeongs)
        val normFloor = normalizeFloorText(tx.floor)
        return "${tx.complexNo}|${tx.tradeTypeCode}|$canonicalArea|${tx.formattedDate}|$normFloor|${tx.dealPriceManwon}|${tx.monthlyRentManwon}"
    }

    private fun normalizeFloorText(floor: String): String =
        floor.trim().removeSuffix("층").trim()

    private fun serializeAlternatives(alternatives: List<RealTxListingMatcher.MatchedUnitCandidate>): String {
        if (alternatives.isEmpty()) return "[]"
        val arr = JSONArray()
        for (alt in alternatives) {
            val rep = alt.unit.representative
            val obj = JSONObject()
                .put("unitId", alt.unit.unitId)
                .put("dong", rep.buildingName.trim())
                .put("floorInfo", rep.floorInfo.trim())
                .put("askPriceManwon", alt.matchedAskPriceManwon)
                .put("statusDate", alt.statusDate)
                .put("score", alt.score)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun parseAlternatives(jsonText: String): List<PinnedAlternative> {
        if (jsonText.isBlank() || jsonText == "[]") return emptyList()
        return try {
            val arr = JSONArray(jsonText)
            val list = ArrayList<PinnedAlternative>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    PinnedAlternative(
                        unitId = if (obj.isNull("unitId")) "" else obj.optString("unitId", ""),
                        dong = if (obj.isNull("dong")) "" else obj.optString("dong", ""),
                        floorInfo = if (obj.isNull("floorInfo")) "" else obj.optString("floorInfo", ""),
                        askPriceManwon = obj.optLong("askPriceManwon", 0L),
                        statusDate = if (obj.isNull("statusDate")) "" else obj.optString("statusDate", ""),
                        score = obj.optInt("score", 0)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}
