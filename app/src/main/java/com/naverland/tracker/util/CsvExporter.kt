package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.DailySnapshotEntity

/**
 * 누적 기록을 CSV 문자열로 변환합니다. 금액 단위는 모두 만원입니다.
 *
 * 매물 기록은 날이 갈수록 커지므로(광고 수 × 일수), 머리글과 본문을 따로 만들 수 있게 해 두었습니다.
 * 내보낼 때는 하루치씩 읽어 [articleSnapshotRows] 로 이어 쓰면 전체를 메모리에 올리지 않습니다.
 */
object CsvExporter {

    /** Excel 이 한글을 깨지 않고 열도록 파일 맨 앞에 붙이는 UTF-8 BOM */
    const val UTF8_BOM = "\uFEFF"

    fun dailySnapshotsCsv(snapshots: List<DailySnapshotEntity>): String {
        val header = listOf(
            "날짜", "평형", "매매건수", "전세건수", "월세건수", "전체광고수",
            "매매최저", "매매최고", "매매평균", "전세최저", "전세최고", "전세평균",
            "월세최저보증금", "월세최저월세", "신규", "재등록", "종료", "호가변동"
        )
        val rows = snapshots
            .sortedWith(compareBy<DailySnapshotEntity> { it.date }.thenBy { if (it.areaNo == "ALL") "" else it.areaName })
            .map {
                listOf(
                    it.date, it.areaName, it.dealCount, it.leaseCount, it.rentCount, it.totalAdCount,
                    it.dealMinPriceManwon, it.dealMaxPriceManwon, it.dealAvgPriceManwon,
                    it.leaseMinPriceManwon, it.leaseMaxPriceManwon, it.leaseAvgPriceManwon,
                    it.rentMinDepositManwon, it.rentMinMonthlyManwon,
                    it.newArticleCount, it.relistedArticleCount, it.removedArticleCount, it.priceChangedCount
                )
            }
        return toCsv(header, rows)
    }

    /** 매물 기록 전체를 한 번에 CSV 로 만듭니다(머리글 포함). 기록이 많으면 머리글·본문을 나눠 쓰세요. */
    fun articleSnapshotsCsv(articles: List<ArticleSnapshotEntity>): String =
        articleSnapshotsHeader() + articleSnapshotRows(articles)

    fun articleSnapshotsHeader(): String = line(
        listOf(
            "날짜", "세대ID", "매물번호", "상태", "세대상태", "세대변동액", "거래유형", "평형", "전용면적", "동", "층", "향",
            "가격", "월세", "직전가격", "변동액", "중개사", "확인일", "이전매물번호", "설명"
        )
    )

    /** 머리글 없는 본문. 날짜 → 세대 → 매물번호 순으로 정렬해 씁니다. */
    fun articleSnapshotRows(articles: List<ArticleSnapshotEntity>): String {
        val rows = articles
            .sortedWith(compareBy<ArticleSnapshotEntity> { it.date }.thenBy { it.effectiveUnitId }.thenBy { it.articleNo })
            .map {
                listOf(
                    it.date, it.effectiveUnitId, it.articleNo, statusLabel(it.changeStatus),
                    // 세대 기준 상태는 기록이 있는 날부터 채워집니다(그 전 기록은 빈칸).
                    if (it.unitChangeStatus.isBlank()) "" else statusLabel(it.unitChangeStatus),
                    it.unitPriceDiffManwon, it.tradeTypeName,
                    it.areaName, it.exclusiveArea, it.buildingName, it.floorInfo, it.direction,
                    it.priceManwon, it.rentPriceManwon, it.previousPriceManwon, it.priceDiffManwon,
                    it.realtorName, it.articleConfirmYmd, it.previousArticleNo, it.articleFeatureDesc
                )
            }
        return rows.joinToString("") { line(it) }
    }

    fun statusLabel(changeStatus: String): String = when (changeStatus) {
        ArticleSnapshotEntity.CHANGE_NEW -> "신규"
        ArticleSnapshotEntity.CHANGE_RELISTED -> "재등록"
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN -> "재등록(인하)"
        ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_UP -> "재등록(인상)"
        ArticleSnapshotEntity.CHANGE_PRICE_DOWN -> "인하"
        ArticleSnapshotEntity.CHANGE_PRICE_UP -> "인상"
        ArticleSnapshotEntity.CHANGE_REMOVED -> "종료"
        ArticleSnapshotEntity.CHANGE_AD_ADDED -> "광고추가"
        ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN -> "광고내림"
        else -> "유지"
    }

    private fun toCsv(header: List<String>, rows: List<List<Any?>>): String {
        val sb = StringBuilder()
        sb.append(line(header))
        rows.forEach { row -> sb.append(line(row)) }
        return sb.toString()
    }

    /** 값 목록을 CSV 한 줄(줄바꿈 포함)로 만듭니다. */
    private fun line(values: List<Any?>): String = values.joinToString(",") { cell(it) } + "\r\n"

    /** 숫자는 그대로(음수 변동액 포함), 글자 값은 수식으로 읽히지 않게 보호한 뒤 기록합니다. */
    private fun cell(value: Any?): String = when (value) {
        null -> ""
        is Number -> value.toString()
        else -> escape(neutralizeFormula(value.toString()))
    }

    /**
     * 표 계산 프로그램은 `=`, `+`, `-`, `@` 로 시작하는 칸을 수식으로 해석합니다.
     * 중개사 설명("=급매=", "-올수리-" 등)이 오류(#NAME?)로 보이거나 수식으로 실행되지 않도록
     * 그런 글자 값 앞에 작은따옴표를 붙여 글자로 읽히게 합니다.
     */
    fun neutralizeFormula(text: String): String {
        val first = text.firstOrNull() ?: return text
        return if (first in FORMULA_TRIGGERS) "'$text" else text
    }

    private val FORMULA_TRIGGERS = setOf('=', '+', '-', '@', '\t', '\r')

    /** 쉼표·따옴표·줄바꿈이 있는 값은 따옴표로 감싸고, 값 안의 따옴표는 두 번 씁니다. */
    fun escape(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
