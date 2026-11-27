package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.remote.dto.RemoteArticleItem

/**
 * 중복 매물 처리: 같은 세대를 여러 중개사가 각각 올린 광고들을 하나의 "세대(unit)"로 묶습니다.
 *
 * 1) 같은 날 안에서의 묶음 (2단계 정밀 묶음 + 정원 검증)
 *    - 1차(엄격 묶음): (동·평형·거래유형·층원문·향원문 + sameAddrCnt·최저가·최고가)가 모두 일치하는 광고끼리 묶습니다.
 *      이미 광고 수가 sameAddrCnt 를 채운 그룹은 완성된 세대로 확정합니다(과병합 원천 차단).
 *      만약 동일 조건에 sameAddrCnt 보다 많은 광고가 몰린 경우(같은 층·향·가격대의 별개 세대)는 정원 단위로 분리합니다.
 *    - 2차(미완성 조각 병합): 아직 sameAddrCnt 를 채우지 못한 미완성 그룹들만 대상으로,
 *      같은 (동·평형·거래유형·총층수·sameAddrCnt·최저가·최고가) 안에서 중개사마다 향(예: 남서향 vs 남향/북서향)이나
 *      층수 표기 방식(예: 27/29 vs 고/29)을 다르게 적은 조각들을 정원(sameAddrCnt) 한도 내에서 병합합니다.
 *      이때 서로 다른 구체 층수(예: 12/32 vs 18/32)이거나 상충 속성(공실 vs 세입자 등)이 있으면 병합하지 않습니다.
 *
 * 2) 날짜를 넘는 세대 식별
 *    묶음 정보는 중개사가 추가·이탈하면 바뀌므로 날짜 간 식별에는 쓰지 않습니다.
 *    대신 묶음 안의 광고 중 하나라도 직전 기록의 세대에 속해 있었다면 그 세대 ID 를 이어받습니다.
 */
object ListingUnitGrouper {

    /** 하루치 광고 중 한 건. previousUnitId 는 직전 기록에서 속해 있던 세대 ID(없으면 빈 문자열). */
    data class Ad(
        val item: RemoteArticleItem,
        val previousUnitId: String
    )

    /** @return articleNo → unitId */
    fun assignUnitIds(complexNo: String, ads: List<Ad>): Map<String, String> {
        val result = HashMap<String, String>()

        // 1단계: 엄격 키 기준 1차 묶음 + 정원 초과분 분리
        val initialClusters = mutableListOf<MutableList<Ad>>()
        ads.groupBy { strictClusterKey(it.item) }.values.forEach { group ->
            val targetCnt = group.first().item.sameAddrCnt.coerceAtLeast(1)
            if (targetCnt <= 1 || group.size <= targetCnt) {
                initialClusters.add(group.toMutableList())
            } else {
                splitOverflowGroup(group, targetCnt).forEach { chunk ->
                    initialClusters.add(chunk.toMutableList())
                }
            }
        }

        // 2단계: 미완성 조각(size < sameAddrCnt) 병합
        val finalClusters = mergeIncompleteClusters(initialClusters)

        finalClusters.forEach { members ->
            val inherited = members
                .map { it.previousUnitId }
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
                .maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                ?.key
            val unitId = inherited
                ?: "U_${complexNo}_${members.minOf { it.item.articleNo }}"
            members.forEach { result[it.item.articleNo] = unitId }
        }
        return result
    }

    private fun strictClusterKey(item: RemoteArticleItem): String {
        if (item.sameAddrCnt <= 1) return "A|${item.articleNo}"
        return listOf(
            "S",
            normalizeDong(item.buildingName),
            item.areaNo,
            item.tradeTypeCode,
            item.floorInfo.trim(),
            item.direction.trim(),
            item.sameAddrCnt.toString(),
            item.sameAddrMinPrc.trim(),
            item.sameAddrMaxPrc.trim()
        ).joinToString("|")
    }

    private fun relaxedBucketKey(item: RemoteArticleItem): String {
        return listOf(
            normalizeDong(item.buildingName),
            item.areaNo,
            item.tradeTypeCode,
            item.sameAddrCnt.toString(),
            item.sameAddrMinPrc.trim(),
            item.sameAddrMaxPrc.trim()
        ).joinToString("|")
    }

