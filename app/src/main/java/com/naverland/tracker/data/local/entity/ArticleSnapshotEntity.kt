package com.naverland.tracker.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 개별 매물(Article) 일별 스냅샷 및 직전일/이력 대비 변동 상태.
 *
 * changeStatus:
 * - NEW: 순수 신규 등록 매물
 * - RELISTED: 삭제 후 재등록 매물 (호가 동일, 매물번호 변경)
 * - RELISTED_PRICE_DOWN: 삭제 후 호가 인하 재등록 매물
 * - RELISTED_PRICE_UP: 삭제 후 호가 인상 재등록 매물
 * - PRICE_DOWN: 기존 매물번호 유지 호가 인하
 * - PRICE_UP: 기존 매물번호 유지 호가 인상
 * - UNCHANGED: 변동 없음
 * - REMOVED: 삭제/거래완료/노출종료 (해당 세대의 광고가 모두 사라짐)
 * - AD_ADDED / AD_WITHDRAWN: 세대는 그대로이고 중개사 광고만 추가/내림
 *
 * priceDiffManwon: 보증금·매매가 변동액. 월세에서 보증금은 같고 월세만 바뀐 경우에는 월세 변동액.
 *
 * changeStatus / priceDiffManwon 은 "이 광고 한 건"의 변동입니다.
 * 화면·알림·일별 통계가 쓰는 "세대 기준" 변동은 unitChangeStatus / unitPriceDiffManwon 에 따로 기록합니다.
 * (세대의 최저 호가를 직전 기록과 비교한 결과. 다른 중개사가 더 낮은 호가로 광고를 추가한 경우처럼
 *  광고 단위로는 "광고 추가"이지만 세대로는 "호가 인하"인 변화를 놓치지 않기 위함입니다.)
 */
@Entity(
    tableName = "article_snapshots",
    indices = [
        Index(value = ["complexNo", "date", "articleNo"], unique = true),
        Index(value = ["complexNo", "date", "tradeTypeCode"]),
        // 세대별 호가 이력 조회용
        Index(value = ["complexNo", "unitId"])
    ]
)
data class ArticleSnapshotEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val complexNo: String,
    val date: String, // YYYY-MM-DD
    val articleNo: String,
    val propertyUid: String = "", // 매물번호가 바뀌어도 유지되는 물리적 매물 식별 ID
    // 같은 세대를 여러 중개사가 올린 광고들을 하나로 묶는 세대 ID. 건수·통계·신규/종료 판정의 기준.
    val unitId: String = "",
    val previousArticleNo: String = "", // 재등록(Relisted)인 경우 직전 매물번호
    val relistCount: Int = 0, // 삭제 후 재등록 누적 횟수
    val isExactFloor: Boolean = true, // true: 16/29 등 특정층 명시, false: 중/35, 저/29 등 비노출 층대
    val floorClusterLabel: String = "", // 동일 동·평형·중/저/고층 내 별도 세대 구분 라벨
    val articleName: String,
    val tradeTypeCode: String, // A1: 매매, B1: 전세, B2: 월세
    val tradeTypeName: String, // 매매, 전세, 월세
    val areaNo: String,
    val areaName: String,
    val supplyArea: Double = 0.0,
    val exclusiveArea: Double = 0.0,
    val buildingName: String = "", // 예: 101동
    val floorInfo: String = "", // 예: 15/35 또는 중/35
    val direction: String = "", // 예: 남동향
    val dealOrWarrantPrc: String = "", // 예: "12억 5,000"
    val priceManwon: Long = 0L, // 만원 단위 수치
    val rentPrc: String = "", // 월세 금액 문자열
    val rentPriceManwon: Long = 0L, // 월세 만원 단위 수치
    val articleConfirmYmd: String = "", // 확인매물일자
    val articleFeatureDesc: String = "", // 매물 특징 설명
    val tagListText: String = "", // 태그 목록 (예: "신축,역세권,대단지")
    val realtorName: String = "", // 중개업소명
    val sameAddrCnt: Int = 1, // 동일매물 묶음 건수
    val sameAddrMaxPrc: String = "",
    val sameAddrMinPrc: String = "",
    val changeStatus: String = CHANGE_UNCHANGED,
    val previousPriceManwon: Long = 0L,
    val priceDiffManwon: Long = 0L,
    // 세대 기준 변동 상태. 같은 세대의 광고는 모두 같은 값을 가집니다.
    // 비어 있으면 이 값을 기록하기 전(v5 이하)의 기록이며, 그때는 광고 상태들로부터 추정합니다.
    val unitChangeStatus: String = "",
    // 세대 최저 호가의 직전 대비 변동액(만원). 월세에서 보증금이 같으면 월세 변동액.
    val unitPriceDiffManwon: Long = 0L,
    val syncedAt: Long = System.currentTimeMillis()
) {
    val isRelisted: Boolean
        get() = changeStatus == CHANGE_RELISTED ||
            changeStatus == CHANGE_RELISTED_PRICE_DOWN ||
            changeStatus == CHANGE_RELISTED_PRICE_UP

    /** 현재 노출 중인 광고인지 (종료·광고 내림 기록이 아닌지) */
    val isActive: Boolean
        get() = changeStatus != CHANGE_REMOVED && changeStatus != CHANGE_AD_WITHDRAWN

    /** unitId 가 비어 있는 기록은 광고 1건을 1세대로 취급 */
    val effectiveUnitId: String
        get() = unitId.ifBlank { "A_$articleNo" }

    companion object {
        // 세대는 이미 매물로 나와 있었고 다른 중개사가 광고를 추가한 경우 (세대 기준 신규 아님)
        const val CHANGE_AD_ADDED = "AD_ADDED"
        // 중개사 한 곳이 광고를 내렸지만 같은 세대의 다른 광고가 남아 있는 경우 (세대 기준 종료 아님)
        const val CHANGE_AD_WITHDRAWN = "AD_WITHDRAWN"
        const val CHANGE_NEW = "NEW"
        const val CHANGE_RELISTED = "RELISTED"
        const val CHANGE_RELISTED_PRICE_DOWN = "RELISTED_PRICE_DOWN"
        const val CHANGE_RELISTED_PRICE_UP = "RELISTED_PRICE_UP"
        const val CHANGE_PRICE_DOWN = "PRICE_DOWN"
        const val CHANGE_PRICE_UP = "PRICE_UP"
        const val CHANGE_UNCHANGED = "UNCHANGED"
        const val CHANGE_REMOVED = "REMOVED"
    }
}
