package com.naverland.tracker.data.remote

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.RemoteRealTransactionItem
import com.naverland.tracker.util.KoreanLawdCodeResolver
import com.naverland.tracker.util.PriceParser
import java.time.YearMonth
import kotlin.math.abs

/**
 * 네이버 부동산 실거래 목록(세부 평형 타입 `114A`·`114C` 구분 보유)과
 * 국토교통부 실거래 상세 API 응답(등기일자·동·해제여부·거래방식·매수/매도 주체 보유)을
 * 단지 주소·지번·단지명 및 거래 조건으로 정밀 매칭해 하나로 합칩니다.
 */
object MolitTransactionEnricher {

    data class EnrichmentOutcome(
        val items: List<RemoteRealTransactionItem>,
        val matchedCount: Int,
        val registeredCount: Int,
        val addedCancelledCount: Int
    )

    private val EARLIEST_MOLIT_REGISTRATION_YM: YearMonth = YearMonth.of(2023, 1)
    private const val RECENT_REEVALUATE_MONTHS = 10L
    private const val MAX_MONTHS_PER_SYNC = 36

    private val danjiNumRegex = Regex("""(\d+)\s*단지""")
    private val chaNumRegex = Regex("""(\d+)\s*차""")

    /**
     * 이번 동기화에서 국토부 상세 API로 조회할 계약연월 목록을 고릅니다.
     * - 최근 10개월 이내 매매 거래가 있는 달은 잔금 후 등기 전환·계약 해제가 새로 반영될 수 있으므로 항상 재조회합니다.
     * - 그보다 오래된 달(2023.01 이후)은 아직 국토부 상세 정보(등기일·거래유형)가 채워지지 않은 달이거나
     *   [forceFullRefresh] 일 때 조회하며, 이미 등기 정보가 채워진 과거 달은 기존 DB 값을 이어받아 불필요한 호출을 줄입니다.
     */
    fun selectTargetMonths(
        naverTransactions: List<RemoteRealTransactionItem>,
        existingDbTransactions: List<RealTransactionEntity>,
        todayYearMonth: YearMonth,
        forceFullRefresh: Boolean = false
    ): List<YearMonth> {
        val saleMonths = naverTransactions
            .asSequence()
            .filter { it.tradeTypeCode == "A1" && it.tradeYear >= 2023 && it.tradeMonth in 1..12 }
            .map { YearMonth.of(it.tradeYear, it.tradeMonth) }
            .filter { !it.isBefore(EARLIEST_MOLIT_REGISTRATION_YM) && !it.isAfter(todayYearMonth) }
            .distinct()
            .sortedDescending()
            .toList()

        if (saleMonths.isEmpty()) return emptyList()
        if (forceFullRefresh || existingDbTransactions.isEmpty()) {
            return saleMonths.take(MAX_MONTHS_PER_SYNC)
        }

        val enrichedExistingByMonth: Map<YearMonth, Boolean> = existingDbTransactions
            .filter { it.tradeTypeCode == "A1" && it.tradeYear >= 2023 && it.tradeMonth in 1..12 }
            .groupBy { YearMonth.of(it.tradeYear, it.tradeMonth) }
            .mapValues { (_, rows) ->
                rows.any {
                    it.registrationDate.isNotBlank() ||
                        it.buildingName.isNotBlank() ||
                        it.tradeTypeDetail.isNotBlank() ||
                        it.isCancelled
                }
            }

        val recentCutoff = todayYearMonth.minusMonths(RECENT_REEVALUATE_MONTHS)
        return saleMonths
            .filter { ym ->
                !ym.isBefore(recentCutoff) || enrichedExistingByMonth[ym] != true
            }
            .take(MAX_MONTHS_PER_SYNC)
    }

