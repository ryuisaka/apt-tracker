package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * 네이버 부동산 매물 식별 고도화 엔진 (ArticleIdentityMatcher)
 *
 * 해결하는 핵심 문제:
 * 1. 삭제 후 재등록(Relisted) 매물 식별:
 *    - 공인중개사가 상단 노출(확인일 갱신)을 위해 기존 매물(articleNo A)을 삭제하고
 *      새 매물번호(articleNo B)로 다시 올리는 경우(당일 삭제 후 재등록 또는 며칠 전 삭제 후 재등장),
 *      단순 신규(NEW)가 아닌 '재등록(RELISTED / RELISTED_PRICE_DOWN / RELISTED_PRICE_UP)'으로 식별하고
 *      이전 매물번호(previousArticleNo) 및 직전 호가와의 차액을 추적합니다.
 *
 * 2. '저/중/고층' 등 비노출 층수(Masked Floor) 매물의 오인식 방지 및 개별 식별:
 *    - 동일 단지·동·평형·향에 '중/35' 매물이 여러 개 존재하거나 시차를 두고 올라올 때,
 *      특정 층('16/35')이 아닌 '저/중/고' 표기만으로는 다른 세대 매물이 동일 매물로 오인될 수 있습니다.
 *    - 이를 방지하기 위해:
 *      (a) 동시 활성 매물 간 1:1 배타 매칭(Bipartite Exclusivity) 보장
 *      (b) 저/중/고층 매물은 단순 (동+평형+층대+향) 일치가 아닌,
 *          [특징 설명·태그 핵심 키워드 유사도 + 중개업소명 일치 + 호가(및 월세) 근접도 + 상충 속성(공실/세입자, 확장/비확장 등) 배제]의
 *          다중 시그널 검증을 통과할 때만 동일 매물(재등록)로 인정하고,
 *          그렇지 않으면 서로 다른 별도 세대 매물로 분리하여 고유 식별자(propertyUid)와 구분 라벨을 부여합니다.
 */
object ArticleIdentityMatcher {

    data class FloorSpec(
        val rawFloorInfo: String,
        val floorPart: String,
        val totalFloorPart: String,
        val isExactFloor: Boolean,
        val exactFloorNumber: Int?,
        val floorBand: FloorBand
    )

    enum class FloorBand {
        LOW, MID, HIGH, EXACT_KNOWN, UNKNOWN
    }

    data class MatchedArticleResult(
        val item: RemoteArticleItem,
        val propertyUid: String,
        val changeStatus: String,
        val previousArticleNo: String,
        val previousPriceManwon: Long,
        val priceDiffManwon: Long,
        val relistCount: Int,
        val isExactFloor: Boolean,
        val floorClusterLabel: String,
        val matchConfidenceScore: Int,
        // 직전 기록에서 이 광고(또는 재등록 전 광고)가 속해 있던 세대 ID. 신규 광고면 빈 문자열.
        val previousUnitId: String = ""
    )

    data class MatchingOutput(
        val activeResults: List<MatchedArticleResult>,
        val stillRemovedEntities: List<ArticleSnapshotEntity>,
        val newCount: Int,
        val relistedCount: Int,
        val priceChangedCount: Int,
        val removedCount: Int
    )

    // 층수 파싱: "16/29" -> exactFloor=16, "중/35" -> isExactFloor=false, floorBand=MID
    fun parseFloorSpec(floorInfo: String): FloorSpec {
        val trimmed = floorInfo.trim()
        if (trimmed.isEmpty()) {
            return FloorSpec("", "", "", false, null, FloorBand.UNKNOWN)
        }
        val parts = trimmed.split("/")
        val floorRaw = parts.getOrNull(0)?.trim() ?: trimmed
        val totalRaw = parts.getOrNull(1)?.trim() ?: ""

        val cleanedFloorNum = floorRaw
            .removeSuffix("층")
            .replace("지하", "-")
            .replace("B", "-", ignoreCase = true)
            .trim()
            .toIntOrNull()

        if (cleanedFloorNum != null) {
            val totalNum = totalRaw.removeSuffix("층").toIntOrNull()
            val band = if (totalNum != null && totalNum > 0) {
                val ratio = cleanedFloorNum.toDouble() / totalNum.toDouble()
                when {
                    ratio <= 0.33 -> FloorBand.LOW
                    ratio <= 0.67 -> FloorBand.MID
                    else -> FloorBand.HIGH
                }
            } else {
                FloorBand.EXACT_KNOWN
            }
            return FloorSpec(
                rawFloorInfo = trimmed,
                floorPart = cleanedFloorNum.toString(),
                totalFloorPart = totalRaw,
                isExactFloor = true,
                exactFloorNumber = cleanedFloorNum,
                floorBand = band
            )
        }

        val band = when {
            floorRaw.contains("저") -> FloorBand.LOW
            floorRaw.contains("중") -> FloorBand.MID
            floorRaw.contains("고") || floorRaw.contains("탑") -> FloorBand.HIGH
            else -> FloorBand.UNKNOWN
        }
        return FloorSpec(
            rawFloorInfo = trimmed,
            floorPart = floorRaw,
            totalFloorPart = totalRaw,
            isExactFloor = false,
            exactFloorNumber = null,
            floorBand = band
        )
    }

