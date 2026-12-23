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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 네이버 부동산(new.land.naver.com) 데이터 수집 클라이언트.
 *
 * 원칙:
 * - 수집 실패는 [NaverFetchException] 으로 전달합니다. 대체·샘플 데이터로 메우지 않습니다.
 * - 단지 개요와 매물 목록은 "전부 받았을 때만" 성공입니다. 일부만 받은 결과는 반환하지 않습니다.
 * - 실거래가·공시가격은 부가 정보이므로 실패 시 null(기존 데이터 유지)로 돌려줍니다.
 */
class NaverLandRemoteDataSource(
    private val syncPreferences: SyncPreferences,
    private val sessionBridge: NaverLandSessionBridge,
    private val molitDataSource: MolitAptTradeRemoteDataSource = MolitAptTradeRemoteDataSource(syncPreferences)
) {

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val sessionRefreshMutex = Mutex()

    suspend fun searchComplexes(keyword: String): List<SearchComplexItem> = withContext(Dispatchers.IO) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val json = getJson(
            url = "$BASE_URL/api/search?keyword=$encoded",
            referer = "$BASE_URL/",
            complexNoForSession = null
        )
        NaverLandResponseParser.parseSearch(json)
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
        val referer = "$BASE_URL/complexes/$complexNo"

        val overview = fetchOverview(complexNo, referer)
        val articles = fetchAllArticles(complexNo, overview, referer)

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
                referer = referer,
                existingRealTransactions = existingRealTransactions,
                forceFullMolit = forceFullMolit
            )
        }
        val officialPrices = fetchReference("공시가격") { fetchOfficialPrices(complexNo, overview, referer) }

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
     * note 는 수집 범위에 대해 덧붙일 말(예: 일부 동만 수집)입니다.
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

    /** 부가 정보 수집: 실패하면 null 을 돌려 기존 저장 데이터를 유지하게 합니다. */
    private suspend fun <T> optional(block: suspend () -> T): T? {
        return try {
            block()
        } catch (_: NaverFetchException) {
            null
        }
    }

    private suspend fun fetchOverview(complexNo: String, referer: String): RemoteComplexOverview {
        val json = getJson(
            url = "$BASE_URL/api/complexes/overview/$complexNo?complexNo=$complexNo",
            referer = referer,
            complexNoForSession = complexNo
        )
        var overview = NaverLandResponseParser.parseOverview(complexNo, json)

        // 개요 응답에 주소·법정동코드(cortarNo)·지번(detailAddress) 중 하나라도 비어 있으면 상세 API에서 보강
        if (overview.cortarAddress.isBlank() || overview.cortarNo.isBlank() || overview.detailAddress.isBlank()) {
            val meta = optional {
                NaverLandResponseParser.parseComplexDetailMeta(
                    getJson(
                        url = "$BASE_URL/api/complexes/$complexNo?sameAddressGroup=false",
                        referer = referer,
                        complexNoForSession = complexNo
                    )
                )
            }
            if (meta != null) {
                overview = overview.copy(
                    cortarAddress = overview.cortarAddress.ifBlank { meta.cortarAddress },
                    cortarNo = overview.cortarNo.ifBlank { meta.cortarNo },
                    detailAddress = overview.detailAddress.ifBlank { meta.detailAddress },
                    roadAddress = overview.roadAddress.ifBlank { meta.roadAddress }
                )
            }
        }

        // 상세 API에도 cortarNo 가 없으면서 내장 법정동 사전으로도 풀리지 않는 신설·개편 행정구역은
        // 네이버 지역 트리(/api/regions/list)에서 실시간 10자리 법정동코드를 찾아 보강합니다.
        if (overview.cortarNo.isBlank() &&
            overview.cortarAddress.isNotBlank() &&
            com.naverland.tracker.util.KoreanLawdCodeResolver.resolve("", overview.cortarAddress) == null
        ) {
            val resolvedCode = optional { resolveCortarNoFromRegions(overview.cortarAddress, referer, complexNo) }
            if (!resolvedCode.isNullOrBlank()) {
                overview = overview.copy(cortarNo = resolvedCode)
            }
        }
        return overview
    }

    private suspend fun resolveCortarNoFromRegions(
        address: String,
        referer: String,
        complexNo: String
    ): String? {
        val tokens = address.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.size < 2) return null

        var currentCode = "0000000000"
        var lastMatched = ""
        for (token in tokens.take(4)) {
            if (token.any { it.isDigit() } && !token.endsWith("동") && !token.endsWith("가")) break
            val regions = NaverLandResponseParser.parseRegionList(
                getJson("$BASE_URL/api/regions/list?cortarNo=$currentCode", referer, complexNo)
            )
            val hit = regions.firstOrNull { reg ->
                reg.cortarName == token ||
                    (token.length >= 2 && reg.cortarName.startsWith(token.take(2)))
            } ?: break
            currentCode = hit.cortarNo
            lastMatched = hit.cortarNo
        }
        return lastMatched.takeIf { it.length >= 5 }
    }

    /**
     * 단지의 모든 매물을 수집합니다. 한 페이지라도 실패하면 전체를 실패로 처리합니다.
     * (일부만 저장하면 수집하지 못한 매물이 "삭제"로 기록되기 때문입니다.)
     */
    private suspend fun fetchAllArticles(
        complexNo: String,
        overview: RemoteComplexOverview,
        referer: String
    ): List<RemoteArticleItem> {
        val articles = mutableListOf<RemoteArticleItem>()
        val seenArticleNos = HashSet<String>()
        var page = 1
        var hasMore = true

        while (hasMore) {
            if (page > MAX_ARTICLE_PAGES) {
                throw NaverFetchException(
                    FetchFailureReason.TOO_MANY_ARTICLES,
                    "${articles.size}건 초과"
                )
            }
            // sameAddressGroup=false: 중개사별 개별 광고를 모두 받고, 세대 단위 묶음은 앱에서 처리
            val url = "$BASE_URL/api/articles/complex/$complexNo" +
                "?realEstateType=APT%3APRE%3AABYG%3AJGC&tradeType=" +
                "&tag=%3A%3A%3A%3A%3A%3A%3A%3A&rentPriceMin=0&rentPriceMax=900000000" +
                "&priceMin=0&priceMax=900000000&areaMin=0&areaMax=900000000" +
                "&oldBuildYears&recentlyBuildYears&minHouseHoldCount&maxHouseHoldCount" +
                "&showArticle=false&sameAddressGroup=false&minMaintenanceCost&maxMaintenanceCost" +
                "&priceType=RETAIL&directions=&page=$page&complexNo=$complexNo" +
                "&buildingNos=&areaNos=&type=list&order=rank"

            val parsed = NaverLandResponseParser.parseArticlePage(
                getJson(url, referer, complexNo),
                overview
            )
            parsed.articles.forEach { if (seenArticleNos.add(it.articleNo)) articles.add(it) }

            hasMore = parsed.hasMore && parsed.articles.isNotEmpty()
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
        val referer = "$BASE_URL/complexes/$complexNo"
        val overview = fetchOverview(complexNo, referer)
        val articles = fetchAllArticles(complexNo, overview, referer)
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
        val referer = "$BASE_URL/complexes/$complexNo"
        fetchRealTransactionsInternal(complexNo, pyeongs, tradeTypes, referer).items
    }

    private suspend fun fetchRealTransactions(
        complexNo: String,
        overview: RemoteComplexOverview,
        referer: String,
        existingRealTransactions: List<com.naverland.tracker.data.local.entity.RealTransactionEntity> = emptyList(),
        forceFullMolit: Boolean = false
    ): Fetched<RemoteRealTransactionItem> {
        val tradeTypes = listOf("A1" to "매매", "B1" to "전세", "B2" to "월세")
        val naverFetched = fetchRealTransactionsInternal(complexNo, overview.pyeongList, tradeTypes, referer)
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

        val todayYm = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Seoul"))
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
        tradeTypes: List<Pair<String, String>>,
        referer: String
    ): Fetched<RemoteRealTransactionItem> {
        val result = LinkedHashSet<RemoteRealTransactionItem>()
        var firstShape: String? = null

        for (pyeong in pyeongs) {
            for ((tradeCode, tradeName) in tradeTypes) {
                // 실거래 내역은 /prices/real 입니다. (/prices 는 시세 그래프용이라 실거래 목록이 없음)
                // 한 번에 일부 행만 내려오므로 addedRowCount 로 이어서 받습니다.
                var addedRowCount = 0
                var page = 0
                var hasMore: Boolean
                do {
                    val url = "$BASE_URL/api/complexes/$complexNo/prices/real" +
                        "?complexNo=$complexNo&tradeType=$tradeCode&year=5&priceChartChange=false" +
                        "&areaNo=${pyeong.areaNo}&addedRowCount=$addedRowCount&type=table"
                    val json = getJson(url, referer, complexNo)
                    if (firstShape == null) firstShape = JsonShape.describe(json)

                    val parsed = NaverLandResponseParser.parseRealTransactions(json, pyeong, tradeCode, tradeName)
                    result.addAll(parsed)

                    val nextAdded = json.optInt("addedRowCount", 0)
                    val total = json.optInt("totalRowCount", 0)
                    hasMore = parsed.isNotEmpty() && nextAdded > addedRowCount && nextAdded < total
                    addedRowCount = nextAdded
                    page++
                    delay(REFERENCE_REQUEST_DELAY_MS)
                } while (hasMore && page < MAX_REAL_PRICE_PAGES)
            }
        }
        return Fetched(result.toList(), firstShape ?: "평형 정보 없음")
    }

    private suspend fun fetchOfficialPrices(
        complexNo: String,
        overview: RemoteComplexOverview,
        referer: String
    ): Fetched<RemoteOfficialPriceItem> {
        val dongJson = getJson(
            url = "$BASE_URL/api/complexes/$complexNo/buildings/list",
            referer = referer,
            complexNoForSession = complexNo
        )
        val dongs = NaverLandResponseParser.parseDongList(dongJson)

        val result = mutableListOf<RemoteOfficialPriceItem>()
        var firstShape: String? = null
        var lastError: NaverFetchException? = null

        for (dong in dongs.take(MAX_OFFICIAL_PRICE_DONGS)) {
            try {
                val json = getJson(
                    url = "$BASE_URL/api/complexes/$complexNo/buildings/landprice?dongNo=${dong.dongNo}",
                    referer = referer,
                    complexNoForSession = complexNo
                )
                if (firstShape == null) firstShape = JsonShape.describe(json)
                result.addAll(NaverLandResponseParser.parseOfficialPrices(json, dong.dongName, overview))
            } catch (e: NaverFetchException) {
                // 특정 동(상가동 등)에 공시가격이 없어 나는 404 만 건너뜁니다.
                // 그 밖의 오류(네트워크·인증·요청 제한)는 수집 전체를 실패로 돌립니다. 여기서 멈추고
                // 그때까지 받은 동만 돌려주면, 일부 동만 든 결과가 기존의 온전한 데이터를 덮어쓰게 됩니다.
                if (e.reason != FetchFailureReason.NOT_FOUND) throw e
                lastError = e
            }
            delay(REFERENCE_REQUEST_DELAY_MS)
        }

        // 동호수별 공시가격이 비어 있으면 단지 상세(complexPyeongDetailList.landPriceMaxByPtp)에서 평형별 최고 공시가격을 보강합니다.
        if (result.isEmpty()) {
            val detailJson = optional {
                getJson(
                    url = "$BASE_URL/api/complexes/$complexNo?sameAddressGroup=false",
                    referer = referer,
                    complexNoForSession = complexNo
                )
            }
            if (detailJson != null) {
                result.addAll(NaverLandResponseParser.parseDetailOfficialPrices(detailJson, overview))
                if (firstShape == null) firstShape = "(단지 상세) " + JsonShape.describe(detailJson)
            }
        }

        if (result.isEmpty() && lastError != null && firstShape == null) {
            throw lastError
        }

        val shapeReport = when {
            dongs.isEmpty() -> "(동 목록) " + JsonShape.describe(dongJson)
            firstShape != null -> "(동별 공시가격) $firstShape"
            else -> "(동 목록) " + JsonShape.describe(dongJson)
        }
        // 동이 많은 단지는 요청 수를 줄이려고 앞쪽 동만 받습니다. 전부가 아님을 결과에 밝혀 둡니다.
        val note = if (dongs.size > MAX_OFFICIAL_PRICE_DONGS) {
            "${dongs.size}개 동 중 ${MAX_OFFICIAL_PRICE_DONGS}개 동"
        } else {
            ""
        }
        return Fetched(result, shapeReport, note)
    }

    // ---------------------------------------------------------------------------------------
    // HTTP
    // ---------------------------------------------------------------------------------------

    private sealed interface HttpOutcome {
        data class Ok(val body: String) : HttpOutcome
        data class Status(val code: Int) : HttpOutcome
        data class Io(val error: IOException) : HttpOutcome
    }

    /**
     * GET 후 JSON 으로 반환합니다.
     * - 인증 거부(401/403)이면 WebView 세션을 1회 갱신해 재시도합니다.
     * - 네이버는 토큰이 없거나 만료된 요청에도 429 를 돌려주므로(2026-11 실제 응답으로 확인),
     *   429 는 "토큰이 없거나 오래된 경우"에만 세션 갱신 후 1회 재시도합니다.
     *   방금 받은 토큰으로도 429 이면 실제 요청 제한으로 보고 즉시 실패시킵니다.
     * - 네트워크 오류는 재시도하지 않습니다(오프라인에서 요청마다 세션 갱신을 기다리지 않기 위함).
     */
    private suspend fun getJson(
        url: String,
        referer: String,
        complexNoForSession: String?
    ): JSONObject {
        var outcome = executeRawGet(
            url = url,
            referer = referer,
            bearerToken = syncPreferences.cachedBearerToken,
            cookieHeader = syncPreferences.cachedCookieHeader
        )

        val tokenAgeMs = System.currentTimeMillis() - syncPreferences.bearerTokenObtainedAt
        val staleTokenRateLimited = outcome is HttpOutcome.Status && outcome.code == 429 &&
            tokenAgeMs > FRESH_TOKEN_WINDOW_MS

        if (outcome.isAuthRejected() || staleTokenRateLimited) {
            val usedToken = syncPreferences.cachedBearerToken
            val refreshed = sessionRefreshMutex.withLock {
                // 다른 요청이 방금 갱신했다면 그 토큰을 그대로 사용
                if (syncPreferences.cachedBearerToken.isNotBlank() &&
                    syncPreferences.cachedBearerToken != usedToken
                ) {
                    NaverLandSessionBridge.SessionCredentials(
                        bearerToken = syncPreferences.cachedBearerToken,
                        cookieHeader = syncPreferences.cachedCookieHeader
                    )
                } else {
                    sessionBridge.refreshSessionCredentials(complexNoForSession)
                }
            } ?: throw NaverFetchException(FetchFailureReason.AUTH, "세션 갱신 실패")

            outcome = executeRawGet(
                url = url,
                referer = referer,
                bearerToken = refreshed.bearerToken,
                cookieHeader = refreshed.cookieHeader
            )
        }

        return when (outcome) {
            is HttpOutcome.Io -> throw NaverFetchException(
                FetchFailureReason.NETWORK, cause = outcome.error
            )
            is HttpOutcome.Status -> throw NaverFetchException(
                when (outcome.code) {
                    401, 403 -> FetchFailureReason.AUTH
                    404 -> FetchFailureReason.NOT_FOUND
                    429 -> FetchFailureReason.RATE_LIMITED
                    else -> FetchFailureReason.INVALID_RESPONSE
                },
                "HTTP ${outcome.code}"
            )
            is HttpOutcome.Ok -> {
                if (outcome.isAuthRejected()) throw NaverFetchException(FetchFailureReason.AUTH)
                try {
                    JSONObject(outcome.body)
                } catch (e: JSONException) {
                    throw NaverFetchException(FetchFailureReason.INVALID_RESPONSE, "JSON 아님", e)
                }
            }
        }
    }

    private fun HttpOutcome.isAuthRejected(): Boolean = when (this) {
        is HttpOutcome.Status -> code == 401 || code == 403
        // 200 으로 내려오는 짧은 인증 오류 본문 (매물 설명 등 긴 본문의 우연한 일치는 제외)
        is HttpOutcome.Ok -> body.length < 300 && body.contains("unauthorized", ignoreCase = true)
        is HttpOutcome.Io -> false
    }

    private fun executeRawGet(
        url: String,
        referer: String,
        bearerToken: String,
        cookieHeader: String
    ): HttpOutcome {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", NaverLandSessionBridge.DEFAULT_USER_AGENT)
            .header("Referer", referer)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")

        if (bearerToken.isNotBlank()) builder.header("authorization", bearerToken)
        if (cookieHeader.isNotBlank()) builder.header("Cookie", cookieHeader)

        return try {
            okHttpClient.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    HttpOutcome.Status(response.code)
                } else {
                    HttpOutcome.Ok(response.body?.string().orEmpty())
                }
            }
        } catch (e: IOException) {
            HttpOutcome.Io(e)
        }
    }

    companion object {
        private const val BASE_URL = "https://new.land.naver.com"
        // 이 시간 안에 발급받은 토큰으로 429 를 받으면 토큰 문제가 아니라 실제 요청 제한으로 판단
        private const val FRESH_TOKEN_WINDOW_MS = 5L * 60 * 1000

        // 페이지당 약 20건 → 최대 약 2,000건. 넘으면 "일부만 수집"으로 저장하지 않고 실패 처리합니다.
        private const val MAX_ARTICLE_PAGES = 100
        private const val ARTICLE_PAGE_DELAY_MS = 250L
        private const val REFERENCE_REQUEST_DELAY_MS = 150L
        private const val MAX_OFFICIAL_PRICE_DONGS = 40
        private const val MAX_REAL_PRICE_PAGES = 6
    }
}
