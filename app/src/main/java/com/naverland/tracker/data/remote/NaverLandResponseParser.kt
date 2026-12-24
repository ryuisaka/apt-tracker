package com.naverland.tracker.data.remote

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.RemoteOfficialPriceItem
import com.naverland.tracker.data.remote.dto.RemoteRealTransactionItem
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import com.naverland.tracker.util.PriceParser
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 네이버페이 부동산(fin.land.naver.com/front-api/v1) 및 구 응답 JSON → DTO 변환 순수 함수 모음.
 * 네트워크와 분리되어 있어 실제 응답 픽스처로 단위 테스트할 수 있습니다.
 * 필수 구조가 없으면 빈 값으로 넘기지 않고 [NaverFetchException] 을 던집니다.
 */
object NaverLandResponseParser {

    data class ArticlePage(
        val articles: List<RemoteArticleItem>,
        val hasMore: Boolean
    )

    data class FinArticlePage(
        val articles: List<RemoteArticleItem>,
        val hasNextPage: Boolean,
        val seed: String,
        val lastInfo: JSONArray?,
        val totalCount: Int
    )

    data class FinRealPricePage(
        val items: List<RemoteRealTransactionItem>,
        val hasNextPage: Boolean
    )

    data class DongRef(val dongNo: String, val dongName: String)

    data class RegionRef(val cortarNo: String, val cortarName: String)

    data class ComplexDetailMeta(
        val cortarAddress: String,
        val cortarNo: String,
        val detailAddress: String,
        val roadAddress: String
    )

