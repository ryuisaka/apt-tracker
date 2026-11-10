package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.remote.dto.RemoteArticleItem

/**
 * 중복 매물 처리: 같은 세대를 여러 중개사가 각각 올린 광고들을 하나의 "세대(unit)"로 묶습니다.
 *
 * 1) 같은 날 안에서의 묶음
 *    네이버는 광고마다 "동일 주소 묶음" 정보(sameAddrCnt, 묶음 최고가·최저가)를 내려줍니다.
 *    같은 세대의 광고들은 이 값이 서로 같으므로 (동·평형·거래유형·층·향 + 묶음 정보)가 일치하는
 *    광고를 한 세대로 봅니다. sameAddrCnt 가 1 이면 그 광고 하나가 한 세대입니다.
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
        ads.groupBy { clusterKey(it.item) }.values.forEach { members ->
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

    private fun clusterKey(item: RemoteArticleItem): String {
        if (item.sameAddrCnt <= 1) return "A|${item.articleNo}"
        return listOf(
            "S",
            item.buildingName.trim().removeSuffix("동").trim(),
            item.areaNo,
            item.tradeTypeCode,
            item.floorInfo.trim(),
            item.direction.trim(),
            item.sameAddrCnt.toString(),
            item.sameAddrMinPrc.trim(),
            item.sameAddrMaxPrc.trim()
        ).joinToString("|")
    }

    /** 세대 하나의 요약. 대표 광고는 호가가 가장 낮은 광고입니다. */
    data class UnitSummary(
        val unitId: String,
        val representative: ArticleSnapshotEntity,
        val adCount: Int,
        val minPriceManwon: Long,
        val maxPriceManwon: Long,
        val statuses: Set<String>
    ) {
        val tradeTypeCode: String get() = representative.tradeTypeCode
        val areaNo: String get() = representative.areaNo

        val isNew: Boolean
            get() = ArticleSnapshotEntity.CHANGE_NEW in statuses

        val isRelisted: Boolean
            get() = statuses.any { it in RELISTED_STATUSES }

        val isPriceChanged: Boolean
            get() = statuses.any { it in PRICE_CHANGED_STATUSES }
    }

    /** 광고 목록(같은 상태군: 모두 활성 또는 모두 종료)을 세대 단위로 요약합니다. */
    fun summarize(articles: List<ArticleSnapshotEntity>): List<UnitSummary> {
        return articles.groupBy { it.effectiveUnitId }.map { (unitId, members) ->
            val priced = members.filter { it.priceManwon > 0L }
            val representative = priced.minWithOrNull(
                compareBy<ArticleSnapshotEntity> { it.priceManwon }.thenBy { it.rentPriceManwon }
            ) ?: members.first()
            UnitSummary(
                unitId = unitId,
                representative = representative,
                adCount = members.size,
                minPriceManwon = priced.minOfOrNull { it.priceManwon } ?: 0L,
                maxPriceManwon = priced.maxOfOrNull { it.priceManwon } ?: 0L,
                statuses = members.map { it.changeStatus }.toSet()
            )
        }
    }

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