    fun enrich(
        overview: RemoteComplexOverview,
        naverTransactions: List<RemoteRealTransactionItem>,
        molitByMonth: Map<YearMonth, List<MolitAptTradeParser.MolitTradeItem>>,
        existingDbTransactions: List<RealTransactionEntity> = emptyList()
    ): EnrichmentOutcome {
        if (naverTransactions.isEmpty()) {
            return EnrichmentOutcome(emptyList(), 0, 0, 0)
        }

        val queriedMonths = molitByMonth.keys
        val allMolitItems = molitByMonth.values.flatten()
        val complexSelection = filterComplexMolitItems(overview, naverTransactions, allMolitItems)
        val complexMolitItems = complexSelection.items

        val saleIndices = naverTransactions.indices.filter { naverTransactions[it].tradeTypeCode == "A1" }

        data class CandidatePair(
            val naverIdx: Int,
            val molitIdx: Int,
            val sameCancelState: Boolean,
            val areaGap: Double,
            val hasRegistration: Boolean
        )

        val pairs = mutableListOf<CandidatePair>()
        for (nIdx in saleIndices) {
            val nTx = naverTransactions[nIdx]
            val nFloor = parseFloorNumber(nTx.floor)
            for (mIdx in complexMolitItems.indices) {
                val mTx = complexMolitItems[mIdx]
                if (nTx.tradeYear != mTx.dealYear ||
                    nTx.tradeMonth != mTx.dealMonth ||
                    nTx.tradeDate != mTx.dealDay
                ) continue
                if (nTx.dealPriceManwon != mTx.dealAmountManwon) continue
                if (nFloor != null && mTx.floor != 0 && nFloor != mTx.floor) continue

                val areaGap = if (nTx.exclusiveArea > 0.0 && mTx.excluUseAr > 0.0) {
                    abs(nTx.exclusiveArea - mTx.excluUseAr)
                } else {
                    0.0
                }
                if (areaGap > 0.85) continue

                pairs.add(
                    CandidatePair(
                        naverIdx = nIdx,
                        molitIdx = mIdx,
                        sameCancelState = (nTx.isCancelled == mTx.isCancelled),
                        areaGap = areaGap,
                        hasRegistration = mTx.rgstDate.isNotBlank() || mTx.aptDong.isNotBlank()
                    )
                )
            }
        }

        // 취소 상태 일치 → 전용면적 근접 → 등기 정보 보유 순으로 1:1 배타 매칭
        val sortedPairs = pairs.sortedWith(
            compareByDescending<CandidatePair> { it.sameCancelState }
                .thenBy { it.areaGap }
                .thenByDescending { it.hasRegistration }
        )

        val assignedNaver = HashSet<Int>()
        val assignedMolit = HashSet<Int>()
        val molitByNaverIdx = HashMap<Int, MolitAptTradeParser.MolitTradeItem>()

        for (pair in sortedPairs) {
            if (pair.naverIdx in assignedNaver || pair.molitIdx in assignedMolit) continue
            assignedNaver.add(pair.naverIdx)
            assignedMolit.add(pair.molitIdx)
            molitByNaverIdx[pair.naverIdx] = complexMolitItems[pair.molitIdx]
        }

        // 재조회하지 않은 과거 연월의 기존 DB 보강 정보 승계용 풀
        val carryForwardPool = existingDbTransactions
            .filter {
                it.tradeTypeCode == "A1" && (
                    it.registrationDate.isNotBlank() ||
                        it.buildingName.isNotBlank() ||
                        it.tradeTypeDetail.isNotBlank() ||
                        it.buyerType.isNotBlank() ||
                        it.sellerType.isNotBlank() ||
                        it.cancelDate.isNotBlank()
                    )
            }
            .toMutableList()

        var matchedCount = 0
        val enrichedList = ArrayList<RemoteRealTransactionItem>(naverTransactions.size + 8)

        for (idx in naverTransactions.indices) {
            val base = naverTransactions[idx]
            val matchedMolit = molitByNaverIdx[idx]
            if (matchedMolit != null) {
                matchedCount++
                val mergedCancel = base.isCancelled || matchedMolit.isCancelled
                enrichedList.add(
                    base.copy(
                        buildingName = if (mergedCancel) {
                            // 취소 거래는 등기 이전 전 해제 건이므로 미공개 상태가 원칙이나 값이 있으면 보존
                            matchedMolit.aptDong.ifBlank { base.buildingName }
                        } else {
                            matchedMolit.aptDong.ifBlank { base.buildingName }
                        },
                        registrationDate = matchedMolit.rgstDate.ifBlank { base.registrationDate },
                        tradeTypeDetail = matchedMolit.dealingGbn.ifBlank { base.tradeTypeDetail },
                        isCancelled = mergedCancel,
                        cancelDate = matchedMolit.cancelDate.ifBlank { base.cancelDate },
                        buyerType = matchedMolit.buyerType.ifBlank { base.buyerType },
                        sellerType = matchedMolit.sellerType.ifBlank { base.sellerType }
                    )
                )
            } else if (base.tradeTypeCode == "A1") {
                val ym = if (base.tradeYear > 0 && base.tradeMonth in 1..12) {
                    YearMonth.of(base.tradeYear, base.tradeMonth)
                } else {
                    null
                }
                // 이번에 조회하지 않은 과거 달이거나 국토부 일시 장애 시 기존 DB 보강 값을 승계
                val carriedIdx = if (ym == null || ym !in queriedMonths) {
                    carryForwardPool.indexOfFirst { prev -> isSameDealRecord(base, prev) }
                } else {
                    -1
                }
                if (carriedIdx >= 0) {
                    val prev = carryForwardPool.removeAt(carriedIdx)
                    enrichedList.add(
                        base.copy(
                            buildingName = base.buildingName.ifBlank { prev.buildingName },
                            registrationDate = base.registrationDate.ifBlank { prev.registrationDate },
                            tradeTypeDetail = base.tradeTypeDetail.ifBlank { prev.tradeTypeDetail },
                            isCancelled = base.isCancelled || prev.isCancelled,
                            cancelDate = base.cancelDate.ifBlank { prev.cancelDate },
                            buyerType = base.buyerType.ifBlank { prev.buyerType },
                            sellerType = base.sellerType.ifBlank { prev.sellerType }
                        )
                    )
                } else {
                    enrichedList.add(base)
                }
            } else {
                enrichedList.add(base)
            }
        }

        // 네이버 응답에서 취소 거래(deleteYn=Y) 행 자체가 내려오지 않은 경우,
        // 지번·도로명·단지명으로 확실히 특정된 단지의 국토부 취소 거래를 평형이 단일 매칭될 때만 보충합니다.
        var addedCancelled = 0
        if (complexSelection.highConfidenceComplex) {
            for (mIdx in complexMolitItems.indices) {
                if (mIdx in assignedMolit) continue
                val mTx = complexMolitItems[mIdx]
                if (!mTx.isCancelled) continue
                val pyeong = resolveUnambiguousPyeong(mTx.excluUseAr, overview.pyeongList) ?: continue

                addedCancelled++
                enrichedList.add(
                    RemoteRealTransactionItem(
                        tradeTypeCode = "A1",
                        tradeTypeName = "매매",
                        areaNo = pyeong.areaNo,
                        areaName = pyeong.areaName,
                        exclusiveArea = pyeong.exclusiveAreaDouble,
                        buildingName = mTx.aptDong,
                        tradeYear = mTx.dealYear,
                        tradeMonth = mTx.dealMonth,
                        tradeDate = mTx.dealDay,
                        dealPriceManwon = mTx.dealAmountManwon,
                        monthlyRentManwon = 0L,
                        formattedPrice = PriceParser.formatManwon(mTx.dealAmountManwon),
                        floor = if (mTx.floor != 0) "${mTx.floor}층" else "",
                        tradeTypeDetail = mTx.dealingGbn,
                        registrationDate = mTx.rgstDate,
                        isCancelled = true,
                        cancelDate = mTx.cancelDate,
                        buyerType = mTx.buyerType,
                        sellerType = mTx.sellerType
                    )
                )
            }
        }

        // 최신 계약일 순으로 정렬 (같은 날이면 유효 거래 먼저, 높은 금액 먼저)
        val sortedResult = enrichedList.sortedWith(
            compareByDescending<RemoteRealTransactionItem> { it.tradeYear }
                .thenByDescending { it.tradeMonth }
                .thenByDescending { it.tradeDate }
                .thenBy { it.isCancelled }
                .thenByDescending { it.dealPriceManwon }
        )

        val registeredCount = sortedResult.count {
            it.tradeTypeCode == "A1" && !it.isCancelled &&
                (it.registrationDate.isNotBlank() || it.buildingName.isNotBlank())
        }

        return EnrichmentOutcome(
            items = sortedResult,
            matchedCount = matchedCount,
            registeredCount = registeredCount,
            addedCancelledCount = addedCancelled
        )
    }