    fun parseSearch(json: JSONObject): List<SearchComplexItem> {
        val arr = json.optJSONArray("complexes") ?: return emptyList()
        val results = mutableListOf<SearchComplexItem>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val complexNo = item.str("complexNo").takeIf { it.isNotBlank() } ?: continue
            if (results.any { it.complexNo == complexNo }) continue
            results.add(
                SearchComplexItem(
                    complexNo = complexNo,
                    complexName = item.str("complexName", "단지 $complexNo"),
                    cortarAddress = item.str("cortarAddress", ""),
                    realEstateTypeName = item.str("realEstateTypeName", "아파트"),
                    totalHouseholdCount = item.optInt("totalHouseholdCount", 0),
                    totalDongCount = item.optInt("totalDongCount", 0),
                    useApproveYmd = item.str("useApproveYmd", ""),
                    dealCount = item.optInt("dealCount", 0),
                    leaseCount = item.optInt("leaseCount", 0),
                    rentCount = item.optInt("rentCount", 0)
                )
            )
        }
        return results
    }

    fun parseOverview(complexNo: String, json: JSONObject): RemoteComplexOverview {
        val complexName = json.str("complexName")
        if (json.has("error") || complexName.isBlank()) {
            throw NaverFetchException(FetchFailureReason.NOT_FOUND, "단지번호 $complexNo")
        }

        val pyeongs = mutableListOf<ComplexPyeongInfo>()
        val pyeongArr = json.optJSONArray("pyeongs")
        if (pyeongArr != null) {
            for (i in 0 until pyeongArr.length()) {
                val pObj = pyeongArr.optJSONObject(i) ?: continue
                val pyeongName = pObj.str("pyeongName", "")
                val supplyArea = pObj.optDouble("supplyAreaDouble", pObj.optDouble("supplyArea", 0.0))
                val exclusiveArea = pObj.optDouble("exclusiveArea", supplyArea * 0.75)
                pyeongs.add(
                    ComplexPyeongInfo(
                        areaNo = pObj.str("pyeongNo", "${i + 1}"),
                        areaName = if (pyeongName.isNotBlank()) "${pyeongName}㎡" else "${exclusiveArea.roundToInt()}㎡",
                        supplyAreaDouble = supplyArea,
                        exclusiveAreaDouble = exclusiveArea,
                        pyeongText = "${(supplyArea / 3.3058).roundToInt()}평"
                    )
                )
            }
        }

        return RemoteComplexOverview(
            complexNo = complexNo,
            complexName = complexName,
            cortarAddress = json.str("cortarAddress", ""),
            cortarNo = json.str("cortarNo", "").trim(),
            detailAddress = json.str("detailAddress", "").trim(),
            roadAddress = json.str("roadAddress", "").trim(),
            realEstateTypeName = json.str("realEstateTypeName", "아파트"),
            totalHouseholdCount = json.optInt("totalHouseHoldCount", json.optInt("totalHouseholdCount", 0)),
            totalDongCount = json.optInt("totalDongCount", 0),
            useApproveYmd = json.str("useApproveYmd", ""),
            minSupplyArea = json.optDouble("minArea", 0.0),
            maxSupplyArea = json.optDouble("maxArea", 0.0),
            pyeongList = pyeongs
        )
    }

    /** /api/complexes/{no} 응답에서 주소·법정동코드(cortarNo)·지번·도로명주소를 꺼냅니다. */
    fun parseComplexDetailMeta(json: JSONObject): ComplexDetailMeta {
        val detail = json.optJSONObject("complexDetail") ?: return ComplexDetailMeta("", "", "", "")
        val roadPrefix = detail.str("roadAddressPrefix").trim()
        val roadPart = detail.str("roadAddress").trim()
        val combinedRoad = when {
            roadPrefix.isNotEmpty() && roadPart.isNotEmpty() && !roadPart.startsWith(roadPrefix) ->
                "$roadPrefix $roadPart"
            roadPart.isNotEmpty() -> roadPart
            else -> roadPrefix
        }
        val address = detail.str("address")
            .ifBlank { detail.str("cortarAddress") }
            .ifBlank { combinedRoad }
        return ComplexDetailMeta(
            cortarAddress = address.trim(),
            cortarNo = detail.str("cortarNo").trim(),
            detailAddress = detail.str("detailAddress").ifBlank { detail.str("jibun") }.trim(),
            roadAddress = combinedRoad
        )
    }

    /** /api/complexes/{no} 응답에서 주소를 꺼냅니다. 없으면 빈 문자열. */
    fun parseDetailAddress(json: JSONObject): String =
        parseComplexDetailMeta(json).cortarAddress

    fun parseRegionList(json: JSONObject): List<RegionRef> {
        val arr = json.optJSONArray("regionList") ?: return emptyList()
        val result = mutableListOf<RegionRef>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val no = obj.str("cortarNo").trim()
            val name = obj.str("cortarName").trim()
            if (no.isNotBlank() && name.isNotBlank()) {
                result.add(RegionRef(cortarNo = no, cortarName = name))
            }
        }
        return result
    }

    fun parseArticlePage(json: JSONObject, overview: RemoteComplexOverview): ArticlePage {
        val listArr = json.optJSONArray("articleList")
            ?: throw NaverFetchException(FetchFailureReason.INVALID_RESPONSE, "매물 목록 없음")

        val articles = mutableListOf<RemoteArticleItem>()
        for (i in 0 until listArr.length()) {
            val obj = listArr.optJSONObject(i) ?: continue
            val articleNo = obj.str("articleNo")
            if (articleNo.isBlank()) continue

            val tradeTypeCode = obj.str("tradeTypeCode", "A1")
            val tradeTypeName = obj.str(
                "tradeTypeName",
                when (tradeTypeCode) {
                    "A1" -> "매매"
                    "B1" -> "전세"
                    else -> "월세"
                }
            )
            val areaNameRaw = obj.str("areaName", "")
            val supplyArea = obj.optDouble("area1", 0.0)
            val exclusiveArea = obj.optDouble("area2", 0.0)

            val matchedPyeong = overview.pyeongList.find {
                it.areaName.removeSuffix("㎡") == areaNameRaw.removeSuffix("㎡")
            } ?: overview.pyeongList.minByOrNull { abs(it.supplyAreaDouble - supplyArea) }

            val dealOrWarrantPrc = obj.str("dealOrWarrantPrc", "")
            val rentPrc = obj.str("rentPrc", "")

            val tags = mutableListOf<String>()
            val tagArr = obj.optJSONArray("tagList")
            if (tagArr != null) {
                for (t in 0 until tagArr.length()) {
                    if (tagArr.isNull(t)) continue
                    val tag = tagArr.optString(t)
                    if (tag.isNotBlank()) tags.add(tag)
                }
            }

            articles.add(
                RemoteArticleItem(
                    articleNo = articleNo,
                    articleName = obj.str("articleName", overview.complexName),
                    tradeTypeCode = tradeTypeCode,
                    tradeTypeName = tradeTypeName,
                    areaNo = matchedPyeong?.areaNo ?: areaNameRaw.ifBlank { "1" },
                    areaName = matchedPyeong?.areaName
                        ?: if (areaNameRaw.isNotBlank()) "${areaNameRaw.removeSuffix("㎡")}㎡" else "${exclusiveArea.roundToInt()}㎡",
                    supplyArea = supplyArea,
                    exclusiveArea = exclusiveArea,
                    buildingName = obj.str("buildingName", ""),
                    floorInfo = obj.str("floorInfo", ""),
                    direction = obj.str("direction", ""),
                    dealOrWarrantPrc = dealOrWarrantPrc,
                    priceManwon = PriceParser.parseToManwon(dealOrWarrantPrc),
                    rentPrc = rentPrc,
                    rentPriceManwon = PriceParser.parseToManwon(rentPrc),
                    articleConfirmYmd = obj.str("articleConfirmYmd", ""),
                    articleFeatureDesc = obj.str("articleFeatureDesc", ""),
                    tagList = tags,
                    realtorName = obj.str("realtorName", ""),
                    sameAddrCnt = obj.optInt("sameAddrCnt", 1),
                    sameAddrMaxPrc = obj.str("sameAddrMaxPrc", dealOrWarrantPrc),
                    sameAddrMinPrc = obj.str("sameAddrMinPrc", dealOrWarrantPrc)
                )
            )
        }

        return ArticlePage(articles = articles, hasMore = json.optBoolean("isMoreData", false))
    }

    fun parseRealTransactions(
        json: JSONObject,
        pyeong: ComplexPyeongInfo,
        tradeTypeCode: String,
        tradeTypeName: String
    ): List<RemoteRealTransactionItem> {
        val monthArr = json.optJSONArray("realPriceOnMonthList") ?: return emptyList()
        val result = mutableListOf<RemoteRealTransactionItem>()

        for (m in 0 until monthArr.length()) {
            val priceArr = monthArr.optJSONObject(m)?.optJSONArray("realPriceList") ?: continue
            for (p in 0 until priceArr.length()) {
                val pObj = priceArr.optJSONObject(p) ?: continue
                // 날짜가 없는 항목은 임의 값으로 채우지 않고 버립니다.
                val tradeYear = pObj.optInt("tradeYear", 0)
                val tradeMonth = pObj.optInt("tradeMonth", 0)
                val tradeDate = pObj.optInt("tradeDate", 0)
                if (tradeYear <= 0 || tradeMonth <= 0 || tradeDate <= 0) continue

                val deleted = pObj.str("deleteYn", "N")
                val cdealType = pObj.str("cdealType", "")
                val cancelDate = MolitAptTradeParser.normalizeMolitDate(
                    pObj.str("cdealDay")
                        .ifBlank { pObj.str("cancelDealDay") }
                        .ifBlank { pObj.str("deleteYmd") }
                )
                val isCancelled = deleted.equals("Y", ignoreCase = true) ||
                    deleted.equals("true", ignoreCase = true) ||
                    cdealType.equals("O", ignoreCase = true) ||
                    cancelDate.isNotBlank()

                // 표시용 금액: 매매·전세는 "7억 5,000", 월세는 "보증금/월세"("5억/100") 형태로 함께 내려옵니다.
                val formattedPriceRaw = pObj.str("formattedPrice")

                // 매매가는 dealPrice 에 오지만 전·월세 보증금은 그 항목이 0 이거나 비어 있습니다
                // (실제 응답으로 저장된 전·월세 거래의 금액이 모두 0 이던 원인).
                // 숫자 항목에서 읽지 못하면 표시용 금액의 보증금 부분으로 채웁니다.
                val dealPriceManwon = firstPositive(
                    PriceParser.parseToManwon(pObj.str("dealPrice")),
                    PriceParser.parseToManwon(pObj.str("leasePrice")),
                    PriceParser.parseToManwon(formattedPriceRaw.substringBefore("/"))
                )
                val monthlyRentManwon = firstPositive(
                    PriceParser.parseToManwon(pObj.str("rentPrice")),
                    PriceParser.parseToManwon(formattedPriceRaw.substringAfter("/", ""))
                )
                if (dealPriceManwon <= 0L && monthlyRentManwon <= 0L) continue

                val floor = pObj.str("floor", "")
                val dongRaw = pObj.str("buildingName")
                    .ifBlank { pObj.str("aptDong") }
                    .ifBlank { pObj.str("dongName") }
                val rgstDate = MolitAptTradeParser.normalizeMolitDate(
                    pObj.str("rgstDate")
                        .ifBlank { pObj.str("registrationDate") }
                        .ifBlank { pObj.str("rgstYmd") }
                )
                val dealDetail = pObj.str("dealingGbn")
                    .ifBlank { pObj.str("dealTypeName") }
                    .trim()
                    .takeIf { it.isNotEmpty() && it !in TRADE_TYPE_CODES }
                    .orEmpty()

                result.add(
                    RemoteRealTransactionItem(
                        tradeTypeCode = tradeTypeCode,
                        tradeTypeName = tradeTypeName,
                        areaNo = pyeong.areaNo,
                        areaName = pyeong.areaName,
                        exclusiveArea = pyeong.exclusiveAreaDouble,
                        buildingName = MolitAptTradeParser.normalizeDongName(dongRaw),
                        tradeYear = tradeYear,
                        tradeMonth = tradeMonth,
                        tradeDate = tradeDate,
                        dealPriceManwon = dealPriceManwon,
                        monthlyRentManwon = monthlyRentManwon,
                        formattedPrice = formattedPriceRaw
                            .ifBlank { PriceParser.formatManwon(dealPriceManwon) },
                        floor = if (floor.isNotBlank()) "${floor.removeSuffix("층")}층" else "",
                        // 응답의 tradeType 은 거래유형 코드(A1 등)라 화면 표시에 쓰지 않습니다.
                        tradeTypeDetail = dealDetail,
                        registrationDate = rgstDate,
                        isCancelled = isCancelled,
                        cancelDate = cancelDate,
                        buyerType = pObj.str("buyerGbn", "").trim(),
                        sellerType = pObj.str("slerGbn", "").trim()
                    )
                )
            }
        }
        return result
    }

    private val TRADE_TYPE_CODES = setOf("A1", "B1", "B2", "B3")

    fun parseDongList(json: JSONObject): List<DongRef> {
        val arr = json.optJSONArray("buildingList")
            ?: json.optJSONArray("dongList")
            ?: return emptyList()
        val result = mutableListOf<DongRef>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val dongNo = obj.str("dongNo").trim()
            if (dongNo.isBlank() || dongNo == "-1") continue
            val rawName = obj.str("bildName")
                .ifBlank { obj.str("buildName") }
                .ifBlank { obj.str("dongName") }
                .trim()
            val dongName = when {
                rawName.isBlank() -> "${dongNo}동"
                rawName.endsWith("동") -> rawName
                else -> "${rawName}동"
            }
            result.add(DongRef(dongNo = dongNo, dongName = dongName))
        }
        return result.sortedWith(compareBy({ extractPrimaryNumber(it.dongName) }, { extractSecondaryNumber(it.dongName) }, { it.dongName }))
    }

    fun parseOfficialPrices(
        json: JSONObject,
        dongName: String,
        overview: RemoteComplexOverview
    ): List<RemoteOfficialPriceItem> {
        val landPriceTotal = json.optJSONObject("landPriceTotal") ?: json
        val floorsArr = landPriceTotal.optJSONArray("landPriceFloors")
        if (floorsArr != null) {
            val defaultYear = landPriceTotal.optInt("stdrYear", landPriceTotal.optInt("stdYear", 0))
            val rawItems = mutableListOf<RemoteOfficialPriceItem>()

            for (f in 0 until floorsArr.length()) {
                val floorObj = floorsArr.optJSONObject(f) ?: continue
                val pricesArr = floorObj.optJSONArray("landPrices") ?: continue
                for (i in 0 until pricesArr.length()) {
                    val item = pricesArr.optJSONObject(i) ?: continue
                    val hoRaw = item.str("hoNm")
                        .ifBlank { item.str("hoName") }
                        .trim()
                    if (hoRaw.isBlank()) continue

                    val priceManwon = parseOfficialPriceToManwon(
                        item.str("price").ifBlank { item.str("pubPrice") }
                    )
                    val baseYear = item.optInt("stdYear", item.optInt("stdrYear", defaultYear))
                    if (priceManwon <= 0L || baseYear <= 0) continue

                    val prevPriceManwon = parseOfficialPriceToManwon(item.str("prevPrice"))
                    val yoyRate = if (prevPriceManwon > 0L) {
                        kotlin.math.round(((priceManwon - prevPriceManwon).toDouble() / prevPriceManwon.toDouble()) * 1000.0) / 10.0
                    } else {
                        0.0
                    }

                    val pyeongNoRaw = item.str("pyeongNo").ifBlank { item.str("areaNo") }.trim()
                    val pyeongNameRaw = item.str("pyeongName").ifBlank { item.str("areaName") }.trim()
                    val totalAreaRaw = item.str("totalArea").trim()
                    val pyeong = (if (pyeongNoRaw.isNotBlank()) overview.pyeongList.find { it.areaNo == pyeongNoRaw } else null)
                        ?: (if (pyeongNameRaw.isNotBlank()) matchPyeongForArea(pyeongNameRaw, overview) else null)
                        ?: matchPyeongForArea(totalAreaRaw, overview)
                    val fallbackAreaText = pyeongNameRaw.ifBlank { totalAreaRaw }
                    val areaLabel = pyeong?.areaName
                        ?: if (fallbackAreaText.isNotBlank()) "${fallbackAreaText.removeSuffix("㎡")}㎡" else ""
                    val hoName = if (hoRaw.endsWith("호")) hoRaw else "${hoRaw}호"

                    rawItems.add(
                        RemoteOfficialPriceItem(
                            baseYear = baseYear,
                            areaNo = pyeong?.areaNo ?: pyeongNoRaw,
                            areaName = areaLabel,
                            exclusiveArea = pyeong?.exclusiveAreaDouble
                                ?: (totalAreaRaw.removeSuffix("㎡").toDoubleOrNull() ?: 0.0),
                            dongName = dongName,
                            hoName = hoName,
                            officialPriceManwon = priceManwon,
                            minOfficialPriceManwon = priceManwon,
                            maxOfficialPriceManwon = priceManwon,
                            formattedPrice = PriceParser.formatManwon(priceManwon),
                            yoyChangeRate = yoyRate
                        )
                    )
                }
            }

            if (rawItems.isEmpty()) return emptyList()

            // 같은 동·연도·평형의 최저~최고 공시가격 범위를 계산해 채웁니다.
            val boundsByGroup = rawItems.groupBy { "${it.baseYear}|${it.areaNo.ifBlank { it.areaName }}" }
                .mapValues { (_, group) ->
                    val minP = group.minOf { it.officialPriceManwon }
                    val maxP = group.maxOf { it.officialPriceManwon }
                    minP to maxP
                }

            return rawItems.map { item ->
                val bounds = boundsByGroup["${item.baseYear}|${item.areaNo.ifBlank { item.areaName }}"]
                if (bounds != null) {
                    item.copy(
                        minOfficialPriceManwon = bounds.first,
                        maxOfficialPriceManwon = bounds.second
                    )
                } else {
                    item
                }
            }.sortedWith(officialPriceItemComparator)
        }

        val arr = json.optJSONArray("pubPriceList") ?: return emptyList()
        val result = mutableListOf<RemoteOfficialPriceItem>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val priceManwon = parseOfficialPriceToManwon(item.str("pubPrice"))
            val baseYear = item.optInt("baseYear", 0)
            if (priceManwon <= 0L || baseYear <= 0) continue

            val pyeongNoRaw = item.str("pyeongNo").ifBlank { item.str("areaNo") }.trim()
            val pyeongName = item.str("pyeongName", "").trim()
            val pyeong = (if (pyeongNoRaw.isNotBlank()) overview.pyeongList.find { it.areaNo == pyeongNoRaw } else null)
                ?: matchPyeongForArea(pyeongName, overview)
            result.add(
                RemoteOfficialPriceItem(
                    baseYear = baseYear,
                    areaNo = pyeong?.areaNo ?: pyeongNoRaw,
                    areaName = pyeong?.areaName
                        ?: if (pyeongName.isNotBlank()) "${pyeongName.removeSuffix("㎡")}㎡" else "",
                    exclusiveArea = pyeong?.exclusiveAreaDouble ?: 0.0,
                    dongName = dongName,
                    hoName = item.str("hoName", ""),
                    officialPriceManwon = priceManwon,
                    minOfficialPriceManwon = priceManwon,
                    maxOfficialPriceManwon = priceManwon,
                    formattedPrice = PriceParser.formatManwon(priceManwon),
                    yoyChangeRate = 0.0
                )
            )
        }
        return result.sortedWith(officialPriceItemComparator)
    }

    private val numberGroupRegex = Regex("\\d+")

    fun extractPrimaryNumber(text: String): Int =
        numberGroupRegex.find(text)?.value?.toIntOrNull() ?: Int.MAX_VALUE

    fun extractSecondaryNumber(text: String): Int =
        numberGroupRegex.findAll(text).drop(1).firstOrNull()?.value?.toIntOrNull() ?: 0

    private val officialPriceItemComparator = compareByDescending<RemoteOfficialPriceItem> { it.baseYear }
        .thenBy { extractPrimaryNumber(it.dongName) }
        .thenBy { extractSecondaryNumber(it.dongName) }
        .thenBy { it.dongName }
        .thenBy { extractPrimaryNumber(it.hoName) }
        .thenBy { extractSecondaryNumber(it.hoName) }
        .thenBy { it.hoName }

    /**
     * /api/complexes/{no}?sameAddressGroup=false 의 complexPyeongDetailList 내 landPriceMaxByPtp 에서
     * 평형별 최고 공시가격을 추출합니다 (동별 호수 공시가격이 제공되지 않는 단지용 보조 경로).
     */
    fun parseDetailOfficialPrices(
        json: JSONObject,
        overview: RemoteComplexOverview
    ): List<RemoteOfficialPriceItem> {
        val arr = json.optJSONArray("complexPyeongDetailList") ?: return emptyList()
        val result = mutableListOf<RemoteOfficialPriceItem>()
        for (i in 0 until arr.length()) {
            val pyeongObj = arr.optJSONObject(i) ?: continue
            val maxByPtp = pyeongObj.optJSONObject("landPriceMaxByPtp") ?: continue
            val priceManwon = parseOfficialPriceToManwon(maxByPtp.str("maxPrice"))
            val stdYmd = maxByPtp.str("stdYmd", "").trim()
            val baseYear = stdYmd.take(4).toIntOrNull()
                ?: maxByPtp.optInt("stdYear", maxByPtp.optInt("stdrYear", 0))
            if (priceManwon <= 0L || baseYear <= 0) continue

            val pyeongNo = pyeongObj.str("pyeongNo", "").trim()
            val pyeongNameRaw = pyeongObj.str("pyeongName", "").trim()
            val pyeong = overview.pyeongList.find { it.areaNo == pyeongNo }
                ?: matchPyeongForArea(pyeongNameRaw, overview)

            val areaName = pyeong?.areaName
                ?: if (pyeongNameRaw.isNotBlank()) "${pyeongNameRaw.removeSuffix("㎡")}㎡" else ""
            val exclusiveArea = pyeong?.exclusiveAreaDouble
                ?: pyeongObj.optDouble("exclusiveArea", 0.0)

            result.add(
                RemoteOfficialPriceItem(
                    baseYear = baseYear,
                    areaNo = pyeong?.areaNo ?: pyeongNo,
                    areaName = areaName,
                    exclusiveArea = exclusiveArea,
                    dongName = "단지 전체",
                    hoName = "최고가 기준",
                    officialPriceManwon = priceManwon,
                    minOfficialPriceManwon = priceManwon,
                    maxOfficialPriceManwon = priceManwon,
                    formattedPrice = PriceParser.formatManwon(priceManwon),
                    yoyChangeRate = 0.0
                )
            )
        }
        return result
    }

    /**
     * 네이버 공시가격 API(/buildings/landprice, landPriceMaxByPtp)는 원(Won) 단위 정수로 내려오므로
     * 만원 단위로 변환합니다. 한글 금액 표기("5억 2,000" 등)나 만원 단위 숫자도 함께 처리합니다.
     */
    private fun parseOfficialPriceToManwon(raw: String): Long {
        val cleaned = raw.trim().replace(",", "")
        if (cleaned.isEmpty()) return 0L
        val numeric = cleaned.toLongOrNull()
        if (numeric != null) {
            return when {
                numeric <= 0L -> 0L
                numeric >= 1_000_000L -> (numeric + 5_000L) / 10_000L
                else -> numeric
            }
        }
        return PriceParser.parseToManwon(raw)
    }

    /**
     * 문자열 값을 읽습니다. 키가 없거나 값이 JSON null 이면 [fallback] 을 돌려줍니다.
     *
     * JSONObject.optString 을 직접 쓰지 마세요. Android 내장 org.json 은 값이 JSON null 일 때
     * 빈 문자열이 아니라 "null" 이라는 글자를 돌려주기 때문에, `isBlank()`·`ifBlank { }` 로 만든
     * "값이 없으면 다른 항목 사용" 분기가 기기에서는 동작하지 않습니다.
     * (단위 테스트에 쓰는 org.json 구현은 빈 문자열을 돌려주어 테스트로는 드러나지 않습니다.)
     */
    private fun JSONObject.str(key: String, fallback: String = ""): String =
        if (isNull(key)) fallback else optString(key, fallback)

    /** 0 보다 큰 첫 값. 모두 0 이하면 0. */
    private fun firstPositive(vararg values: Long): Long = values.firstOrNull { it > 0L } ?: 0L

    private fun matchPyeongForArea(
        rawArea: String,
        overview: RemoteComplexOverview
    ): ComplexPyeongInfo? {
        val cleaned = rawArea.trim().removeSuffix("㎡").trim()
        if (cleaned.isEmpty() || overview.pyeongList.isEmpty()) return null

        overview.pyeongList.find {
            it.areaName.removeSuffix("㎡").equals(cleaned, ignoreCase = true)
        }?.let { return it }

        val areaVal = cleaned.toDoubleOrNull()
        if (areaVal != null && areaVal > 0.0) {
            overview.pyeongList.minByOrNull { abs(it.supplyAreaDouble - areaVal) }
                ?.takeIf { abs(it.supplyAreaDouble - areaVal) < 2.0 }
                ?.let { return it }

            overview.pyeongList.minByOrNull { abs(it.exclusiveAreaDouble - areaVal) }
                ?.takeIf { abs(it.exclusiveAreaDouble - areaVal) < 2.0 }
                ?.let { return it }
        }

        val numericPrefix = cleaned.takeWhile { it.isDigit() || it == '.' }
        if (numericPrefix.isNotEmpty()) {
            overview.pyeongList.find {
                it.areaName.removeSuffix("㎡").takeWhile { c -> c.isDigit() || c == '.' } == numericPrefix
            }?.let { return it }
        }

        return null
    }

    // ---------------------------------------------------------------------------------------
    // 네이버페이 부동산(fin.land.naver.com/front-api/v1) 응답 파서
    // ---------------------------------------------------------------------------------------

    /**
     * fin.land front-api 공통 응답 봉투(`isSuccess`, `detailCode`, `message`)를 검증합니다.
     * 실패 응답이면 [detailCode] 에 따라 적절한 [FetchFailureReason] 으로 [NaverFetchException] 을 던집니다.
     */
    fun checkFinEnvelope(json: JSONObject) {
        if (!json.has("isSuccess") || json.optBoolean("isSuccess", true)) return
        val detailCode = json.str("detailCode").trim()
        val message = json.str("message").trim()
        val upper = detailCode.uppercase(Locale.ROOT)
        val reason = when {
            upper.contains("TOO_MANY") || upper.contains("LIMIT") -> FetchFailureReason.RATE_LIMITED
            upper.contains("NOT_FOUND") || upper.contains("NO_DATA") || upper.contains("EMPTY_COMPLEX") ->
                FetchFailureReason.NOT_FOUND
            upper.contains("UNAUTHORIZED") || upper.contains("FORBIDDEN") || upper.contains("AUTH") ->
                FetchFailureReason.AUTH
            else -> FetchFailureReason.INVALID_RESPONSE
        }
        val detail = listOf(detailCode, message)
            .filter { it.isNotBlank() }
            .joinToString(": ")
            .ifBlank { "isSuccess=false" }
        throw NaverFetchException(reason, detail)
    }

    /** `GET /front-api/v1/search/autocomplete/complexes` 응답 파싱 */
    fun parseFinSearch(json: JSONObject): List<SearchComplexItem> {
        checkFinEnvelope(json)
        val resultObj = json.optJSONObject("result")
        val arr = resultObj?.optJSONArray("list") ?: json.optJSONArray("list") ?: return emptyList()
        val results = mutableListOf<SearchComplexItem>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val complexNo = item.str("complexNumber").trim()
            if (complexNo.isBlank() || complexNo == "0") continue
            if (results.any { it.complexNo == complexNo }) continue
            results.add(
                SearchComplexItem(
                    complexNo = complexNo,
                    complexName = item.str("complexName").ifBlank { item.str("name", "단지 $complexNo") }.trim(),
                    cortarAddress = item.str("legalDivisionName").ifBlank { item.str("address", "") }.trim(),
                    realEstateTypeName = mapFinRealEstateTypeName(
                        item.str("type").ifBlank { item.str("realEstateTypeCode") }
                    ),
                    totalHouseholdCount = item.optInt("totalHouseholdNumber", item.optInt("totalHouseholdCount", 0)),
                    totalDongCount = item.optInt("dongCount", item.optInt("totalDongCount", 0)),
                    useApproveYmd = item.str("useApprovalDate").replace("-", "").replace(".", "").trim(),
                    dealCount = item.optInt("dealCount", 0),
                    leaseCount = item.optInt("leaseCount", 0),
                    rentCount = item.optInt("rentCount", 0)
                )
            )
        }
        return results
    }

    /**
     * `GET /front-api/v1/complex?complexNumber={no}` 와
     * `GET /front-api/v1/complex/pyeongList?complexNumber={no}` 응답을 합쳐 단지 개요를 구성합니다.
     */
    fun parseFinOverview(
        complexNo: String,
        complexJson: JSONObject,
        pyeongListJson: JSONObject?
    ): RemoteComplexOverview {
        checkFinEnvelope(complexJson)
        val res = complexJson.optJSONObject("result")
            ?: throw NaverFetchException(FetchFailureReason.NOT_FOUND, "단지번호 $complexNo")
        val complexName = res.str("name").ifBlank { res.str("complexName") }.trim()
        if (complexName.isBlank()) {
            throw NaverFetchException(FetchFailureReason.NOT_FOUND, "단지번호 $complexNo")
        }

        val addrObj = res.optJSONObject("address")
        val city = addrObj?.str("city")?.trim().orEmpty()
        val division = addrObj?.str("division")?.trim().orEmpty()
        val sector = addrObj?.str("sector")?.trim().orEmpty()
        val jibun = addrObj?.str("jibun")?.trim().orEmpty()
        val roadName = addrObj?.str("roadName")?.trim().orEmpty()
        val legalDivisionNumber = addrObj?.str("legalDivisionNumber")?.trim().orEmpty()
            .ifBlank { res.str("legalDivisionNumber").trim() }

        val cityDiv = listOf(city, division).filter { it.isNotBlank() }.joinToString(" ")
        val cortarAddress = when {
            sector.isNotBlank() && city.isNotBlank() && sector.startsWith(city) -> sector
            sector.isNotBlank() && division.isNotBlank() && sector.startsWith(division) ->
                if (city.isNotBlank()) "$city $sector" else sector
            sector.isNotBlank() ->
                listOf(city, division, sector).filter { it.isNotBlank() }.distinct().joinToString(" ")
            cityDiv.isNotBlank() -> cityDiv
            else -> roadName
        }.trim()

        val pyeongs = mutableListOf<ComplexPyeongInfo>()
        if (pyeongListJson != null) {
            checkFinEnvelope(pyeongListJson)
        }
        val pyeongArr = pyeongListJson?.optJSONArray("result")
            ?: pyeongListJson?.optJSONObject("result")?.optJSONArray("list")
            ?: res.optJSONArray("pyeongList")
        if (pyeongArr != null) {
            for (i in 0 until pyeongArr.length()) {
                val pObj = pyeongArr.optJSONObject(i) ?: continue
                val areaNo = pObj.str("number")
                    .ifBlank { pObj.str("pyeongTypeNumber") }
                    .ifBlank { pObj.str("pyeongNo", "${i + 1}") }
                    .trim()
                val rawName = pObj.str("name").ifBlank { pObj.str("pyeongName") }.trim()
                val supplyArea = firstPositiveDouble(
                    pObj.optDouble("supplyArea", 0.0),
                    pObj.optDouble("contractArea", 0.0),
                    pObj.optDouble("supplyAreaDouble", 0.0)
                )
                val exclusiveArea = firstPositiveDouble(
                    pObj.optDouble("exclusiveArea", 0.0),
                    supplyArea * 0.75
                )
                pyeongs.add(
                    ComplexPyeongInfo(
                        areaNo = areaNo,
                        areaName = if (rawName.isNotBlank()) "${rawName.removeSuffix("㎡")}㎡" else "${exclusiveArea.roundToInt()}㎡",
                        supplyAreaDouble = supplyArea,
                        exclusiveAreaDouble = exclusiveArea,
                        pyeongText = "${(supplyArea / 3.3058).roundToInt()}평"
                    )
                )
            }
        }

        val minSupplyArea = pyeongs.map { it.supplyAreaDouble }.filter { it > 0.0 }.minOrNull() ?: 0.0
        val maxSupplyArea = pyeongs.map { it.supplyAreaDouble }.filter { it > 0.0 }.maxOrNull() ?: 0.0

        return RemoteComplexOverview(
            complexNo = complexNo,
            complexName = complexName,
            cortarAddress = cortarAddress,
            cortarNo = legalDivisionNumber,
            detailAddress = jibun,
            roadAddress = roadName,
            realEstateTypeName = mapFinRealEstateTypeName(
                res.str("type").ifBlank { res.str("realEstateTypeCode") }
            ),
            totalHouseholdCount = res.optInt("totalHouseholdNumber", res.optInt("totalHouseholdCount", 0)),
            totalDongCount = res.optInt("dongCount", res.optInt("totalDongCount", 0)),
            useApproveYmd = res.str("useApprovalDate").replace("-", "").replace(".", "").trim(),
            minSupplyArea = minSupplyArea,
            maxSupplyArea = maxSupplyArea,
            pyeongList = pyeongs
        )
    }

    /**
     * `POST /front-api/v1/complex/article/list` 응답 파싱.
     *
     * fin.land 매물 목록은 동일 매물 묶음을 `representativeArticleInfo` +
     * `duplicatedArticleInfo.articleInfoList` 형태로 내려줍니다.
     * 구 API(`sameAddressGroup=false`)와 동일하게 중개사별 개별 광고를 모두 펼쳐서 반환하고,
     * `dongName`("101" → "101동")·방향("WS" → "남서향")·확인일("YYYY-MM-DD" → "YYYYMMDD")·금액(원 → 만원)을
     * 기존 DB 스냅샷과 100% 연속되도록 정규화합니다.
     */
    fun parseFinArticlePage(json: JSONObject, overview: RemoteComplexOverview): FinArticlePage {
        checkFinEnvelope(json)
        val res = json.optJSONObject("result")
            ?: throw NaverFetchException(FetchFailureReason.INVALID_RESPONSE, "매물 결과 없음")
        val listArr = res.optJSONArray("list")
            ?: if (res.has("totalCount") && res.optInt("totalCount", -1) == 0) {
                JSONArray()
            } else {
                throw NaverFetchException(FetchFailureReason.INVALID_RESPONSE, "매물 목록 없음")
            }

        val articles = mutableListOf<RemoteArticleItem>()
        val seenInPage = HashSet<String>()

        for (i in 0 until listArr.length()) {
            val entry = listArr.optJSONObject(i) ?: continue
            val rep = entry.optJSONObject("representativeArticleInfo")
            val dup = entry.optJSONObject("duplicatedArticleInfo")
            val dupList = dup?.optJSONArray("articleInfoList")
            val repPriceInfo = dup?.optJSONObject("representativePriceInfo")

            val groupRealtorCount = dup?.optInt("realtorCount", 0)
                ?.takeIf { it > 0 }
                ?: (dupList?.length() ?: 0).coerceAtLeast(1)

            val groupMembers = mutableListOf<Pair<JSONObject, JSONObject?>>()
            if (rep != null) {
                groupMembers.add(rep to null)
            } else if (entry.str("articleNumber").isNotBlank() || entry.str("articleNo").isNotBlank()) {
                groupMembers.add(entry to null)
            }

            if (dupList != null) {
                for (d in 0 until dupList.length()) {
                    val child = dupList.optJSONObject(d) ?: continue
                    groupMembers.add(child to rep)
                }
            }

            for ((obj, fallback) in groupMembers) {
                val parsed = parseFinSingleArticle(
                    obj = obj,
                    fallback = fallback,
                    overview = overview,
                    groupRealtorCount = groupRealtorCount,
                    repPriceInfo = repPriceInfo
                ) ?: continue
                if (seenInPage.add(parsed.articleNo)) {
                    articles.add(parsed)
                }
            }
        }

        return FinArticlePage(
            articles = articles,
            hasNextPage = res.optBoolean("hasNextPage", false),
            seed = res.str("seed").trim(),
            lastInfo = res.optJSONArray("lastInfo"),
            totalCount = res.optInt("totalCount", articles.size)
        )
    }

    private fun parseFinSingleArticle(
        obj: JSONObject,
        fallback: JSONObject?,
        overview: RemoteComplexOverview,
        groupRealtorCount: Int,
        repPriceInfo: JSONObject?
    ): RemoteArticleItem? {
        val articleNo = obj.str("articleNumber").ifBlank { obj.str("articleNo") }.trim()
        if (articleNo.isBlank()) return null

        val tradeTypeCode = obj.str("tradeType")
            .ifBlank { fallback?.str("tradeType").orEmpty() }
            .trim()
            .uppercase(Locale.ROOT)
        // 단기임대(B3) 등은 월세로 오분류되지 않도록 제외
        if (tradeTypeCode !in SUPPORTED_FIN_TRADE_TYPES) return null

        val tradeTypeName = when (tradeTypeCode) {
            "A1" -> "매매"
            "B1" -> "전세"
            else -> "월세"
        }

        val spaceInfo = obj.optJSONObject("spaceInfo") ?: fallback?.optJSONObject("spaceInfo")
        val areaNameRaw = spaceInfo?.str("nameType").orEmpty()
            .ifBlank { spaceInfo?.str("pyeongName").orEmpty() }
            .ifBlank { obj.str("pyeongName") }
            .ifBlank { fallback?.str("pyeongName").orEmpty() }
            .trim()
        val rawSupplyArea = firstPositiveDouble(
            spaceInfo?.optDouble("supplySpace", 0.0) ?: 0.0,
            spaceInfo?.optDouble("contractSpace", 0.0) ?: 0.0,
            spaceInfo?.optDouble("supplyArea", 0.0) ?: 0.0
        )
        val rawExclusiveArea = firstPositiveDouble(
            spaceInfo?.optDouble("exclusiveSpace", 0.0) ?: 0.0,
            spaceInfo?.optDouble("exclusiveArea", 0.0) ?: 0.0
        )

        val matchedPyeong = matchPyeongForArea(areaNameRaw, overview)
            ?: (if (rawSupplyArea > 0.0) {
                overview.pyeongList.minByOrNull { abs(it.supplyAreaDouble - rawSupplyArea) }
                    ?.takeIf { abs(it.supplyAreaDouble - rawSupplyArea) < 2.0 }
            } else null)
            ?: (if (rawExclusiveArea > 0.0) {
                overview.pyeongList.minByOrNull { abs(it.exclusiveAreaDouble - rawExclusiveArea) }
                    ?.takeIf { abs(it.exclusiveAreaDouble - rawExclusiveArea) < 1.5 }
            } else null)
            ?: (if (rawSupplyArea > 0.0) {
                overview.pyeongList.minByOrNull { abs(it.supplyAreaDouble - rawSupplyArea) }
            } else null)

        val supplyArea = if (rawSupplyArea > 0.0) rawSupplyArea else (matchedPyeong?.supplyAreaDouble ?: 0.0)
        val exclusiveArea = if (rawExclusiveArea > 0.0) rawExclusiveArea else (matchedPyeong?.exclusiveAreaDouble ?: 0.0)

        val dongRaw = obj.str("dongName")
            .ifBlank { obj.str("buildingName") }
            .ifBlank { fallback?.str("dongName").orEmpty() }
            .ifBlank { fallback?.str("buildingName").orEmpty() }
            .trim()
        val normalizedDong = MolitAptTradeParser.normalizeDongName(dongRaw)

        val detailObj = obj.optJSONObject("articleDetail") ?: fallback?.optJSONObject("articleDetail")
        val floorInfo = detailObj?.str("floorInfo").orEmpty()
            .ifBlank { obj.str("floorInfo") }
            .ifBlank { fallback?.optJSONObject("articleDetail")?.str("floorInfo").orEmpty() }
            .trim()
        val directionRaw = detailObj?.str("direction").orEmpty()
            .ifBlank { obj.str("direction") }
            .ifBlank { fallback?.optJSONObject("articleDetail")?.str("direction").orEmpty() }
            .trim()
        val direction = normalizeFinDirection(directionRaw)
        val featureDesc = detailObj?.str("articleFeatureDescription").orEmpty()
            .ifBlank { detailObj?.str("articleFeatureDesc").orEmpty() }
            .ifBlank { obj.str("articleFeatureDescription") }
            .ifBlank { fallback?.optJSONObject("articleDetail")?.str("articleFeatureDescription").orEmpty() }
            .trim()

        val priceInfo = obj.optJSONObject("priceInfo") ?: fallback?.optJSONObject("priceInfo")
        val dealWon = priceInfo?.optLong("dealPrice", 0L) ?: 0L
        val warrantyWon = priceInfo?.optLong("warrantyPrice", 0L) ?: 0L
        val rentWon = priceInfo?.optLong("rentPrice", 0L) ?: 0L

        val primaryWon = when (tradeTypeCode) {
            "A1" -> if (dealWon > 0L) dealWon else warrantyWon
            else -> if (warrantyWon > 0L) warrantyWon else dealWon
        }
        val priceManwon = wonToManwon(primaryWon)
        val rentPriceManwon = if (tradeTypeCode == "B2") wonToManwon(rentWon) else 0L

        val dealOrWarrantPrc = if (priceManwon > 0L) PriceParser.formatManwon(priceManwon) else ""
        val rentPrc = if (rentPriceManwon > 0L) formatRentManwon(rentPriceManwon) else ""

        val bandObj = when (tradeTypeCode) {
            "A1" -> repPriceInfo?.optJSONObject("dealPrice")
            else -> repPriceInfo?.optJSONObject("warrantyPrice")
        }
        val minBandManwon = wonToManwon(bandObj?.optLong("minPrice", 0L) ?: 0L)
        val maxBandManwon = wonToManwon(bandObj?.optLong("maxPrice", 0L) ?: 0L)
        val sameAddrMinPrc = if (minBandManwon > 0L) PriceParser.formatManwon(minBandManwon) else dealOrWarrantPrc
        val sameAddrMaxPrc = if (maxBandManwon > 0L) PriceParser.formatManwon(maxBandManwon) else dealOrWarrantPrc

        val verificationInfo = obj.optJSONObject("verificationInfo") ?: fallback?.optJSONObject("verificationInfo")
        val confirmYmd = verificationInfo?.str("articleConfirmDate").orEmpty()
            .ifBlank { obj.str("articleConfirmYmd") }
            .ifBlank { fallback?.optJSONObject("verificationInfo")?.str("articleConfirmDate").orEmpty() }
            .replace("-", "")
            .replace(".", "")
            .trim()

        val brokerInfo = obj.optJSONObject("brokerInfo") ?: fallback?.optJSONObject("brokerInfo")
        val realtorName = brokerInfo?.str("brokerageName").orEmpty()
            .ifBlank { brokerInfo?.str("realtorName").orEmpty() }
            .ifBlank { obj.str("realtorName") }
            .trim()

        val tags = mutableListOf<String>()
        val tagArr = obj.optJSONArray("tagList")
            ?: detailObj?.optJSONArray("tagList")
            ?: fallback?.optJSONArray("tagList")
        if (tagArr != null) {
            for (t in 0 until tagArr.length()) {
                if (tagArr.isNull(t)) continue
                val tag = tagArr.optString(t).trim()
                if (tag.isNotBlank()) tags.add(tag)
            }
        }

        val articleName = obj.str("articleName")
            .ifBlank { fallback?.str("articleName").orEmpty() }
            .ifBlank { overview.complexName }
            .trim()

        return RemoteArticleItem(
            articleNo = articleNo,
            articleName = articleName,
            tradeTypeCode = tradeTypeCode,
            tradeTypeName = tradeTypeName,
            areaNo = matchedPyeong?.areaNo ?: areaNameRaw.ifBlank { "1" },
            areaName = matchedPyeong?.areaName
                ?: if (areaNameRaw.isNotBlank()) "${areaNameRaw.removeSuffix("㎡")}㎡" else "${exclusiveArea.roundToInt()}㎡",
            supplyArea = supplyArea,
            exclusiveArea = exclusiveArea,
            buildingName = normalizedDong,
            floorInfo = floorInfo,
            direction = direction,
            dealOrWarrantPrc = dealOrWarrantPrc,
            priceManwon = priceManwon,
            rentPrc = rentPrc,
            rentPriceManwon = rentPriceManwon,
            articleConfirmYmd = confirmYmd,
            articleFeatureDesc = featureDesc,
            tagList = tags,
            realtorName = realtorName,
            sameAddrCnt = groupRealtorCount,
            sameAddrMaxPrc = sameAddrMaxPrc,
            sameAddrMinPrc = sameAddrMinPrc
        )
    }

    /**
     * `GET /front-api/v1/complex/v2/pyeong/realPrice` 응답 파싱.
     *
     * 주의: fin.land 응답의 `registrationDate` 는 소유권 이전 등기일이 아니라 실거래 신고일이므로
     * 등기일([RemoteRealTransactionItem.registrationDate])로 채우지 않고 비워 두어
     * 국토부 상세 API([MolitTransactionEnricher])가 실제 등기일·동을 채우도록 합니다.
     */
    fun parseFinRealTransactions(
        json: JSONObject,
        pyeong: ComplexPyeongInfo,
        tradeTypeCode: String,
        tradeTypeName: String
    ): FinRealPricePage {
        checkFinEnvelope(json)
        val res = json.optJSONObject("result") ?: return FinRealPricePage(emptyList(), false)
        val arr = res.optJSONArray("list") ?: return FinRealPricePage(emptyList(), false)
        val hasNextPage = res.optBoolean("hasNextPage", false)
        val items = mutableListOf<RemoteRealTransactionItem>()

        for (i in 0 until arr.length()) {
            val pObj = arr.optJSONObject(i) ?: continue
            val (tradeYear, tradeMonth, tradeDate) = parseIsoYmd(pObj.str("tradeDate")) ?: continue

            val cancelDate = MolitAptTradeParser.normalizeMolitDate(
                pObj.str("cancelDealDay").ifBlank { pObj.str("deleteDate") }
            )
            val isCancelled = pObj.optBoolean("isDelete", false) ||
                pObj.str("deleteYn").equals("Y", ignoreCase = true) ||
                cancelDate.isNotBlank()

            val dealWon = pObj.optLong("dealPrice", 0L)
            val depositWon = pObj.optLong("deposit", pObj.optLong("warrantyPrice", 0L))
            val rentWon = pObj.optLong("monthlyRent", pObj.optLong("rentPrice", 0L))

            val dealPriceManwon = when (tradeTypeCode) {
                "A1" -> wonToManwon(if (dealWon > 0L) dealWon else depositWon)
                else -> wonToManwon(if (depositWon > 0L) depositWon else dealWon)
            }
            val monthlyRentManwon = if (tradeTypeCode == "B2") wonToManwon(rentWon) else 0L
            if (dealPriceManwon <= 0L && monthlyRentManwon <= 0L) continue

            val formattedPrice = if (tradeTypeCode == "B2" && monthlyRentManwon > 0L) {
                val depText = if (dealPriceManwon > 0L) PriceParser.formatManwon(dealPriceManwon) else "0"
                "$depText/${formatRentManwon(monthlyRentManwon)}"
            } else {
                PriceParser.formatManwon(dealPriceManwon)
            }

            val floorRaw = pObj.str("floor").trim()
            val floor = if (floorRaw.isNotBlank() && floorRaw != "0") {
                "${floorRaw.removeSuffix("층")}층"
            } else {
                ""
            }

            val dongRaw = pObj.str("dongName")
                .ifBlank { pObj.str("buildingName") }
                .ifBlank { pObj.str("aptDong") }
                .trim()

            val dealDetail = pObj.str("tradeCategory")
                .ifBlank { pObj.str("dealingGbn") }
                .trim()
                .takeIf { it.isNotEmpty() && it !in TRADE_TYPE_CODES }
                .orEmpty()

            items.add(
                RemoteRealTransactionItem(
                    tradeTypeCode = tradeTypeCode,
                    tradeTypeName = tradeTypeName,
                    areaNo = pyeong.areaNo,
                    areaName = pyeong.areaName,
                    exclusiveArea = pyeong.exclusiveAreaDouble,
                    buildingName = MolitAptTradeParser.normalizeDongName(dongRaw),
                    tradeYear = tradeYear,
                    tradeMonth = tradeMonth,
                    tradeDate = tradeDate,
                    dealPriceManwon = dealPriceManwon,
                    monthlyRentManwon = monthlyRentManwon,
                    formattedPrice = formattedPrice,
                    floor = floor,
                    tradeTypeDetail = dealDetail,
                    registrationDate = "",
                    isCancelled = isCancelled,
                    cancelDate = cancelDate,
                    buyerType = pObj.str("buyerGbn").trim(),
                    sellerType = pObj.str("slerGbn").trim()
                )
            )
        }

        return FinRealPricePage(items = items, hasNextPage = hasNextPage)
    }

    /** `GET /front-api/v1/complex/declaredValue/pyeongType` 응답 파싱 (평형별 공시가격 범위) */
    fun parseFinDeclaredValue(
        json: JSONObject,
        pyeong: ComplexPyeongInfo
    ): RemoteOfficialPriceItem? {
        checkFinEnvelope(json)
        val res = json.optJSONObject("result") ?: return null
        val baseDate = res.str("baseDate").ifBlank { res.str("standardDate") }.trim()
        val baseYear = baseDate.take(4).toIntOrNull()
            ?: res.optInt("baseYear", res.optInt("stdYear", 0))
        val minManwon = wonToManwon(res.optLong("minPrice", 0L))
        val maxManwon = wonToManwon(res.optLong("maxPrice", 0L))
        val primaryManwon = maxManwon.takeIf { it > 0L } ?: minManwon
        if (primaryManwon <= 0L || baseYear <= 0) return null

        val effectiveMin = if (minManwon > 0L) minManwon else primaryManwon
        val effectiveMax = if (maxManwon > 0L) maxManwon else primaryManwon

        return RemoteOfficialPriceItem(
            baseYear = baseYear,
            areaNo = pyeong.areaNo,
            areaName = pyeong.areaName,
            exclusiveArea = pyeong.exclusiveAreaDouble,
            dongName = "단지 전체",
            hoName = "최고가 기준",
            officialPriceManwon = effectiveMax,
            minOfficialPriceManwon = effectiveMin,
            maxOfficialPriceManwon = effectiveMax,
            formattedPrice = PriceParser.formatManwon(effectiveMax),
            yoyChangeRate = 0.0
        )
    }

    private val SUPPORTED_FIN_TRADE_TYPES = setOf("A1", "B1", "B2")

    /** 원(Won) 단위 금액을 만원 단위로 반올림 변환합니다. */
    internal fun wonToManwon(won: Long): Long {
        if (won <= 0L) return 0L
        return (won + 5_000L) / 10_000L
    }

    private fun formatRentManwon(manwon: Long): String {
        if (manwon <= 0L) return ""
        return NumberFormat.getNumberInstance(Locale.KOREA).format(manwon)
    }

    /** fin.land 영문 방향 코드("WS", "SS", "EE" 등)를 기존 한글 표기("남서향", "남향", "동향")로 변환 */
    internal fun normalizeFinDirection(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return when (trimmed.uppercase(Locale.ROOT)) {
            "EE", "E" -> "동향"
            "WW", "W" -> "서향"
            "SS", "S" -> "남향"
            "NN", "N" -> "북향"
            "SE", "ES" -> "남동향"
            "SW", "WS" -> "남서향"
            "NE", "EN" -> "북동향"
            "NW", "WN" -> "북서향"
            else -> trimmed
        }
    }

    private fun mapFinRealEstateTypeName(code: String): String {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return "아파트"
        return when (trimmed.uppercase(Locale.ROOT)) {
            "A01", "APT" -> "아파트"
            "A02", "OPST" -> "오피스텔"
            "A04", "JGC" -> "재건축"
            "A05", "VL" -> "연립"
            "A06" -> "다세대"
            "A07" -> "도시형생활주택"
            "B01", "ABYG", "PRE" -> "아파트분양권"
            "B02", "OBYG" -> "오피스텔분양권"
            else -> trimmed
        }
    }

    private fun parseIsoYmd(raw: String): Triple<Int, Int, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('-', '.', '/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size >= 3) {
            val y = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val d = parts[2].take(2).toIntOrNull() ?: return null
            if (y >= 1900 && m in 1..12 && d in 1..31) {
                return Triple(y, m, d)
            }
        }
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length >= 8) {
            val y = digits.substring(0, 4).toIntOrNull() ?: return null
            val m = digits.substring(4, 6).toIntOrNull() ?: return null
            val d = digits.substring(6, 8).toIntOrNull() ?: return null
            if (y >= 1900 && m in 1..12 && d in 1..31) {
                return Triple(y, m, d)
            }
        }
        return null
    }

    private fun firstPositiveDouble(vararg values: Double): Double =
        values.firstOrNull { !it.isNaN() && it > 0.0 } ?: 0.0
}
