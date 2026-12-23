package com.naverland.tracker.data.remote.dto

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo

data class SearchComplexItem(
    val complexNo: String,
    val complexName: String,
    val cortarAddress: String,
    val realEstateTypeName: String = "아파트",
    val totalHouseholdCount: Int = 0,
    val totalDongCount: Int = 0,
    val useApproveYmd: String = "",
    val dealCount: Int = 0,
    val leaseCount: Int = 0,
    val rentCount: Int = 0
)

data class RemoteComplexOverview(
    val complexNo: String,
    val complexName: String,
    val cortarAddress: String,
    val cortarNo: String = "",
    val detailAddress: String = "",
    val roadAddress: String = "",
    val realEstateTypeName: String,
    val totalHouseholdCount: Int,
    val totalDongCount: Int,
    val useApproveYmd: String,
    val minSupplyArea: Double,
    val maxSupplyArea: Double,
    val pyeongList: List<ComplexPyeongInfo>
)

data class RemoteArticleItem(
    val articleNo: String,
    val articleName: String,
    val tradeTypeCode: String, // A1, B1, B2
    val tradeTypeName: String, // 매매, 전세, 월세
    val areaNo: String,
    val areaName: String,
    val supplyArea: Double,
    val exclusiveArea: Double,
    val buildingName: String,
    val floorInfo: String,
    val direction: String,
    val dealOrWarrantPrc: String,
    val priceManwon: Long,
    val rentPrc: String,
    val rentPriceManwon: Long,
    val articleConfirmYmd: String,
    val articleFeatureDesc: String,
    val tagList: List<String>,
    val realtorName: String,
    val sameAddrCnt: Int,
    val sameAddrMaxPrc: String,
    val sameAddrMinPrc: String
)

data class RemoteRealTransactionItem(
    val tradeTypeCode: String,
    val tradeTypeName: String,
    val areaNo: String,
    val areaName: String,
    val exclusiveArea: Double,
    val buildingName: String = "",
    val tradeYear: Int,
    val tradeMonth: Int,
    val tradeDate: Int,
    val dealPriceManwon: Long,
    val monthlyRentManwon: Long,
    val formattedPrice: String,
    val floor: String,
    val tradeTypeDetail: String,
    val registrationDate: String = "",
    val isCancelled: Boolean = false,
    val cancelDate: String = "",
    val buyerType: String = "",
    val sellerType: String = ""
)

data class RemoteOfficialPriceItem(
    val baseYear: Int,
    val areaNo: String,
    val areaName: String,
    val exclusiveArea: Double,
    val dongName: String,
    val hoName: String,
    val officialPriceManwon: Long,
    val minOfficialPriceManwon: Long,
    val maxOfficialPriceManwon: Long,
    val formattedPrice: String,
    val yoyChangeRate: Double
)

/**
 * 한 단지의 수집 결과. overview 와 articles 는 항상 "전체를 온전히 수집한" 값입니다.
 * realTransactions / officialPrices 가 null 이면 이번에 수집하지 않았거나 실패한 것이므로
 * 기존 저장 데이터를 그대로 유지해야 합니다.
 */
data class ComplexRemoteBundle(
    val overview: RemoteComplexOverview,
    val articles: List<RemoteArticleItem>,
    val realTransactions: List<RemoteRealTransactionItem>?,
    val officialPrices: List<RemoteOfficialPriceItem>?,
    /** 실거래가·공시가격 수집을 시도했을 때의 결과 설명(건수 또는 실패 사유). 시도하지 않았으면 비어 있음. */
    val referenceReport: List<String> = emptyList()
)
