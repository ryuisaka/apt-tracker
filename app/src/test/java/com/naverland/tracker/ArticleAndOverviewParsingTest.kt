package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.FetchFailureReason
import com.naverland.tracker.data.remote.NaverFetchException
import com.naverland.tracker.data.remote.NaverLandResponseParser
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 단지 개요·매물 목록·검색 응답 해석 검증.
 * 응답 모양은 파서가 읽는 항목 이름을 따랐고, 값은 모두 테스트용 가상 데이터입니다.
 */
class ArticleAndOverviewParsingTest {

    private val overview = RemoteComplexOverview(
        complexNo = "999001",
        complexName = "테스트단지",
        cortarAddress = "경기도 용인시",
        realEstateTypeName = "아파트",
        totalHouseholdCount = 1000,
        totalDongCount = 10,
        useApproveYmd = "20230101",
        minSupplyArea = 81.0,
        maxSupplyArea = 112.0,
        pyeongList = listOf(
            ComplexPyeongInfo("2", "81A㎡", 81.24, 59.8, "25평"),
            ComplexPyeongInfo("10", "112A㎡", 112.0, 84.9, "34평")
        )
    )

    @Test
    fun articlePage_readsListingFieldsAndMatchesArea() {
        val json = JSONObject(
            """
            {
              "isMoreData": true,
              "articleList": [
                {
                  "articleNo": "2600000001", "articleName": "테스트단지",
                  "tradeTypeCode": "B2", "tradeTypeName": "월세",
                  "areaName": "112A", "area1": 112, "area2": 84,
                  "buildingName": "106동", "floorInfo": "고/29", "direction": "남서향",
                  "dealOrWarrantPrc": "1억", "rentPrc": "300",
                  "articleConfirmYmd": "20261127",
                  "articleFeatureDesc": "전망 좋은 집",
                  "tagList": ["4년이내", "고층"],
                  "realtorName": "가공인중개사사무소",
                  "sameAddrCnt": 2, "sameAddrMaxPrc": "1억/300", "sameAddrMinPrc": "1억/300"
                },
                {"articleNo": "", "tradeTypeCode": "A1"}
              ]
            }
            """.trimIndent()
        )

        val page = NaverLandResponseParser.parseArticlePage(json, overview)

        assertTrue(page.hasMore)
        assertEquals("매물번호가 없는 항목은 버림", 1, page.articles.size)
        val article = page.articles.single()
        assertEquals("2600000001", article.articleNo)
        assertEquals("B2", article.tradeTypeCode)
        assertEquals("월세", article.tradeTypeName)
        assertEquals("개요의 평형 목록과 이름으로 맞춤", "10", article.areaNo)
        assertEquals("112A㎡", article.areaName)
        assertEquals("106동", article.buildingName)
        assertEquals("고/29", article.floorInfo)
        assertEquals(10000L, article.priceManwon)
        assertEquals(300L, article.rentPriceManwon)
        assertEquals(listOf("4년이내", "고층"), article.tagList)
        assertEquals(2, article.sameAddrCnt)
        assertEquals("1억/300", article.sameAddrMinPrc)
    }

    @Test
    fun articlePage_treatsJsonNullAsMissingValue() {
        // 값이 JSON null 인 항목은 "null" 이라는 글자가 아니라 빈 값(또는 기본값)이어야 함
        val json = JSONObject(
            """
            {
              "isMoreData": false,
              "articleList": [
                {
                  "articleNo": "2600000002", "articleName": null,
                  "tradeTypeCode": "A1", "tradeTypeName": "매매",
                  "areaName": "81A", "area1": 81.24, "area2": 59.8,
                  "buildingName": null, "floorInfo": "3/27", "direction": null,
                  "dealOrWarrantPrc": "13억 8,000", "rentPrc": null,
                  "articleFeatureDesc": null, "tagList": ["급매", null],
                  "realtorName": null,
                  "sameAddrCnt": 1, "sameAddrMaxPrc": null, "sameAddrMinPrc": null
                }
              ]
            }
            """.trimIndent()
        )

        val article = NaverLandResponseParser.parseArticlePage(json, overview).articles.single()

        assertEquals("이름이 없으면 단지명", "테스트단지", article.articleName)
        assertEquals("", article.buildingName)
        assertEquals("", article.direction)
        assertEquals("", article.rentPrc)
        assertEquals(0L, article.rentPriceManwon)
        assertEquals("", article.articleFeatureDesc)
        assertEquals("", article.realtorName)
        assertEquals(listOf("급매"), article.tagList)
        assertEquals("묶음 호가가 없으면 광고 호가", "13억 8,000", article.sameAddrMinPrc)
        assertEquals(138000L, article.priceManwon)
        assertFalse(article.toString().contains("null"))
    }