    private fun normalizeDong(buildingName: String): String =
        buildingName.trim().removeSuffix("동").trim()

    /**
     * 같은 엄격 키에 sameAddrCnt 보다 많은 광고가 모인 경우(우연히 같은 동·층·향·호가 범위를 가진 별개 세대),
     * 직전 세대 ID(previousUnitId)와 매물번호 순서를 기준으로 정원(targetCnt) 크기씩 나눕니다.
     */
    private fun splitOverflowGroup(group: List<Ad>, targetCnt: Int): List<List<Ad>> {
        val result = mutableListOf<List<Ad>>()
        val remaining = mutableListOf<Ad>()

        group.groupBy { it.previousUnitId }.forEach { (prevId, members) ->
            if (prevId.isNotBlank()) {
                members.sortedBy { it.item.articleNo }.chunked(targetCnt).forEach { chunk ->
                    if (chunk.size == targetCnt) {
                        result.add(chunk)
                    } else {
                        remaining.addAll(chunk)
                    }
                }
            } else {
                remaining.addAll(members)
            }
        }

        remaining.sortBy { it.item.articleNo }
        result.addAll(remaining.chunked(targetCnt))
        return result
    }

    /**
     * 1차 묶음 후 아직 광고 수가 sameAddrCnt 에 미달하는 미완성 조각들을
     * 같은 (동·평형·거래유형·sameAddrCnt·최저가·최고가) 버킷 안에서 호환성 검증 후 병합합니다.
     */
    private fun mergeIncompleteClusters(clusters: List<MutableList<Ad>>): List<List<Ad>> {
        val complete = mutableListOf<List<Ad>>()
        val incomplete = mutableListOf<MutableList<Ad>>()

        for (cluster in clusters) {
            val targetCnt = cluster.first().item.sameAddrCnt.coerceAtLeast(1)
            if (targetCnt <= 1 || cluster.size >= targetCnt) {
                complete.add(cluster)
            } else {
                incomplete.add(cluster)
            }
        }

        if (incomplete.size <= 1) {
            return complete + incomplete
        }

        val mergedIncomplete = mutableListOf<List<Ad>>()
        incomplete.groupBy { relaxedBucketKey(it.first().item) }.values.forEach { bucket ->
            val working = bucket.map { it.toMutableList() }.toMutableList()
            val targetCnt = working.first().first().item.sameAddrCnt

            while (working.size > 1) {
                var bestI = -1
                var bestJ = -1
                var bestScore = Int.MIN_VALUE

                for (i in 0 until working.size) {
                    for (j in i + 1 until working.size) {
                        val score = scoreClusterMerge(working[i], working[j], targetCnt)
                        if (score > bestScore) {
                            bestScore = score
                            bestI = i
                            bestJ = j
                        }
                    }
                }

                if (bestI < 0 || bestScore < 0) break

                working[bestI].addAll(working[bestJ])
                working.removeAt(bestJ)
            }

            mergedIncomplete.addAll(working)
        }

        return complete + mergedIncomplete
    }

    /**
     * 두 미완성 조각을 합칠 수 있는지 검사하고 우선순위 점수를 매깁니다.
     * 병합 불가능(정원 초과, 다른 구체 층수, 층대 불일치, 상충 속성)이면 음수(-1)를 반환합니다.
     */
    private fun scoreClusterMerge(c1: List<Ad>, c2: List<Ad>, targetCnt: Int): Int {
        if (c1.size + c2.size > targetCnt) return -1

        for (a in c1) {
            for (b in c2) {
                if (!areFloorsCompatible(a.item.floorInfo, b.item.floorInfo)) return -1
                if (ArticleIdentityMatcher.hasConflictingUnitAttributes(
                        a.item.articleFeatureDesc,
                        b.item.articleFeatureDesc
                    )
                ) {
                    return -1
                }
            }
        }

        var score = 10
        // 합쳤을 때 정확히 sameAddrCnt 정원을 채우는 조합을 최우선 병합
        if (c1.size + c2.size == targetCnt) score += 100

        val f1 = c1.first().item
        val f2 = c2.first().item
        if (f1.floorInfo.trim() == f2.floorInfo.trim()) score += 30
        if (f1.direction.trim().isNotEmpty() && f1.direction.trim() == f2.direction.trim()) score += 20

        val prevIds1 = c1.map { it.previousUnitId }.filter { it.isNotBlank() }.toSet()
        val prevIds2 = c2.map { it.previousUnitId }.filter { it.isNotBlank() }.toSet()
        if (prevIds1.intersect(prevIds2).isNotEmpty()) score += 25

        return score
    }

