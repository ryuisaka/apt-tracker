package com.naverland.tracker.util

import java.text.NumberFormat
import java.util.Locale

/**
 * 네이버 부동산 가격 문자열("12억 5,000", "8억", "6,500" 등)을 만원 단위(Long)로 파싱 및 포맷팅합니다.
 */
object PriceParser {

    /**
     * 네이버 부동산의 dealOrWarrantPrc / rentPrc 문자열을 만원 단위 Long 값으로 변환합니다.
     * 예:
     * - "12억 5,000" -> 125000L
     * - "11억" -> 110000L
     * - "8,500" -> 8500L
     * - "1억 500" -> 10500L
     */
    fun parseToManwon(priceText: String?): Long {
        if (priceText.isNullOrBlank()) return 0L
        val cleaned = priceText.replace(",", "").replace("원", "").replace("만", "").trim()
        if (cleaned.isEmpty() || cleaned == "-") return 0L

        return try {
            if (cleaned.contains("억")) {
                val parts = cleaned.split("억")
                val eok = parts.getOrNull(0)?.trim()?.toLongOrNull() ?: 0L
                val man = parts.getOrNull(1)?.trim()?.replace(" ", "")?.toLongOrNull() ?: 0L
                eok * 10_000L + man
            } else {
                cleaned.replace(" ", "").toLongOrNull() ?: 0L
            }
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * 만원 단위(Long) 숫자를 한국식 부동산 가격 표기("12억 5,000", "8,500만")로 변환합니다.
     */
    fun formatManwon(manwon: Long?): String {
        if (manwon == null || manwon <= 0L) return "-"
        val eok = manwon / 10_000L
        val remainder = manwon % 10_000L
        val numberFormat = NumberFormat.getNumberInstance(Locale.KOREA)
        return when {
            eok > 0 && remainder > 0 -> "${eok}억 ${numberFormat.format(remainder)}"
            eok > 0 -> "${eok}억"
            else -> "${numberFormat.format(remainder)}만"
        }
    }

    /**
     * 차트 축 표기용 간략 포맷 (예: 125000 -> "12.5억")
     */
    fun formatShortEok(manwon: Long?): String {
        if (manwon == null || manwon <= 0L) return "-"
        return if (manwon >= 10_000L) {
            val eok = manwon / 10_000.0
            if (manwon % 10_000L == 0L) {
                "${manwon / 10_000L}억"
            } else {
                String.format(Locale.KOREA, "%.1f억", eok)
            }
        } else {
            "${NumberFormat.getNumberInstance(Locale.KOREA).format(manwon)}만"
        }
    }
}