    @Test
    fun articlePage_withoutListIsAnInvalidResponse() {
        try {
            NaverLandResponseParser.parseArticlePage(JSONObject("""{"code":"ERR"}"""), overview)
            fail("매물 목록이 없는 응답은 실패로 처리해야 함")
        } catch (e: NaverFetchException) {
            assertEquals(FetchFailureReason.INVALID_RESPONSE, e.reason)
        }
    }

    @Test
    fun overview_readsComplexAndAreaList() {
        val json = JSONObject(
            """
            {
              "complexNo": "999001", "complexName": "테스트단지",
              "cortarAddress": null, "realEstateTypeName": "아파트",
              "totalHouseHoldCount": 999, "totalDongCount": 12, "useApproveYmd": "20240412",
              "minArea": 81.18, "maxArea": 114.38,
              "pyeongs": [
                {"pyeongNo": "2", "pyeongName": "81A", "supplyAreaDouble": 81.24, "exclusiveArea": "59.8"},
                {"pyeongNo": "10", "pyeongName": "114A", "supplyAreaDouble": 114.38, "exclusiveArea": "84.97"}
              ]
            }
            """.trimIndent()
        )

        val parsed = NaverLandResponseParser.parseOverview("999001", json)

        assertEquals("테스트단지", parsed.complexName)
        assertEquals("주소가 JSON null 이면 빈 값이어야 상세 응답에서 보강됨", "", parsed.cortarAddress)
        assertEquals(999, parsed.totalHouseholdCount)
        assertEquals(12, parsed.totalDongCount)
        assertEquals(listOf("2", "10"), parsed.pyeongList.map { it.areaNo })
        assertEquals(listOf("81A㎡", "114A㎡"), parsed.pyeongList.map { it.areaName })
        assertEquals(listOf("25평", "35평"), parsed.pyeongList.map { it.pyeongText })
        assertEquals(59.8, parsed.pyeongList[0].exclusiveAreaDouble, 0.001)
    }

    @Test
    fun overview_withoutComplexNameIsNotFound() {
        listOf(
            """{"error": {"code": "404"}}""",
            """{"complexNo": "1"}""",
            """{"complexNo": "1", "complexName": null}"""
        ).forEach { body ->
            try {
                NaverLandResponseParser.parseOverview("1", JSONObject(body))
                fail("단지명이 없는 응답은 단지 없음으로 처리해야 함: $body")
            } catch (e: NaverFetchException) {
                assertEquals(FetchFailureReason.NOT_FOUND, e.reason)
            }
        }
    }

    @Test
    fun detailAddress_fallsBackToRoadAddress() {
        assertEquals(
            "경기도 용인시 기흥구 테스트로 1",
            NaverLandResponseParser.parseDetailAddress(
                JSONObject("""{"complexDetail": {"address": null, "roadAddress": "경기도 용인시 기흥구 테스트로 1"}}""")
            )
        )
        assertEquals("", NaverLandResponseParser.parseDetailAddress(JSONObject("""{}""")))
    }

    @Test
    fun search_readsComplexesAndSkipsDuplicates() {
        val json = JSONObject(
            """
            {
              "complexes": [
                {"complexNo": "999001", "complexName": "테스트단지", "cortarAddress": "경기도 용인시", "totalHouseholdCount": 999, "totalDongCount": 12},
                {"complexNo": "999001", "complexName": "테스트단지(중복)"},
                {"complexNo": "999002", "complexName": null, "cortarAddress": null},
                {"complexName": "번호 없는 항목"}
              ]
            }
            """.trimIndent()
        )

        val results = NaverLandResponseParser.parseSearch(json)

        assertEquals(listOf("999001", "999002"), results.map { it.complexNo })
        assertEquals("테스트단지", results[0].complexName)
        assertEquals(999, results[0].totalHouseholdCount)
        assertEquals("이름이 없으면 단지번호로 표시", "단지 999002", results[1].complexName)
        assertEquals("", results[1].cortarAddress)
        assertTrue(NaverLandResponseParser.parseSearch(JSONObject("""{}""")).isEmpty())
    }
}
