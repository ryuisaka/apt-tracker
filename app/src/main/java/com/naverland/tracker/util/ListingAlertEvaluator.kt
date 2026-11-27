package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import kotlin.math.abs

/** 변동 알림 조건 (설정 화면에서 지정) */
data class AlertSettings(
    val notifyNewListing: Boolean = true,
    val notifyPriceDown: Boolean = true,
    val notifyRemoved: Boolean = false,
    /** 알림 대상 거래유형 코드(A1 매매, B1 전세, B2 월세). 비어 있으면 전체. */
    val tradeTypes: Set<String> = emptySet(),
    /** 매매 호가 상한(만원). 0 이면 제한 없음. 매매에만 적용됩니다. */
    val maxDealPriceManwon: Long = 0L
) {
    val isAnyEnabled: Boolean
        get() = notifyNewListing || notifyPriceDown || notifyRemoved
}

data class ListingAlert(
    val kind: Kind,
    val text: String
) {
    enum class Kind(val label: String) {
        NEW("신규"),
        PRICE_DOWN("인하"),
        REMOVED("종료")
    }
}

/** 하루치 세대 목록에서 알림 조건에 맞는 변동을 골라 문장으로 만듭니다. */
object ListingAlertEvaluator {

    fun evaluate(units: List<ListingUnit>, settings: AlertSettings): List<ListingAlert> {
        if (!settings.isAnyEnabled) return emptyList()

        return units.mapNotNull { unit ->
            val article = unit.representative
            if (settings.tradeTypes.isNotEmpty() && article.tradeTypeCode !in settings.tradeTypes) {
                return@mapNotNull null
            }
            if (settings.maxDealPriceManwon > 0L &&
                article.tradeTypeCode == "A1" &&
                article.priceManwon > settings.maxDealPriceManwon
            ) {
                return@mapNotNull null
            }

            val kind = when {
                unit.isRemoved -> ListingAlert.Kind.REMOVED.takeIf { settings.notifyRemoved }
                unit.status == ArticleSnapshotEntity.CHANGE_NEW ->
                    ListingAlert.Kind.NEW.takeIf { settings.notifyNewListing }
                unit.isPriceDown -> ListingAlert.Kind.PRICE_DOWN.takeIf { settings.notifyPriceDown }
                else -> null
            } ?: return@mapNotNull null

            val price = if (article.rentPriceManwon > 0L) {
                "${PriceParser.formatManwon(article.priceManwon)} / ${article.rentPriceManwon}만"
            } else {
                PriceParser.formatManwon(article.priceManwon)
            }
            val change = if (kind == ListingAlert.Kind.PRICE_DOWN) {
                " (▼${PriceParser.formatManwon(abs(unit.priceDiffManwon))})"
            } else {
                ""
            }
            val place = listOf(article.areaName, article.buildingName, "${article.floorInfo}층")
                .filter { it.isNotBlank() && it != "층" }
                .joinToString(" ")

            ListingAlert(
                kind = kind,
                text = "${kind.label} · ${article.tradeTypeName} $price$change · $place"
            )
        }
    }
}