    /**
     * 오늘 수집된 매물 목록(currentItems)을
     * 1) 직전 스냅샷의 활성 매물(previousActiveArticles) 및
     * 2) 최근 삭제/종료 이력 매물(recentHistoricalPool)과 대조하여
     * 신규(NEW) / 재등록(RELISTED*) / 호가변동(PRICE_UP/DOWN) / 유지(UNCHANGED) / 삭제(REMOVED)를 정밀 판별합니다.
     *
     * @param isFirstSnapshot 비교할 이전 날짜의 수집 기록이 전혀 없는 최초 수집인지.
     *   최초 수집에서는 모든 광고를 "신규"가 아닌 "유지"로 기록합니다.
     *   (직전 광고 목록이 비어 있다는 것만으로는 판단할 수 없습니다. 매물이 0건이던 단지에
     *   처음 나온 매물은 직전 목록이 비어 있어도 신규입니다.)
     */
    fun matchArticles(
        complexNo: String,
        todayStr: String,
        currentItems: List<RemoteArticleItem>,
        previousActiveArticles: List<ArticleSnapshotEntity>,
        isFirstSnapshot: Boolean,
        recentRemovedPool: List<ArticleSnapshotEntity> = emptyList()
    ): MatchingOutput {
        val prevActiveByArticleNo = previousActiveArticles.associateBy { it.articleNo }

        // 1단계: articleNo가 그대로 유지된 매물 분리
        val directMatchedArticleNos = HashSet<String>()
        val unmatchedCurrentItems = mutableListOf<RemoteArticleItem>()
        val resultsByArticleNo = LinkedHashMap<String, MatchedArticleResult>()

        for (item in currentItems) {
            val prevSameNo = prevActiveByArticleNo[item.articleNo]
            val floorSpec = parseFloorSpec(item.floorInfo)

            if (prevSameNo != null) {
                directMatchedArticleNos.add(item.articleNo)
                val priceDiff = effectivePriceDiff(item, prevSameNo)
                val status = when {
                    priceDiff < 0L -> ArticleSnapshotEntity.CHANGE_PRICE_DOWN
                    priceDiff > 0L -> ArticleSnapshotEntity.CHANGE_PRICE_UP
                    else -> ArticleSnapshotEntity.CHANGE_UNCHANGED
                }
                val uid = prevSameNo.propertyUid.ifBlank {
                    buildDeterministicUid(complexNo, item, floorSpec, 1)
                }
                resultsByArticleNo[item.articleNo] = MatchedArticleResult(
                    item = item,
                    propertyUid = uid,
                    changeStatus = status,
                    previousArticleNo = prevSameNo.previousArticleNo,
                    previousPriceManwon = prevSameNo.priceManwon,
                    priceDiffManwon = priceDiff,
                    relistCount = prevSameNo.relistCount,
                    isExactFloor = floorSpec.isExactFloor,
                    floorClusterLabel = "",
                    matchConfidenceScore = 100,
                    previousUnitId = prevSameNo.effectiveUnitId
                )
            } else {
                unmatchedCurrentItems.add(item)
            }
        }

        // 2단계: 직전 스냅샷에서 오늘 articleNo가 사라진 매물들 + 최근 REMOVED 매물들을 재등록 후보 풀(Candidate Pool)로 구성
        // 단, 이미 오늘 활성 상태로 유지 중인 매물(directMatchedArticleNos)이나 동일 propertyUid는 후보에서 제외!
        val activePropertyUids = resultsByArticleNo.values.map { it.propertyUid }.toHashSet()

        val disappearedFromPrev = previousActiveArticles.filter {
            !directMatchedArticleNos.contains(it.articleNo)
        }
        val disappearedArticleNos = disappearedFromPrev.map { it.articleNo }.toHashSet()

        // 종료로 기록됐던 광고가 같은 매물번호로 다시 수집된 경우(일시 미노출, 또는 수집 누락 뒤 복귀)는
        // 유사도 점수와 무관하게 같은 광고로 이어 붙입니다. 같은 번호가 여러 번 종료됐으면 가장 최근 기록을 씁니다.
        val latestRemovedByArticleNo = recentRemovedPool
            .groupBy { it.articleNo }
            .mapValues { (_, records) -> records.maxByOrNull { it.date }!! }
        val reappearedMatches = HashMap<Int, ArticleSnapshotEntity>() // currentIdx -> 종료 기록
        unmatchedCurrentItems.forEachIndexed { idx, item ->
            latestRemovedByArticleNo[item.articleNo]?.let { reappearedMatches[idx] = it }
        }
        val reappearedArticleNos = reappearedMatches.values.map { it.articleNo }.toHashSet()

        val candidatePool = mutableListOf<ArticleSnapshotEntity>()
        candidatePool.addAll(disappearedFromPrev)
        for (hist in recentRemovedPool) {
            if (!disappearedArticleNos.contains(hist.articleNo) &&
                !directMatchedArticleNos.contains(hist.articleNo) &&
                !reappearedArticleNos.contains(hist.articleNo) &&
                (hist.propertyUid.isBlank() || !activePropertyUids.contains(hist.propertyUid))
            ) {
                candidatePool.add(hist)
            }
        }

        // 3단계: unmatchedCurrentItems 와 candidatePool 간의 1:1 최적 매칭 (Bipartite Best-First Matching)
        data class CandidatePair(
            val currentIdx: Int,
            val candidateIdx: Int,
            val score: Int
        )

        val scoredPairs = mutableListOf<CandidatePair>()
        for (cIdx in unmatchedCurrentItems.indices) {
            if (reappearedMatches.containsKey(cIdx)) continue // 같은 번호로 이미 이어 붙임
            val cur = unmatchedCurrentItems[cIdx]
            val curFloor = parseFloorSpec(cur.floorInfo)

            for (pIdx in candidatePool.indices) {
                val cand = candidatePool[pIdx]
                val score = computeRelistSimilarityScore(cur, curFloor, cand)
                val requiredThreshold = if (curFloor.isExactFloor) THRESHOLD_EXACT_FLOOR else THRESHOLD_VAGUE_FLOOR
                if (score >= requiredThreshold) {
                    scoredPairs.add(CandidatePair(cIdx, pIdx, score))
                }
            }
        }

        // 점수가 높은 순으로 정렬하여 1:1 배타적 매칭 수행
        scoredPairs.sortByDescending { it.score }
        val matchedCurrentIndices = HashSet<Int>()
        val matchedCandidateIndices = HashSet<Int>()
        val relistMatches = HashMap<Int, Pair<ArticleSnapshotEntity, Int>>() // currentIdx -> (candidate, score)

        for (pair in scoredPairs) {
            if (matchedCurrentIndices.contains(pair.currentIdx) ||
                matchedCandidateIndices.contains(pair.candidateIdx)
            ) {
                continue
            }
            matchedCurrentIndices.add(pair.currentIdx)
            matchedCandidateIndices.add(pair.candidateIdx)
            relistMatches[pair.currentIdx] = candidatePool[pair.candidateIdx] to pair.score
        }

        // 4단계: unmatchedCurrentItems 결과 생성 (재등록 매칭 성공 vs 순수 신규 매물)
        for (cIdx in unmatchedCurrentItems.indices) {
            val item = unmatchedCurrentItems[cIdx]
            val floorSpec = parseFloorSpec(item.floorInfo)
            val relistPair = relistMatches[cIdx]
            val reappearedFrom = reappearedMatches[cIdx]

            if (reappearedFrom != null) {
                val priceDiff = effectivePriceDiff(item, reappearedFrom)
                resultsByArticleNo[item.articleNo] = MatchedArticleResult(
                    item = item,
                    propertyUid = reappearedFrom.propertyUid.ifBlank {
                        buildDeterministicUid(complexNo, item, floorSpec, 1)
                    },
                    changeStatus = when {
                        priceDiff < 0L -> ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN
                        priceDiff > 0L -> ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
                        else -> ArticleSnapshotEntity.CHANGE_RELISTED
                    },
                    // 이전 매물번호가 자기 번호와 같으면 "같은 번호로 다시 노출"된 광고입니다.
                    previousArticleNo = reappearedFrom.articleNo,
                    previousPriceManwon = reappearedFrom.priceManwon,
                    priceDiffManwon = priceDiff,
                    // 새 번호로 다시 올린 것이 아니므로 재등록 횟수는 늘리지 않습니다.
                    relistCount = reappearedFrom.relistCount,
                    isExactFloor = floorSpec.isExactFloor,
                    floorClusterLabel = "",
                    matchConfidenceScore = 100,
                    previousUnitId = reappearedFrom.effectiveUnitId
                )
            } else if (relistPair != null) {
                val (prevEntity, score) = relistPair
                val priceDiff = effectivePriceDiff(item, prevEntity)
                val relistStatus = when {
                    priceDiff < 0L -> ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN
                    priceDiff > 0L -> ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
                    else -> ArticleSnapshotEntity.CHANGE_RELISTED
                }
                val inheritedUid = prevEntity.propertyUid.ifBlank {
                    buildDeterministicUid(complexNo, item, floorSpec, 1)
                }
                resultsByArticleNo[item.articleNo] = MatchedArticleResult(
                    item = item,
                    propertyUid = inheritedUid,
                    changeStatus = relistStatus,
                    previousArticleNo = prevEntity.articleNo,
                    previousPriceManwon = prevEntity.priceManwon,
                    priceDiffManwon = priceDiff,
                    relistCount = prevEntity.relistCount + 1,
                    isExactFloor = floorSpec.isExactFloor,
                    floorClusterLabel = "",
                    matchConfidenceScore = score,
                    previousUnitId = prevEntity.effectiveUnitId
                )
            } else {
                val status = if (isFirstSnapshot) {
                    ArticleSnapshotEntity.CHANGE_UNCHANGED
                } else {
                    ArticleSnapshotEntity.CHANGE_NEW
                }
                val newUid = buildUniquePropertyUidForNewItem(complexNo, item, floorSpec)
                resultsByArticleNo[item.articleNo] = MatchedArticleResult(
                    item = item,
                    propertyUid = newUid,
                    changeStatus = status,
                    previousArticleNo = "",
                    previousPriceManwon = item.priceManwon,
                    priceDiffManwon = 0L,
                    relistCount = 0,
                    isExactFloor = floorSpec.isExactFloor,
                    floorClusterLabel = "",
                    matchConfidenceScore = 0
                )
            }
        }

        // 5단계: 동일 단지·동·평형·비노출 층대(예: 107동 84A㎡ 중/35)에 서로 다른 매물이 복수 개 존재할 때
        // 사용자가 한눈에 별도 매물임을 구분할 수 있도록 클러스터 라벨 부여
        val orderedActiveResults = currentItems.mapNotNull { resultsByArticleNo[it.articleNo] }.toMutableList()
        assignFloorDisambiguationLabels(orderedActiveResults)

        // 6단계: 직전 스냅샷에서 사라진 매물 중 재등록(Relisted)으로 매칭되지 않은 진짜 삭제/거래완료 매물만 REMOVED 처리
        val matchedCandidateArticleNos = matchedCandidateIndices.map { candidatePool[it].articleNo }.toHashSet()
        val genuinelyRemoved = disappearedFromPrev.filter { !matchedCandidateArticleNos.contains(it.articleNo) }

        val newCount = orderedActiveResults.count { it.changeStatus == ArticleSnapshotEntity.CHANGE_NEW }
        val relistedCount = orderedActiveResults.count {
            it.changeStatus == ArticleSnapshotEntity.CHANGE_RELISTED ||
                it.changeStatus == ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN ||
                it.changeStatus == ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
        }
        val priceChangedCount = orderedActiveResults.count {
            it.changeStatus == ArticleSnapshotEntity.CHANGE_PRICE_DOWN ||
                it.changeStatus == ArticleSnapshotEntity.CHANGE_PRICE_UP ||
                it.changeStatus == ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN ||
                it.changeStatus == ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
        }

        return MatchingOutput(
            activeResults = orderedActiveResults,
            stillRemovedEntities = genuinelyRemoved,
            newCount = newCount,
            relistedCount = relistedCount,
            priceChangedCount = priceChangedCount,
            removedCount = genuinelyRemoved.size
        )
    }