    private data class ComplexMolitSelection(
        val items: List<MolitAptTradeParser.MolitTradeItem>,
        val highConfidenceComplex: Boolean
    )

    private fun filterComplexMolitItems(
        overview: RemoteComplexOverview,
        naverTransactions: List<RemoteRealTransactionItem>,
        allMolitItems: List<MolitAptTradeParser.MolitTradeItem>
    ): ComplexMolitSelection {
        if (allMolitItems.isEmpty()) return ComplexMolitSelection(emptyList(), false)

        val region = KoreanLawdCodeResolver.resolve(overview.cortarNo, overview.cortarAddress)
        val jibun = KoreanLawdCodeResolver.parseJibun(overview.detailAddress, overview.cortarAddress)
        val road = KoreanLawdCodeResolver.parseRoadAddress(overview.roadAddress)
        val approveYear = overview.useApproveYmd.take(4).toIntOrNull() ?: 0

        val umdFiltered = allMolitItems.filter { item ->
            matchesUmd(region, item)
        }.ifEmpty { allMolitItems }

        // 1단계: 지번(본번·부번) 또는 도로명(도로명·본번·부번) 정확 일치
        val addressMatched = umdFiltered.filter { item ->
            val parcelHit = jibun != null && item.bonbun > 0 &&
                jibun.isSan == item.isSan &&
                jibun.bonbun == item.bonbun &&
                jibun.bubun == item.bubun
            val roadHit = road != null && item.roadNm.isNotBlank() && item.roadNmBonbun > 0 &&
                normalizeRoadName(item.roadNm) == normalizeRoadName(road.roadName) &&
                item.roadNmBonbun == road.bonbun &&
                item.roadNmBubun == road.bubun
            parcelHit || roadHit
        }

        if (addressMatched.isNotEmpty()) {
            val refined = disambiguateSharedParcelByDanjiName(overview.complexName, addressMatched)
            val seqs = refined.map { it.aptSeq }.filter { it.isNotBlank() }.toSet()
            val expanded = if (seqs.isNotEmpty()) {
                umdFiltered.filter { it.aptSeq in seqs || it in refined }
            } else {
                refined
            }
            return ComplexMolitSelection(expanded, highConfidenceComplex = true)
        }

        // 2단계: 정규화된 단지명 + 건축연도 호환 일치
        val nameMatched = umdFiltered.filter { item ->
            val yearOk = approveYear <= 0 || item.buildYear <= 0 || abs(approveYear - item.buildYear) <= 2
            yearOk && areComplexNamesCompatible(overview.complexName, item.aptNm)
        }
        if (nameMatched.isNotEmpty()) {
            val seqs = nameMatched.map { it.aptSeq }.filter { it.isNotBlank() }.toSet()
            val expanded = if (seqs.isNotEmpty()) {
                umdFiltered.filter { it.aptSeq in seqs || it in nameMatched }
            } else {
                nameMatched
            }
            return ComplexMolitSelection(expanded, highConfidenceComplex = true)
        }

        // 3단계: 단지명이 리브랜딩 등으로 다른 경우, 동일 법정동(umd) 안에서
        // 계약일·층·금액·전용면적이 정확히 일치하는 단일 aptSeq 를 역추적
        if (region != null && (region.umdCd.isNotBlank() || region.umdName.isNotBlank())) {
            val naverSales = naverTransactions.filter { it.tradeTypeCode == "A1" && !it.isCancelled }
            val seqHitCounts = HashMap<String, Int>()
            for (item in umdFiltered) {
                if (item.aptSeq.isBlank()) continue
                if (approveYear > 0 && item.buildYear > 0 && abs(approveYear - item.buildYear) > 2) continue
                val hit = naverSales.any { nTx ->
                    nTx.tradeYear == item.dealYear &&
                        nTx.tradeMonth == item.dealMonth &&
                        nTx.tradeDate == item.dealDay &&
                        nTx.dealPriceManwon == item.dealAmountManwon &&
                        parseFloorNumber(nTx.floor) == item.floor &&
                        (nTx.exclusiveArea <= 0.0 || abs(nTx.exclusiveArea - item.excluUseAr) < 0.35)
                }
                if (hit) {
                    seqHitCounts[item.aptSeq] = (seqHitCounts[item.aptSeq] ?: 0) + 1
                }
            }
            if (seqHitCounts.size == 1) {
                val targetSeq = seqHitCounts.keys.single()
                return ComplexMolitSelection(
                    items = umdFiltered.filter { it.aptSeq == targetSeq },
                    highConfidenceComplex = false
                )
            }
        }

        return ComplexMolitSelection(emptyList(), false)
    }

