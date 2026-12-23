package com.naverland.tracker.util

import com.naverland.tracker.data.local.entity.RealTransactionEntity

/**
 * 실거래가 탭 상단 요약 카드(최근 거래가 · 최고 실거래가 · 최근 계약일) 계산기.
 *
 * 기존에는 선택된 거래유형 필터(전체/매매/전세/월세)와 무관하게 매매(A1)만 집계하여
 * 전세(B1)·월세(B2) 선택 시 금액이 '-'로 비어 보이던 문제를 해결합니다.
 */
data class RealTransactionSummary(
    val effectiveTradeTypeCode: String,
    val latestLabel: String,
    val latestPriceText: String,
    val maxLabel: String,
    val maxPriceText: String,
    val latestDateText: String
) {
    companion object {

        fun summarize(
            transactions: List<RealTransactionEntity>,
            selectedTradeType: String
        ): RealTransactionSummary {
            val validTransactions = transactions.filter { !it.isCancelled }
            val latestDate = validTransactions.firstOrNull()?.formattedDate?.ifBlank { "-" } ?: "-"

            val deals = validTransactions.filter { it.tradeTypeCode == "A1" && it.dealPriceManwon > 0L }
            val leases = validTransactions.filter { it.tradeTypeCode == "B1" && it.dealPriceManwon > 0L }
            val rents = validTransactions.filter {
                it.tradeTypeCode == "B2" && (it.dealPriceManwon > 0L || it.monthlyRentManwon > 0L)
            }

            return when (selectedTradeType) {
                "A1" -> summarizeDealOrLease(
                    items = deals,
                    tradeTypeCode = "A1",
                    latestLabel = "최근 거래가",
                    maxLabel = "최고 실거래가",
                    latestDate = latestDate
                )

                "B1" -> summarizeDealOrLease(
                    items = leases,
                    tradeTypeCode = "B1",
                    latestLabel = "최근 전세가",
                    maxLabel = "최고 전세가",
                    latestDate = latestDate
                )

                "B2" -> summarizeRent(
                    items = rents,
                    latestDate = latestDate
                )

                else -> when {
                    deals.isNotEmpty() -> summarizeDealOrLease(
                        items = deals,
                        tradeTypeCode = "A1",
                        latestLabel = "최근 매매가",
                        maxLabel = "최고 매매가",
                        latestDate = latestDate
                    )
                    leases.isNotEmpty() -> summarizeDealOrLease(
                        items = leases,
                        tradeTypeCode = "B1",
                        latestLabel = "최근 전세가",
                        maxLabel = "최고 전세가",
                        latestDate = latestDate
                    )
                    rents.isNotEmpty() -> summarizeRent(
                        items = rents,
                        latestDate = latestDate
                    )
                    else -> RealTransactionSummary(
                        effectiveTradeTypeCode = "A1",
                        latestLabel = "최근 거래가",
                        latestPriceText = "-",
                        maxLabel = "최고 실거래가",
                        maxPriceText = "-",
                        latestDateText = latestDate
                    )
                }
            }
        }

        private fun summarizeDealOrLease(
            items: List<RealTransactionEntity>,
            tradeTypeCode: String,
            latestLabel: String,
            maxLabel: String,
            latestDate: String
        ): RealTransactionSummary {
            val latestPrice = items.firstOrNull()?.dealPriceManwon ?: 0L
            val maxPrice = items.maxOfOrNull { it.dealPriceManwon } ?: 0L
            return RealTransactionSummary(
                effectiveTradeTypeCode = tradeTypeCode,
                latestLabel = latestLabel,
                latestPriceText = if (latestPrice > 0L) PriceParser.formatManwon(latestPrice) else "-",
                maxLabel = maxLabel,
                maxPriceText = if (maxPrice > 0L) PriceParser.formatManwon(maxPrice) else "-",
                latestDateText = latestDate
            )
        }

        private fun summarizeRent(
            items: List<RealTransactionEntity>,
            latestDate: String
        ): RealTransactionSummary {
            val latestTx = items.firstOrNull()
            val maxRentTx = items.maxWithOrNull(
                compareBy<RealTransactionEntity> { it.monthlyRentManwon }
                    .thenBy { it.dealPriceManwon }
            )
            return RealTransactionSummary(
                effectiveTradeTypeCode = "B2",
                latestLabel = "최근 월세가",
                latestPriceText = latestTx?.let(::formatRentPrice) ?: "-",
                maxLabel = "최고 월세 거래",
                maxPriceText = maxRentTx?.let(::formatRentPrice) ?: "-",
                latestDateText = latestDate
            )
        }

        fun formatRentPrice(tx: RealTransactionEntity): String {
            if (tx.formattedPrice.isNotBlank()) return tx.formattedPrice
            val deposit = PriceParser.formatManwon(tx.dealPriceManwon)
            return if (tx.monthlyRentManwon > 0L) {
                "$deposit/${tx.monthlyRentManwon}"
            } else {
                deposit
            }
        }
    }
}