    /**
     * 직전 기록 대비 호가 변동액(만원).
     * 보증금·매매가가 바뀌었으면 그 차액, 월세에서 보증금은 같고 월세만 바뀌었으면 월세 차액을 돌려줍니다.
     */
    fun effectivePriceDiff(cur: RemoteArticleItem, prev: ArticleSnapshotEntity): Long {
        val depositDiff = cur.priceManwon - prev.priceManwon
        if (depositDiff != 0L) return depositDiff
        return if (cur.tradeTypeCode == "B2") cur.rentPriceManwon - prev.rentPriceManwon else 0L
    }

    /**
     * 신규 매물 후보(cur)와 과거 삭제 매물(cand)이 실제로 동일한 물리적 매물(재등록)인지 판별하는 다중 시그널 점수 계산.
     *
     * - 특정 층이 명시된 경우(예: 16/29): (동 + 평형 + 거래유형 + 16층 + 향) 일치(70점)에 더해
     *   호가 근접성 또는 중개업소·설명 일치 근거까지 충족해야 재등록으로 판정 (Threshold: 84점)
     * - 중층/저층/고층 등 층이 마스킹된 경우(예: 중/35): 같은 동·평형·중층에 여러 다른 집이 있을 수 있으므로,
     *   단순 (동 + 평형 + 중층 + 향)만으로는 절대 매칭되지 않도록 기본 점수를 42점으로 제한하고,
     *   특징 설명 토큰 유사도, 중개업소 일치, 가격 근접성, 상충 속성 검사를 통과해야만(Threshold: 80점) 재등록으로 판정!
     */
    fun computeRelistSimilarityScore(
        cur: RemoteArticleItem,
        curFloor: FloorSpec,
        cand: ArticleSnapshotEntity
    ): Int {
        // 1. 필수 하드 조건 (하나라도 다르면 다른 매물 -> 즉시 0점)
        if (cur.tradeTypeCode != cand.tradeTypeCode) return 0
        if (normalizeDong(cur.buildingName) != normalizeDong(cand.buildingName)) return 0
        if (cur.areaNo != cand.areaNo && abs(cur.exclusiveArea - cand.exclusiveArea) > 0.5) return 0

        // 향(Direction)이 둘 다 존재하는데 서로 다르면 다른 라인/세대
        if (cur.direction.isNotBlank() && cand.direction.isNotBlank() &&
            cur.direction.trim() != cand.direction.trim()
        ) {
            return 0
        }

        val candFloor = parseFloorSpec(cand.floorInfo)

        // 총 층수가 둘 다 명시되어 있는데 다르면 다른 라인
        if (curFloor.totalFloorPart.isNotBlank() && candFloor.totalFloorPart.isNotBlank() &&
            curFloor.totalFloorPart != candFloor.totalFloorPart
        ) {
            return 0
        }

        // 상충하는 세대 특성 키워드 검사 (예: 한쪽은 '공실/즉시입주'인데 다른 쪽은 '세입자/만기', 또는 '올수리' vs '기본상태')
        if (hasConflictingUnitAttributes(cur.articleFeatureDesc, cand.articleFeatureDesc)) {
            return 0
        }

        var score = 0

        // 2. 층수 일치도 평가
        if (curFloor.isExactFloor && candFloor.isExactFloor) {
            if (curFloor.exactFloorNumber != candFloor.exactFloorNumber) {
                return 0 // 둘 다 정확한 층수가 있는데 층수가 다르면 100% 다른 집!
            }
            // 같은 동 + 같은 평형 + 같은 거래유형 + 같은 향 + 정확한 같은 층수
            score += 70
        } else if (!curFloor.isExactFloor && !candFloor.isExactFloor) {
            // 둘 다 '저/중/고' 비노출 층수인 경우
            if (curFloor.floorBand != candFloor.floorBand || curFloor.floorBand == FloorBand.UNKNOWN) {
                return 0 // 저층 vs 중층 등 층대가 다르면 다른 매물
            }
            // 주의: 같은 동·평형·중층이라도 다른 집일 수 있으므로 기본 점수는 42점만 부여 (Threshold 80점 미달)
            score += 42
        } else {
            // 한쪽은 정확한 층수(예: 16/35 -> MID), 다른 쪽은 비노출 층수(예: 중/35 -> MID)로 변경하여 재등록한 경우
            if (curFloor.floorBand != candFloor.floorBand || curFloor.floorBand == FloorBand.UNKNOWN) {
                return 0
            }
            score += 45
        }

        // 3. 호가 근접성 평가 (재등록 시 동일 가격 또는 소폭 조정하는 패턴 반영)
        if (cur.priceManwon > 0L && cand.priceManwon > 0L) {
            val diffRatio = abs(cur.priceManwon - cand.priceManwon).toDouble() / max(cur.priceManwon, cand.priceManwon).toDouble()
            score += when {
                diffRatio == 0.0 -> 20 // 호가 100% 동일
                diffRatio <= 0.03 -> 16 // 3% 이내 미세 조정
                diffRatio <= 0.06 -> 10 // 6% 이내 조정
                diffRatio <= 0.10 -> 4
                else -> -25 // 가격 차이가 10% 초과면 비노출 층수에서는 다른 컨디션/다른 세대일 가능성 높음
            }
        }

        // 월세인 경우 월세 금액 비교
        if (cur.tradeTypeCode == "B2" && cur.rentPriceManwon > 0L && cand.rentPriceManwon > 0L) {
            val rentDiff = abs(cur.rentPriceManwon - cand.rentPriceManwon)
            score += when {
                rentDiff == 0L -> 10
                rentDiff <= 15L -> 5
                else -> -20
            }
        }

        // 4. 매물 특징 설명(articleFeatureDesc) 및 태그 유사도 평가
        val curTokens = extractMeaningfulTokens(cur.articleFeatureDesc, cur.tagList)
        val candTokens = extractMeaningfulTokens(
            cand.articleFeatureDesc,
            cand.tagListText.split(",").filter { it.isNotBlank() }
        )

        if (curTokens.isNotEmpty() && candTokens.isNotEmpty()) {
            val intersection = curTokens.intersect(candTokens).size
            val union = curTokens.union(candTokens).size
            val jaccard = intersection.toDouble() / union.toDouble()
            score += when {
                jaccard >= 0.65 || intersection >= 4 -> 24
                jaccard >= 0.40 || intersection >= 2 -> 16
                jaccard >= 0.25 -> 8
                else -> -12 // 설명 키워드가 전혀 겹치지 않으면 비노출 층수에서 다른 매물로 분리
            }
        }

        // 5. 중개업소명 일치 여부 (동일 중개사가 기존 매물을 내리고 다시 올리는 경우)
        if (cur.realtorName.isNotBlank() && cand.realtorName.isNotBlank()) {
            if (cur.realtorName.trim() == cand.realtorName.trim()) {
                score += 14
            }
        }

        return score
    }