    private fun matchesUmd(
        region: KoreanLawdCodeResolver.ResolvedRegion?,
        item: MolitAptTradeParser.MolitTradeItem
    ): Boolean {
        if (region == null) return true
        if (region.umdCd.length == 5 && item.umdCd.length == 5) {
            return region.umdCd == item.umdCd
        }
        if (region.umdName.isNotBlank() && item.umdNm.isNotBlank()) {
            val a = region.umdName.trim()
            val b = item.umdNm.trim()
            return a == b || a.endsWith(b) || b.endsWith(a)
        }
        return true
    }

    /** 한 필지에 1단지·2단지 등 복수 aptSeq 가 공존할 때 단지 번호로 구분 */
    private fun disambiguateSharedParcelByDanjiName(
        targetName: String,
        items: List<MolitAptTradeParser.MolitTradeItem>
    ): List<MolitAptTradeParser.MolitTradeItem> {
        val distinctAptNames = items.map { it.aptNm }.distinct()
        if (distinctAptNames.size <= 1) return items
        val directMatches = items.filter { areComplexNamesCompatible(targetName, it.aptNm) }
        return directMatches.ifEmpty { items }
    }

    internal fun areComplexNamesCompatible(naverName: String, molitName: String): Boolean {
        val a = normalizeComplexName(naverName)
        val b = normalizeComplexName(molitName)
        if (a.isEmpty() || b.isEmpty()) return false

        // 단지·차수 번호가 양쪽에 모두 명시되어 있는데 서로 다르면 다른 단지로 배제 (예: 1단지 vs 2단지)
        val aDanji = danjiNumRegex.find(naverName)?.groupValues?.get(1)
        val bDanji = danjiNumRegex.find(molitName)?.groupValues?.get(1)
        if (aDanji != null && bDanji != null && aDanji != bDanji) return false

        val aCha = chaNumRegex.find(naverName)?.groupValues?.get(1)
        val bCha = chaNumRegex.find(molitName)?.groupValues?.get(1)
        if (aCha != null && bCha != null && aCha != bCha) return false

        if (a == b) return true
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        return shorter.length >= 3 && longer.contains(shorter)
    }

