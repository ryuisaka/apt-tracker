package com.naverland.tracker.data.remote

import com.naverland.tracker.data.local.SyncPreferences
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.dto.ComplexRemoteBundle
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.RemoteOfficialPriceItem
import com.naverland.tracker.data.remote.dto.RemoteRealTransactionItem
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * 네이버페이 부동산(fin.land.naver.com/front-api/v1) 데이터 수집 클라이언트.
 *
 * 원칙:
 * - 수집 실패는 [NaverFetchException] 으로 전달합니다. 대체·샘플 데이터로 메우지 않습니다.
 * - 단지 개요와 매물 목록은 "전부 받았을 때만" 성공입니다. 일부만 받은 결과는 반환하지 않습니다.
 * - 실거래가·공시가격은 부가 정보이므로 실패 시 null(기존 데이터 유지)로 돌려줍니다.
 * - 모든 fin.land front-api 호출은 [NaverLandSessionBridge.fetchInBrowser] 를 통해
 *   실제 Chromium WebView 컨텍스트(TLS·쿠키·same-origin 헤더)에서 수행합니다.
 */
class NaverLandRemoteDataSource(
    private val syncPreferences: SyncPreferences,
    private val sessionBridge: NaverLandSessionBridge,
    private val molitDataSource: MolitAptTradeRemoteDataSource = MolitAptTradeRemoteDataSource(syncPreferences)
) {

    suspend fun searchComplexes(keyword: String): List<SearchComplexItem> = withContext(Dispatchers.IO) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val json = getFinJson("/front-api/v1/search/autocomplete/complexes?keyword=$encoded&size=20&page=0")
        NaverLandResponseParser.parseFinSearch(json)
    }

    /**
     * @param includeReference true 이면 실거래가·공시가격도 수집합니다(요청 수가 많아 하루 1회 정도만 권장).
     * @param existingRealTransactions 이미 DB 에 저장된 실거래 내역(국토부 과거 등기·상세 데이터 승계 및 조회 월 최적화용)
     * @param forceFullMolit 수동 "다시 받기" 등으로 국토부 상세 데이터를 전체 대상 기간에 대해 다시 조회할지 여부
     * @throws NaverFetchException 개요 또는 매물 목록을 온전히 수집하지 못한 경우
     */
    suspend fun fetchComplexBundle(
        complexNo: String,
        includeReference: Boolean,
        existingRealTransactions: List<com.naverland.tracker.data.local.entity.RealTransactionEntity> = emptyList(),
        forceFullMolit: Boolean = false
    ): ComplexRemoteBundle = withContext(Dispatchers.IO) {
        val overview = fetchOverview(complexNo)
        val articles = fetchAllArticles(complexNo, overview)

        if (!includeReference) {
            return@withContext ComplexRemoteBundle(
                overview = overview,
                articles = articles,
                realTransactions = null,
                officialPrices = null
            )
        }

        val realTransactions = fetchReference("실거래가") {
            fetchRealTransactions(
                complexNo = complexNo,
                overview = overview,
                existingRealTransactions = existingRealTransactions,
                forceFullMolit = forceFullMolit
            )
        }
        val officialPrices = fetchReference("공시가격") { fetchOfficialPrices(complexNo, overview) }

        ComplexRemoteBundle(
            overview = overview,
            articles = articles,
            realTransactions = realTransactions.items,
            officialPrices = officialPrices.items,
            referenceReport = listOf(realTransactions.report, officialPrices.report)
        )
    }

    /**
     * 부가 정보 수집 결과: 읽어낸 항목과, 응답에서 아무것도 못 읽었을 때 보여줄 응답 구조.
     * note 는 수집 범위에 대해 덧붙일 말(예: 국토부 등기 확인 건수, 평형별 공시가격 범위)입니다.
     */
    private class Fetched<T>(val items: List<T>, val responseShape: String, val note: String = "")

    private class ReferenceOutcome<T>(val items: List<T>?, val report: String)

    /**
     * 부가 정보(실거래가·공시가격) 수집. 실패해도 매물 수집 결과에는 영향을 주지 않지만,
     * 왜 비어 있는지 알 수 있도록 결과를 문장으로 남깁니다.
     */
    private suspend fun <T> fetchReference(
        label: String,
        block: suspend () -> Fetched<T>
    ): ReferenceOutcome<T> {
        return try {
            val fetched = block()
            if (fetched.items.isNotEmpty()) {
                ReferenceOutcome(
                    fetched.items,
                    ReferenceReport.collected(label, fetched.items.size, fetched.note)
                )
            } else {
                ReferenceOutcome(fetched.items, ReferenceReport.empty(label, fetched.responseShape))
            }
        } catch (e: NaverFetchException) {
            ReferenceOutcome(null, ReferenceReport.failed(label, e.message))
        }
    }

    private suspend fun fetchOverview(complexNo: String): RemoteComplexOverview {
        val complexJson = getFinJson("/front-api/v1/complex?complexNumber=$complexNo")
        delay(OVERVIEW_STEP_DELAY_MS)
        val pyeongJson = try {
            getFinJson("/front-api/v1/complex/pyeongList?complexNumber=$complexNo")
        } catch (e: NaverFetchException) {
            if (e.reason == FetchFailureReason.NOT_FOUND) null else throw e
        }
        return NaverLandResponseParser.parseFinOverview(complexNo, complexJson, pyeongJson)
    }

    /**
     * 단지의 모든 매물을 수집합니다. 한 페이지라도 실패하면 전체를 실패로 처리합니다.
     * (일부만 저장하면 수집하지 못한 매물이 "삭제"로 기록되기 때문입니다.)
     */
    private suspend fun fetchAllArticles(
        complexNo: String,
        overview: RemoteComplexOverview
    ): List<RemoteArticleItem> {
        val articles = mutableListOf<RemoteArticleItem>()
        val seenArticleNos = HashSet<String>()
        var seed = ""
        var lastInfo = JSONArray()
        var page = 1
        var hasMore = true

        while (hasMore) {
            if (page > MAX_ARTICLE_PAGES) {
                throw NaverFetchException(
                    FetchFailureReason.TOO_MANY_ARTICLES,
                    "${articles.size}건 초과"
                )
            }

            val payload = JSONObject().apply {
                put("size", ARTICLE_PAGE_SIZE)
                put("complexNumber", complexNo)
                put("tradeTypes", JSONArray())
                put("pyeongTypes", JSONArray())
                put("dongNumbers", JSONArray())
                put("userChannelType", "PC")
                put("articleSortType", "RANKING_DESC")
                put("lastInfo", lastInfo)
                if (seed.isNotBlank()) {
                    put("seed", seed)
                }
            }

            val json = postFinJson("/front-api/v1/complex/article/list", payload.toString())
            val parsed = NaverLandResponseParser.parseFinArticlePage(json, overview)
            parsed.articles.forEach { if (seenArticleNos.add(it.articleNo)) articles.add(it) }

            if (parsed.seed.isNotBlank()) {
                seed = parsed.seed
            }
            val nextLastInfo = parsed.lastInfo
            val cursorAdvanced = nextLastInfo != null &&
                nextLastInfo.length() > 0 &&
                nextLastInfo.toString() != lastInfo.toString()
            if (nextLastInfo != null) {
                lastInfo = nextLastInfo
            }

            hasMore = parsed.hasNextPage && cursorAdvanced
            page++
            if (hasMore) delay(ARTICLE_PAGE_DELAY_MS)
        }
        return articles
    }

    /**
     * 미등록 단지를 비교 화면에서 즉시 조회할 때 쓰는 경량 수집 경로.
     * 공시가격이나 전체 평형 실거래를 한꺼번에 받지 않고 단지 개요와 현재 매물만 먼저 가져옵니다.
     */
    suspend fun fetchOverviewAndArticles(
        complexNo: String
    ): Pair<RemoteComplexOverview, List<RemoteArticleItem>> = withContext(Dispatchers.IO) {
        val overview = fetchOverview(complexNo)
        val articles = fetchAllArticles(complexNo, overview)
        overview to articles
    }

    /**
     * 비교 화면에서 선택한 평형([pyeongs])에 대해서만 최근 5년 실거래가(기본 매매·전세)를 수집합니다.
     */
    suspend fun fetchRealTransactionsForPyeongs(
        complexNo: String,
        pyeongs: List<ComplexPyeongInfo>,
        tradeTypes: List<Pair<String, String>> = listOf("A1" to "매매", "B1" to "전세")
    ): List<RemoteRealTransactionItem> = withContext(Dispatchers.IO) {
        if (pyeongs.isEmpty() || tradeTypes.isEmpty()) return@withContext emptyList()
        fetchRealTransactionsInternal(complexNo, pyeongs, tradeTypes).items
    }

    private suspend fun fetchRealTransactions(
        complexNo: String,
        overview: RemoteComplexOverview,
        existingRealTransactions: List<com.naverland.tracker.data.local.entity.RealTransactionEntity> = emptyList(),
        forceFullMolit: Boolean = false
    ): Fetched<RemoteRealTransactionItem> {
        val tradeTypes = listOf("A1" to "매매", "B1" to "전세", "B2" to "월세")
        val naverFetched = fetchRealTransactionsInternal(complexNo, overview.pyeongList, tradeTypes)
        if (naverFetched.items.isEmpty()) return naverFetched

        if (!molitDataSource.hasApiKey()) {
            val carried = MolitTransactionEnricher.enrich(
                overview = overview,
                naverTransactions = naverFetched.items,
                molitByMonth = emptyMap(),
                existingDbTransactions = existingRealTransactions
            )
            return Fetched(carried.items, naverFetched.responseShape, naverFetched.note)
        }

        val region = com.naverland.tracker.util.KoreanLawdCodeResolver.resolve(
            cortarNo = overview.cortarNo,
            cortarAddress = overview.cortarAddress
        )
        if (region == null) {
            val carried = MolitTransactionEnricher.enrich(
                overview = overview,
                naverTransactions = naverFetched.items,
                molitByMonth = emptyMap(),
                existingDbTransactions = existingRealTransactions
            )
            return Fetched(
                items = carried.items,
                responseShape = naverFetched.responseShape,
                note = "법정동코드 미확인으로 국토부 등기 조회 생략"
            )
        }

        val todayYm = YearMonth.now(SEOUL_ZONE)
        val targetMonths = MolitTransactionEnricher.selectTargetMonths(
            naverTransactions = naverFetched.items,
            existingDbTransactions = existingRealTransactions,
            todayYearMonth = todayYm,
            forceFullRefresh = forceFullMolit
        )
        if (targetMonths.isEmpty()) {
            val carried = MolitTransactionEnricher.enrich(
                overview = overview,
                naverTransactions = naverFetched.items,
                molitByMonth = emptyMap(),
                existingDbTransactions = existingRealTransactions
            )
            val regCnt = carried.registeredCount
            val note = if (regCnt > 0) "국토부 등기 ${regCnt}건 확인" else ""
            return Fetched(carried.items, naverFetched.responseShape, note)
        }

        return try {
            val molitByMonth = molitDataSource.fetchTradesForMonths(region.lawdCd, targetMonths)
            val enriched = MolitTransactionEnricher.enrich(
                overview = overview,
                naverTransactions = naverFetched.items,
                molitByMonth = molitByMonth,
                existingDbTransactions = existingRealTransactions
            )
            val noteParts = mutableListOf<String>()
            if (enriched.registeredCount > 0) {
                noteParts.add("국토부 등기 ${enriched.registeredCount}건 확인")
            } else if (enriched.matchedCount > 0) {
                noteParts.add("국토부 상세 ${enriched.matchedCount}건 연동")
            } else {
                noteParts.add("국토부 조회 완료")
            }
            if (enriched.addedCancelledCount > 0) {
                noteParts.add("취소 ${enriched.addedCancelledCount}건 보강")
            }
            Fetched(
                items = enriched.items,
                responseShape = naverFetched.responseShape,
                note = noteParts.joinToString(" · ")
            )
        } catch (e: MolitAptTradeParser.MolitApiException) {
            val carried = MolitTransactionEnricher.enrich(
                overview = overview,
                naverTransactions = naverFetched.items,
                molitByMonth = emptyMap(),
                existingDbTransactions = existingRealTransactions
            )
            Fetched(
                items = carried.items,
                responseShape = naverFetched.responseShape,
                note = e.message
            )
        }
    }

    private suspend fun fetchRealTransactionsInternal(
        complexNo: String,
        pyeongs: List<ComplexPyeongInfo>,
        tradeTypes: List<Pair<String, String>>
    ): Fetched<RemoteRealTransactionItem> {
        val result = LinkedHashSet<RemoteRealTransactionItem>()
        var firstShape: String? = null
        val cutoffDate = LocalDate.now(SEOUL_ZONE).minusYears(REAL_PRICE_LOOKBACK_YEARS)

        for (pyeong in pyeongs) {
            for ((tradeCode, tradeName) in tradeTypes) {
                var page = 0
                var hasMore = true
                while (hasMore && page < MAX_REAL_PRICE_PAGES) {
                    val path = "/front-api/v1/complex/v2/pyeong/realPrice" +
                        "?complexNumber=$complexNo&pyeongTypeNumber=${pyeong.areaNo}" +
                        "&tradeType=$tradeCode&page=$page&size=$REAL_PRICE_PAGE_SIZE"
                    val json = try {
                        getFinJson(path)
                    } catch (e: NaverFetchException) {
                        // 특정 평형·거래유형(예: 월세 거래 없음)의 NOT_FOUND/NO_DATA 만 건너뜁니다.
                        if (e.reason == FetchFailureReason.NOT_FOUND) break else throw e
                    }
                    if (firstShape == null) firstShape = JsonShape.describe(json)

                    val parsed = NaverLandResponseParser.parseFinRealTransactions(json, pyeong, tradeCode, tradeName)
                    var reachedBeforeCutoff = false
                    for (item in parsed.items) {
                        val txDate = runCatching {
                            LocalDate.of(item.tradeYear, item.tradeMonth, item.tradeDate)
                        }.getOrNull()
                        if (txDate != null && txDate.isBefore(cutoffDate)) {
                            reachedBeforeCutoff = true
                            continue
                        }
                        result.add(item)
                    }

                    hasMore = parsed.hasNextPage && parsed.items.isNotEmpty() && !reachedBeforeCutoff
                    page++
                    delay(REFERENCE_REQUEST_DELAY_MS)
                }
            }
        }
        return Fetched(result.toList(), firstShape ?: "평형 정보 없음")
    }

    private suspend fun fetchOfficialPrices(
        complexNo: String,
        overview: RemoteComplexOverview
    ): Fetched<RemoteOfficialPriceItem> {
        val result = mutableListOf<RemoteOfficialPriceItem>()
        var firstShape: String? = null
        var lastNotFound: NaverFetchException? = null

        for (pyeong in overview.pyeongList) {
            try {
                val path = "/front-api/v1/complex/declaredValue/pyeongType" +
                    "?complexNumber=$complexNo&pyeongTypeNumber=${pyeong.areaNo}"
                val json = getFinJson(path)
                if (firstShape == null) firstShape = JsonShape.describe(json)
                NaverLandResponseParser.parseFinDeclaredValue(json, pyeong)?.let { result.add(it) }
            } catch (e: NaverFetchException) {
                // 일부 평형에 공시가격이 없어 나는 NOT_FOUND/NO_DATA 만 건너뜁니다.
                if (e.reason != FetchFailureReason.NOT_FOUND) throw e
                lastNotFound = e
            }
            delay(REFERENCE_REQUEST_DELAY_MS)
        }

        if (result.isEmpty() && lastNotFound != null && firstShape == null) {
            throw lastNotFound
        }

        val shapeReport = if (firstShape != null) {
            "(평형별 공시가격) $firstShape"
        } else {
            "평형 정보 없음"
        }
        val note = if (result.isNotEmpty()) "평형별 공시가격 범위" else ""
        return Fetched(result, shapeReport, note)
    }

    // ---------------------------------------------------------------------------------------
    // fin.land WebView fetch()
    // ---------------------------------------------------------------------------------------

    private suspend fun getFinJson(pathAndQuery: String): JSONObject =
        requestFinJson(method = "GET", pathAndQuery = pathAndQuery, jsonBody = null)

    private suspend fun postFinJson(pathAndQuery: String, jsonBody: String): JSONObject =
        requestFinJson(method = "POST", pathAndQuery = pathAndQuery, jsonBody = jsonBody)

    /**
     * `fin.land.naver.com` 오리진 WebView 안에서 GET/POST JSON 요청을 실행합니다.
     *
     * - 백그라운드 WebView 의 일시적 소켓 끊김(`Failed to fetch`)·렌더러 재시작·시간 초과는
     *   기기가 온라인일 때 같은 세션 1회 재시도 → WebView 재워밍 후 1회 복구 시도합니다.
     * - 기기가 실제 오프라인이면 즉시 [FetchFailureReason.NETWORK] 로 실패합니다.
     * - 인증 거부(401/403) 또는 오래된 세션의 429 인 경우에만 WebView 세션을 1회 새로 워밍해 재시도합니다.
     * - 방금 워밍한 세션에서도 429(TOO_MANY_REQUESTS)가 내려오면 실제 요청 제한으로 보고 즉시 실패시킵니다.
     */
    private suspend fun requestFinJson(
        method: String,
        pathAndQuery: String,
        jsonBody: String?
    ): JSONObject {
        var outcome = sessionBridge.fetchInBrowser(
            method = method,
            pathAndQuery = pathAndQuery,
            jsonBody = jsonBody,
            forceRewarm = false
        )

        if (outcome.isNetworkError && sessionBridge.hasActiveNetwork()) {
            // 1차: 일시적 HTTP/2 스트림 리셋·백그라운드 소켓 흔들림 복구 (같은 세션 유지)
            delay(TRANSIENT_NETWORK_RETRY_DELAY_MS)
            outcome = sessionBridge.fetchInBrowser(
                method = method,
                pathAndQuery = pathAndQuery,
                jsonBody = jsonBody,
                forceRewarm = false
            )
            // 2차: 여전히 실패하고 기기가 온라인이면 WebView 세션을 새로 워밍해 복구
            if (outcome.isNetworkError && sessionBridge.hasActiveNetwork()) {
                delay(REWARM_RETRY_DELAY_MS)
                outcome = sessionBridge.fetchInBrowser(
                    method = method,
                    pathAndQuery = pathAndQuery,
                    jsonBody = jsonBody,
                    forceRewarm = true
                )
            }
        }

        if (shouldRewarmAndRetry(outcome)) {
            delay(REWARM_RETRY_DELAY_MS)
            outcome = sessionBridge.fetchInBrowser(
                method = method,
                pathAndQuery = pathAndQuery,
                jsonBody = jsonBody,
                forceRewarm = true
            )
        }

        if (outcome.isNetworkError) {
            throw NaverFetchException(
                FetchFailureReason.NETWORK,
                outcome.errorMessage.ifBlank { "연결 실패" }
            )
        }

        if (outcome.statusCode !in 200..299) {
            val detailCode = extractFinDetailCode(outcome.body)
            val reason = when {
                outcome.statusCode == 401 || outcome.statusCode == 403 -> FetchFailureReason.AUTH
                outcome.statusCode == 404 -> FetchFailureReason.NOT_FOUND
                outcome.statusCode == 429 || detailCode.contains("TOO_MANY", ignoreCase = true) ->
                    FetchFailureReason.RATE_LIMITED
                detailCode.contains("NOT_FOUND", ignoreCase = true) ||
                    detailCode.contains("NO_DATA", ignoreCase = true) -> FetchFailureReason.NOT_FOUND
                else -> FetchFailureReason.INVALID_RESPONSE
            }
            val detail = if (detailCode.isNotBlank()) {
                "HTTP ${outcome.statusCode} · $detailCode"
            } else {
                "HTTP ${outcome.statusCode}"
            }
            throw NaverFetchException(reason, detail)
        }

        val json = try {
            JSONObject(outcome.body)
        } catch (e: JSONException) {
            throw NaverFetchException(FetchFailureReason.INVALID_RESPONSE, "JSON 아님", e)
        }

        NaverLandResponseParser.checkFinEnvelope(json)
        return json
    }

    private fun shouldRewarmAndRetry(outcome: NaverLandSessionBridge.FetchOutcome): Boolean {
        if (outcome.isNetworkError) return false
        if (outcome.statusCode == 401 || outcome.statusCode == 403) return true
        if (outcome.statusCode == 429 && !sessionBridge.isSessionFresh()) return true
        if (outcome.statusCode in 200..299 && outcome.body.length < 500) {
            val detailCode = extractFinDetailCode(outcome.body)
            if (detailCode.contains("UNAUTHORIZED", ignoreCase = true) ||
                detailCode.contains("FORBIDDEN", ignoreCase = true)
            ) {
                return true
            }
            if (detailCode.contains("TOO_MANY", ignoreCase = true) && !sessionBridge.isSessionFresh()) {
                return true
            }
        }
        return false
    }

    private fun extractFinDetailCode(body: String): String {
        if (body.isBlank() || !body.trimStart().startsWith("{")) return ""
        return try {
            val obj = JSONObject(body)
            if (obj.isNull("detailCode")) "" else obj.optString("detailCode", "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        private val SEOUL_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

        // fin.land article/list 는 1회 최대 30개 대표 묶음 제한
        private const val ARTICLE_PAGE_SIZE = 30
        private const val MAX_ARTICLE_PAGES = 100
        private const val OVERVIEW_STEP_DELAY_MS = 150L
        private const val ARTICLE_PAGE_DELAY_MS = 500L
        private const val REFERENCE_REQUEST_DELAY_MS = 250L
        private const val TRANSIENT_NETWORK_RETRY_DELAY_MS = 1_200L
        private const val REWARM_RETRY_DELAY_MS = 1_500L

        private const val REAL_PRICE_PAGE_SIZE = 100
        private const val REAL_PRICE_LOOKBACK_YEARS = 5L
        private const val MAX_REAL_PRICE_PAGES = 10
    }
}