    /**
     * 두 광고의 층수 표기가 같은 세대일 수 있는지 판별합니다.
     * - 총층수가 둘 다 있는데 다르면 false
     * - 둘 다 구체 층수(예: 12/32 vs 18/32)인데 층이 다르면 false
     * - 둘 다 비노출 층수(예: 저/32 vs 중/32)인데 층대가 다르면 false
     * - 한쪽은 구체 층수(예: 27/29)이고 다른 쪽은 비노출 층수(예: 고/29)이면
     *   비율 경계 여유(저 <= 0.40, 중 0.25..0.75, 고 >= 0.60) 내에서 호환될 때만 true
     */
    internal fun areFloorsCompatible(floorInfoA: String, floorInfoB: String): Boolean {
        val specA = ArticleIdentityMatcher.parseFloorSpec(floorInfoA)
        val specB = ArticleIdentityMatcher.parseFloorSpec(floorInfoB)

        if (specA.totalFloorPart.isNotBlank() && specB.totalFloorPart.isNotBlank() &&
            specA.totalFloorPart != specB.totalFloorPart
        ) {
            return false
        }

        if (specA.isExactFloor && specB.isExactFloor) {
            return specA.exactFloorNumber == specB.exactFloorNumber
        }

        if (!specA.isExactFloor && !specB.isExactFloor) {
            if (specA.floorPart == specB.floorPart) return true
            if (specA.floorBand == ArticleIdentityMatcher.FloorBand.UNKNOWN ||
                specB.floorBand == ArticleIdentityMatcher.FloorBand.UNKNOWN
            ) {
                return true
            }
            return specA.floorBand == specB.floorBand
        }

        val exactSpec = if (specA.isExactFloor) specA else specB
        val vagueSpec = if (specA.isExactFloor) specB else specA

        if (vagueSpec.floorBand == ArticleIdentityMatcher.FloorBand.UNKNOWN) return true
        if (exactSpec.floorBand == vagueSpec.floorBand) return true

        val exactFloor = exactSpec.exactFloorNumber ?: return false
        val totalFloor = exactSpec.totalFloorPart.removeSuffix("층").toIntOrNull()
            ?: vagueSpec.totalFloorPart.removeSuffix("층").toIntOrNull()
        if (totalFloor == null || totalFloor <= 0) {
            return exactSpec.floorBand == vagueSpec.floorBand
        }

        val ratio = exactFloor.toDouble() / totalFloor.toDouble()
        return when (vagueSpec.floorBand) {
            ArticleIdentityMatcher.FloorBand.LOW -> ratio <= 0.40 || exactFloor <= 5
            ArticleIdentityMatcher.FloorBand.MID -> ratio in 0.25..0.75
            ArticleIdentityMatcher.FloorBand.HIGH -> ratio >= 0.60
            else -> true
        }
    }