    /**
     * 두 매물 설명에 서로 양립할 수 없는(상충하는) 세대 조건이 있는지 검사합니다.
     * 예: 한 매물은 '공실/즉시입주'인데 다른 매물은 '세입자거주/만기협의'이거나,
     * 한 매물은 '올확장/풀옵션'인데 다른 매물은 '비확장/기본'인 경우 -> 같은 중층이라도 100% 다른 집!
     */
    fun hasConflictingUnitAttributes(desc1: String, desc2: String): Boolean {
        if (desc1.isBlank() || desc2.isBlank()) return false
        val d1 = desc1.replace(" ", "")
        val d2 = desc2.replace(" ", "")

        val conflictGroups = listOf(
            // 입주 형태 상충
            listOf("공실", "즉시입주", "언제든입주") to listOf("세입자", "임차인", "전세안고", "갭투자"),
            // 확장 여부 상충
            listOf("올확장", "전실확장", "전체확장") to listOf("비확장", "미확장"),
            // 인테리어 상태 상충
            listOf("올수리", "풀리모델링", "전체수리") to listOf("기본상태", "수리필요", "비수리"),
            // 1층/탑층 특수 표기 상충 ("11층", "21층"의 일부가 "1층"으로 잡히지 않도록 FIRST_FLOOR 로 구분)
            listOf(FIRST_FLOOR_TOKEN, "필로티") to listOf("탑층", "펜트", "최상층")
        )

        fun String.hasKeyword(keyword: String): Boolean =
            if (keyword == FIRST_FLOOR_TOKEN) FIRST_FLOOR_REGEX.containsMatchIn(this) else contains(keyword)

        for ((groupA, groupB) in conflictGroups) {
            val d1HasA = groupA.any { d1.hasKeyword(it) }
            val d1HasB = groupB.any { d1.hasKeyword(it) }
            val d2HasA = groupA.any { d2.hasKeyword(it) }
            val d2HasB = groupB.any { d2.hasKeyword(it) }

            if ((d1HasA && d2HasB) || (d1HasB && d2HasA)) {
                return true
            }
        }
        return false
    }

