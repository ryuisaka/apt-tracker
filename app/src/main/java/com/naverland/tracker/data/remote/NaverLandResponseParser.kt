package com.naverland.tracker.data.remote

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.RemoteOfficialPriceItem
import com.naverland.tracker.data.remote.dto.RemoteRealTransactionItem
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import com.naverland.tracker.util.PriceParser
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 네이버 부동산 JSON 응답 → DTO 변환만 담당하는 순수 함수 모음.
 * 네트워크와 분리되어 있어 실제 응답 파일로 단위 테스트할 수 있습니다.
 * 필수 구조가 없으면 빈 값으로 넘기지 않고 [NaverFetchException] 을 던집니다.
 */
object NaverLandResponseParser {

    data class ArticlePage(
        val articles: List<RemoteArticleItem>,
        val hasMore: Boolean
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
}