    internal fun normalizeComplexName(raw: String): String {
        var text = raw.trim().lowercase()
        // 괄호 안 부가 표기 제거: "광화문스페이스본(101동~105동)" -> "광화문스페이스본"
        text = text.replace(Regex("""\([^)]*\)"""), "")
        text = text.replace("e편한세상", "이편한세상")
            .replace("e-편한세상", "이편한세상")
        text = text.replace(Regex("""[^가-힣a-z0-9]"""), "")
        text = text.removeSuffix("아파트")
        return text
    }

    private fun normalizeRoadName(raw: String): String =
        raw.trim().replace(Regex("""\s+"""), "")

    private fun parseFloorNumber(floorText: String): Int? =
        floorText.trim().removeSuffix("층").trim().toIntOrNull()

    private fun isSameDealRecord(
        remote: RemoteRealTransactionItem,
        stored: RealTransactionEntity
    ): Boolean {
        return remote.tradeTypeCode == stored.tradeTypeCode &&
            remote.areaNo == stored.areaNo &&
            remote.tradeYear == stored.tradeYear &&
            remote.tradeMonth == stored.tradeMonth &&
            remote.tradeDate == stored.tradeDate &&
            remote.dealPriceManwon == stored.dealPriceManwon &&
            remote.floor == stored.floor &&
            remote.isCancelled == stored.isCancelled
    }

    private fun resolveUnambiguousPyeong(
        excluUseAr: Double,
        pyeongs: List<ComplexPyeongInfo>
    ): ComplexPyeongInfo? {
        if (excluUseAr <= 0.0 || pyeongs.isEmpty()) return null
        val exact = pyeongs.filter { abs(it.exclusiveAreaDouble - excluUseAr) < 0.008 }
        if (exact.size == 1) return exact.single()
        val close = pyeongs.filter { abs(it.exclusiveAreaDouble - excluUseAr) < 0.15 }
        if (close.size == 1) return close.single()
        if (close.isEmpty()) {
            val broader = pyeongs.filter { abs(it.exclusiveAreaDouble - excluUseAr) < 0.45 }
            if (broader.size == 1) return broader.single()
        }
        return null
    }
}
