package com.naverland.tracker.data.remote

import com.naverland.tracker.data.local.SyncPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/**
 * 공공데이터포털 국토교통부 「아파트 매매 실거래가 상세 자료」 Open API 클라이언트.
 *
 * 엔드포인트:
 * `https://apis.data.go.kr/1613000/RTMSDataSvcAptTradeDev/getRTMSDataSvcAptTradeDev`
 */
class MolitAptTradeRemoteDataSource(
    private val syncPreferences: SyncPreferences
) {

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun hasApiKey(): Boolean = syncPreferences.molitApiKey.isNotBlank()

    /**
     * 지정한 시군구 코드([lawdCd], 5자리)와 계약연월 목록([yearMonths])의 아파트 매매 실거래 상세 자료를 가져옵니다.
     * 한 달에 거래가 1,000건을 넘는 대도시 구도 페이지네이션으로 누락 없이 수집합니다.
     */
    suspend fun fetchTradesForMonths(
        lawdCd: String,
        yearMonths: Collection<YearMonth>
    ): Map<YearMonth, List<MolitAptTradeParser.MolitTradeItem>> = withContext(Dispatchers.IO) {
        val encodedKey = MolitAptTradeParser.encodeServiceKey(syncPreferences.molitApiKey)
        if (encodedKey.isEmpty()) return@withContext emptyMap()
        if (lawdCd.length != 5 || yearMonths.isEmpty()) return@withContext emptyMap()

        val sortedMonths = yearMonths.distinct().sortedDescending()
        val result = LinkedHashMap<YearMonth, List<MolitAptTradeParser.MolitTradeItem>>()

        for ((index, ym) in sortedMonths.withIndex()) {
            val dealYmd = String.format("%04d%02d", ym.year, ym.monthValue)
            result[ym] = fetchSingleMonth(encodedKey, lawdCd, dealYmd)
            if (index < sortedMonths.lastIndex) {
                delay(REQUEST_DELAY_MS)
            }
        }
        result
    }

    private suspend fun fetchSingleMonth(
        encodedServiceKey: String,
        lawdCd: String,
        dealYmd: String
    ): List<MolitAptTradeParser.MolitTradeItem> {
        val allItems = mutableListOf<MolitAptTradeParser.MolitTradeItem>()
        var pageNo = 1

        while (pageNo <= MAX_PAGES_PER_MONTH) {
            val url = "$ENDPOINT?serviceKey=$encodedServiceKey" +
                "&LAWD_CD=$lawdCd&DEAL_YMD=$dealYmd&pageNo=$pageNo&numOfRows=$ROWS_PER_PAGE"

            val request = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/xml, text/xml, application/json, */*")
                .build()

            val bodyText = try {
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val hint = if (response.code == 403) {
                            "국토부 API HTTP 403 (상세 자료 API 활용신청·승인 확인)"
                        } else {
                            "국토부 API HTTP ${response.code}"
                        }
                        throw MolitAptTradeParser.MolitApiException(
                            "HTTP_${response.code}",
                            hint
                        )
                    }
                    response.body?.string().orEmpty()
                }
            } catch (e: IOException) {
                throw MolitAptTradeParser.MolitApiException(
                    "NETWORK",
                    "국토부 API 네트워크 오류: ${e.message ?: "연결 실패"}"
                )
            }

            val parsed = MolitAptTradeParser.parseResponse(bodyText)
            allItems.addAll(parsed.items)

            val fetchedSoFar = (pageNo - 1) * ROWS_PER_PAGE + parsed.items.size
            if (parsed.items.isEmpty() || fetchedSoFar >= parsed.totalCount) {
                break
            }
            pageNo++
            delay(REQUEST_DELAY_MS)
        }
        return allItems
    }

    companion object {
        private const val ENDPOINT =
            "https://apis.data.go.kr/1613000/RTMSDataSvcAptTradeDev/getRTMSDataSvcAptTradeDev"
        private const val ROWS_PER_PAGE = 1000
        private const val MAX_PAGES_PER_MONTH = 5
        private const val REQUEST_DELAY_MS = 100L
    }
}