    /** 세대 하나의 요약. 대표 광고는 호가가 가장 낮은 광고(동가이면 구체 층수·상세 정보가 있는 광고 우선)입니다. */
    data class UnitSummary(
        val unitId: String,
        val representative: ArticleSnapshotEntity,
        val adCount: Int,
        val minPriceManwon: Long,
        val maxPriceManwon: Long,
        /** 세대의 광고 중 가장 낮은 월세(월세 금액이 있는 광고가 없으면 0). 대표 광고의 월세와 다를 수 있습니다. */
        val minRentPriceManwon: Long,
        /** 세대 기준 변동 상태 (세대의 최저 호가를 직전 기록과 비교한 결과) */
        val status: String,
        /** 세대 최저 호가의 변동액(만원). 월세에서 보증금이 같으면 월세 변동액. */
        val priceDiffManwon: Long,
        /** 상태의 근거로 보여줄 광고. 재등록이면 다시 올라온 광고(이전 매물번호·이전 호가를 가짐)입니다. */
        val statusArticle: ArticleSnapshotEntity
    ) {
        val tradeTypeCode: String get() = representative.tradeTypeCode
        val areaNo: String get() = representative.areaNo

        val isNew: Boolean
            get() = status == ArticleSnapshotEntity.CHANGE_NEW

        val isRelisted: Boolean
            get() = status in RELISTED_STATUSES

        val isPriceChanged: Boolean
            get() = status in PRICE_CHANGED_STATUSES
    }

    /** 광고 목록(같은 상태군: 모두 활성 또는 모두 종료)을 세대 단위로 요약합니다. */
    fun summarize(articles: List<ArticleSnapshotEntity>): List<UnitSummary> {
        return articles.groupBy { it.effectiveUnitId }.map { (unitId, members) ->
            val priced = members.filter { it.priceManwon > 0L }
            val representative = priced.minWithOrNull(
                compareBy<ArticleSnapshotEntity> { it.priceManwon }
                    .thenBy { it.rentPriceManwon }
                    .thenByDescending { it.isExactFloor }
                    .thenByDescending { it.direction.isNotBlank() }
                    .thenByDescending { it.articleFeatureDesc.isNotBlank() }
                    .thenBy { it.articleNo }
            ) ?: members.first()

            // 세대 기준 상태가 기록되어 있으면 그 값을 쓰고, 없으면(기록하기 전의 옛 기록) 광고 상태들로부터 추정합니다.
            val recorded = members.firstOrNull { it.unitChangeStatus.isNotBlank() }
            val status = recorded?.unitChangeStatus ?: legacyUnitStatus(members.map { it.changeStatus }.toSet())
            val statusArticle = members.firstOrNull { it.changeStatus == status }
                ?: members.firstOrNull { it.changeStatus in RELISTED_STATUSES }.takeIf { status in RELISTED_STATUSES }
                ?: representative

            UnitSummary(
                unitId = unitId,
                representative = representative,
                adCount = members.size,
                minPriceManwon = priced.minOfOrNull { it.priceManwon } ?: 0L,
                maxPriceManwon = priced.maxOfOrNull { it.priceManwon } ?: 0L,
                minRentPriceManwon = members.map { it.rentPriceManwon }.filter { it > 0L }.minOrNull() ?: 0L,
                status = status,
                priceDiffManwon = recorded?.unitPriceDiffManwon ?: statusArticle.priceDiffManwon,
                statusArticle = statusArticle
            )
        }
    }

    /**
     * 세대 기준 상태가 기록되지 않은 옛 기록용: 세대 안의 광고 상태 중 우선순위가 가장 높은 것을 세대 상태로 봅니다.
     * (광고 단위 변동을 세대의 변동처럼 보여주므로 정확하지 않을 수 있습니다.)
     */
    private fun legacyUnitStatus(adStatuses: Set<String>): String =
        LEGACY_STATUS_PRIORITY.firstOrNull { it in adStatuses } ?: ArticleSnapshotEntity.CHANGE_UNCHANGED

    private val LEGACY_STATUS_PRIORITY = listOf(
        ArticleSnapshotEntity.CHANGE_NEW,
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN,
        ArticleSnapshotEntity.CHANGE_PRICE_DOWN,
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP,
        ArticleSnapshotEntity.CHANGE_PRICE_UP,
        ArticleSnapshotEntity.CHANGE_RELISTED
    )

    val RELISTED_STATUSES = setOf(
        ArticleSnapshotEntity.CHANGE_RELISTED,
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN,
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
    )

    val PRICE_CHANGED_STATUSES = setOf(
        ArticleSnapshotEntity.CHANGE_PRICE_DOWN,
        ArticleSnapshotEntity.CHANGE_PRICE_UP,
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN,
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP
    )
}