    private fun extractMeaningfulTokens(featureDesc: String, tags: List<String>): Set<String> {
        val raw = (featureDesc + " " + tags.joinToString(" "))
            .lowercase(Locale.KOREA)
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        val stopWords = setOf("매물", "아파트", "상담", "환영", "문의", "가능", "추천", "있음", "최고", "좋은")
        return raw.split(Regex("""\s+"""))
            .map { it.trim() }
            .filter { it.length >= 2 && !stopWords.contains(it) }
            .toSet()
    }

    private fun assignFloorDisambiguationLabels(results: MutableList<MatchedArticleResult>) {
        // 같은 (동 + 평형 + 거래유형 + 비노출 층대)를 공유하는 활성 매물 그룹 찾기
        val vagueGroups = results
            .mapIndexed { index, res -> index to res }
            .filter { (_, res) -> !res.isExactFloor }
            .groupBy { (_, res) ->
                val spec = parseFloorSpec(res.item.floorInfo)
                "${normalizeDong(res.item.buildingName)}_${res.item.areaName}_${res.item.tradeTypeCode}_${spec.floorBand}"
            }

        for ((_, indexedGroup) in vagueGroups) {
            if (indexedGroup.size > 1) {
                // 동일 동·평형·중층(또는 저층/고층)에 서로 다른 매물이 2개 이상 동시에 존재하는 경우!
                indexedGroup.forEachIndexed { seqIdx, (originalIdx, currentRes) ->
                    val spec = parseFloorSpec(currentRes.item.floorInfo)
                    val bandKor = when (spec.floorBand) {
                        FloorBand.LOW -> "저층"
                        FloorBand.MID -> "중층"
                        FloorBand.HIGH -> "고층"
                        else -> "비노출층"
                    }
                    val label = "동일동 $bandKor 개별매물 #${seqIdx + 1} (타세대 구분됨)"
                    results[originalIdx] = currentRes.copy(floorClusterLabel = label)
                }
            }
        }
    }

