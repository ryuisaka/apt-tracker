package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.DailySnapshotEntity

/** 누적 기록을 CSV 문자열로 변환합니다. 금액 단위는 모두 만원입니다. */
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

    fun articleSnapshotsCsv(articles: List<ArticleSnapshotEntity>): String {
        val header = listOf(
            "날짜", "세대ID", "매물번호", "상태", "거래유형", "평형", "전용면적", "동", "층", "향",
            "가격", "월세", "직전가격", "변동액", "중개사", "확인일", "이전매물번호", "설명"
        )
        val rows = articles
            .sortedWith(compareBy<ArticleSnapshotEntity> { it.date }.thenBy { it.effectiveUnitId }.thenBy { it.articleNo })
            .map {
                listOf(
                    it.date, it.effectiveUnitId, it.articleNo, statusLabel(it.changeStatus), it.tradeTypeName,
                    it.areaName, it.exclusiveArea, it.buildingName, it.floorInfo, it.direction,
                    it.priceManwon, it.rentPriceManwon, it.previousPriceManwon, it.priceDiffManwon,
                    it.realtorName, it.articleConfirmYmd, it.previousArticleNo, it.articleFeatureDesc
                )
            }
        return toCsv(header, rows)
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
        sb.append(header.joinToString(",") { escape(it) }).append("\r\n")
        rows.forEach { row ->
            sb.append(row.joinToString(",") { escape(it?.toString().orEmpty()) }).append("\r\n")
        }
        return sb.toString()
    }

    /** 쉼표·따옴표·줄바꿈이 있는 값은 따옴표로 감싸고, 값 안의 따옴표는 두 번 씁니다. */
    fun escape(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