    private fun buildDeterministicUid(
        complexNo: String,
        item: RemoteArticleItem,
        floorSpec: FloorSpec,
        seq: Int
    ): String {
        val dong = normalizeDong(item.buildingName)
        return if (floorSpec.isExactFloor) {
            "PROP_${complexNo}_${dong}_${item.areaNo}_${item.tradeTypeCode}_F${floorSpec.exactFloorNumber}_${item.direction}"
        } else {
            "PROP_${complexNo}_${dong}_${item.areaNo}_${item.tradeTypeCode}_${floorSpec.floorBand}_${item.articleNo}_$seq"
        }
    }

    private fun buildUniquePropertyUidForNewItem(
        complexNo: String,
        item: RemoteArticleItem,
        floorSpec: FloorSpec
    ): String {
        val dong = normalizeDong(item.buildingName)
        return if (floorSpec.isExactFloor) {
            "PROP_${complexNo}_${dong}_${item.areaNo}_${item.tradeTypeCode}_F${floorSpec.exactFloorNumber}_${item.direction}"
        } else {
            // 비노출 층수(저/중/고) 신규 매물은 다른 세대와 섞이지 않도록 고유 articleNo 해시를 결합한 독립 UID 부여
            "PROP_${complexNo}_${dong}_${item.areaNo}_${item.tradeTypeCode}_${floorSpec.floorBand}_ID${item.articleNo}"
        }
    }

    private fun normalizeDong(buildingName: String): String {
        return buildingName.trim().removeSuffix("동").trim()
    }

    // 정확한 층이 같아도 같은 층의 옆 세대(같은 평형·향)일 수 있으므로, 층 일치(70점)에 더해
    // "호가 3% 이내" 또는 "호가 6% 이내 + 같은 중개사/유사한 설명" 수준의 근거가 있어야 재등록으로 인정합니다.
    private const val THRESHOLD_EXACT_FLOOR = 84
    private const val THRESHOLD_VAGUE_FLOOR = 80

    private const val FIRST_FLOOR_TOKEN = "1층"
    private val FIRST_FLOOR_REGEX = Regex("""(?<!\d)1층""")
}
