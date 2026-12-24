package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.FetchFailureReason
import com.naverland.tracker.data.remote.NaverFetchException
import com.naverland.tracker.data.remote.NaverLandResponseParser
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FinLandResponseParserTest {

    private fun sampleOverview(): RemoteComplexOverview = RemoteComplexOverview(
        complexNo = "162257",
        complexName = "e편한세상구성역플랫폼시티",
        cortarAddress = "경기도 용인시 기흥구 마북동",
        cortarNo = "4146310600",
        detailAddress = "355-3",
        roadAddress = "구성로 357",
        realEstateTypeName = "아파트",
        totalHouseholdCount = 999,
        totalDongCount = 15,
        useApproveYmd = "20240415",
        minSupplyArea = 80.5,
        maxSupplyArea = 114.2,
        pyeongList = listOf(
            ComplexPyeongInfo("1", "80㎡", 80.5, 59.98, "24평"),
            ComplexPyeongInfo("2", "114A㎡", 114.2, 84.97, "35평")
        )
    )

    @Test
    fun parseFinSearch_mapsAutocompleteComplexItems() {
        val json = JSONObject(
            """
            {
              "isSuccess": true,
              "detailCode": "success",
              "message": "",
              "result": {
                "list": [
                  {
                    "complexNumber": 162257,
                    "complexName": "e편한세상구성역플랫폼시티",
                    "type": "A01",
                    "legalDivisionName": "경기도 용인시 기흥구 마북동",
                    "legalDivisionNumber": "4146310600"
                  },
                  {
                    "complexNumber": 162257,
                    "complexName": "e편한세상구성역플랫폼시티",
                    "type": "A01",
                    "legalDivisionName": "경기도 용인시 기흥구 마북동"
                  },
                  {
                    "complexNumber": 104358,
                    "complexName": "래미안트리베라1단지",
                    "type": "A02",
                    "legalDivisionName": "서울특별시 강북구 미아동"
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val items = NaverLandResponseParser.parseFinSearch(json)
        assertEquals(2, items.size)
        assertEquals("162257", items[0].complexNo)
        assertEquals("e편한세상구성역플랫폼시티", items[0].complexName)
        assertEquals("아파트", items[0].realEstateTypeName)
        assertEquals("경기도 용인시 기흥구 마북동", items[0].cortarAddress)

        assertEquals("104358", items[1].complexNo)
        assertEquals("오피스텔", items[1].realEstateTypeName)
    }

    @Test
    fun parseFinOverview_combinesComplexAndPyeongListWithoutDuplicatingAddress() {
        val complexJson = JSONObject(
            """
            {
              "isSuccess": true,
              "detailCode": "success",
              "result": {
                "name": "e편한세상구성역플랫폼시티",
                "type": "A01",
                "totalHouseholdNumber": 999,
                "dongCount": 15,
                "useApprovalDate": "2024-04-15",
                "address": {
                  "legalDivisionNumber": "4146310600",
                  "city": "경기도",
                  "division": "용인시 기흥구",
                  "sector": "마북동",
                  "jibun": "355-3",
                  "roadName": "구성로 357"
                }
              }
            }
            """.trimIndent()
        )
        val pyeongJson = JSONObject(
            """
            {
              "isSuccess": true,
              "detailCode": "success",
              "result": [
                {
                  "number": 1,
                  "name": "80",
                  "supplyArea": 80.52,
                  "exclusiveArea": 59.98,
                  "householdCount": 320
                },
                {
                  "number": 2,
                  "name": "114A",
                  "supplyArea": 114.24,
                  "exclusiveArea": 84.97,
                  "householdCount": 679
                }
              ]
            }
            """.trimIndent()
        )

        val overview = NaverLandResponseParser.parseFinOverview("162257", complexJson, pyeongJson)
        assertEquals("e편한세상구성역플랫폼시티", overview.complexName)
        assertEquals("경기도 용인시 기흥구 마북동", overview.cortarAddress)
        assertEquals("4146310600", overview.cortarNo)
        assertEquals("355-3", overview.detailAddress)
        assertEquals("구성로 357", overview.roadAddress)
        assertEquals("20240415", overview.useApproveYmd)
        assertEquals(999, overview.totalHouseholdCount)
        assertEquals(15, overview.totalDongCount)
        assertEquals(2, overview.pyeongList.size)
        assertEquals("2", overview.pyeongList[1].areaNo)
        assertEquals("114A㎡", overview.pyeongList[1].areaName)
        assertEquals(84.97, overview.pyeongList[1].exclusiveAreaDouble, 0.001)
        assertEquals(80.52, overview.minSupplyArea, 0.001)
        assertEquals(114.24, overview.maxSupplyArea, 0.001)

        // sector 에 이미 city+division 이 포함된 경우도 중복 결합하지 않아야 합니다.
        val dupSectorJson = JSONObject(
            """
            {
              "isSuccess": true,
              "result": {
                "name": "테스트단지",
                "type": "A01",
                "address": {
                  "legalDivisionNumber": "4111710500",
                  "city": "경기도",
                  "division": "수원시 영통구",
                  "sector": "경기도 수원시 영통구 영통동"
                }
              }
            }
            """.trimIndent()
        )
        val dupOverview = NaverLandResponseParser.parseFinOverview("999", dupSectorJson, null)
        assertEquals("경기도 수원시 영통구 영통동", dupOverview.cortarAddress)
    }

    @Test
    fun checkFinEnvelope_mapsErrorDetailCodesToFetchFailureReason() {
        val rateLimited = JSONObject("""{"isSuccess":false,"detailCode":"TOO_MANY_REQUESTS","message":"잠시 후 다시 시도"}""")
        try {
            NaverLandResponseParser.checkFinEnvelope(rateLimited)
            fail("Expected RATE_LIMITED")
        } catch (e: NaverFetchException) {
            assertEquals(FetchFailureReason.RATE_LIMITED, e.reason)
        }

        val notFound = JSONObject("""{"isSuccess":false,"detailCode":"NO_DATA","message":"단지 없음"}""")
        try {
            NaverLandResponseParser.checkFinEnvelope(notFound)
            fail("Expected NOT_FOUND")
        } catch (e: NaverFetchException) {
            assertEquals(FetchFailureReason.NOT_FOUND, e.reason)
        }
    }

    @Test
    fun parseFinArticlePage_unpacksDuplicatesNormalizesFieldsAndSkipsShortTermRent() {
        val json = JSONObject(
            """
            {
              "isSuccess": true,
              "detailCode": "success",
              "result": {
                "seed": "seed_abc123",
                "lastInfo": ["2612345678", 100],
                "hasNextPage": true,
                "totalCount": 3,
                "list": [
                  {
                    "representativeArticleInfo": {
                      "articleNumber": "2612345678",
                      "articleName": "e편한세상구성역플랫폼시티",
                      "tradeType": "A1",
                      "dongName": "101",
                      "spaceInfo": {
                        "nameType": "114A",
                        "supplySpace": 114.2,
                        "exclusiveSpace": 84.97
                      },
                      "articleDetail": {
                        "floorInfo": "15/32",
                        "direction": "WS",
                        "articleFeatureDescription": "올확장 로얄층 남서향 뷰"
                      },
                      "priceInfo": {
                        "dealPrice": 1250000000,
                        "warrantyPrice": 0,
                        "rentPrice": 0
                      },
                      "verificationInfo": {
                        "articleConfirmDate": "2026-12-23"
                      },
                      "brokerInfo": {
                        "brokerageName": "구성역공인중개사"
                      },
                      "tagList": ["역세권", "올수리"]
                    },
                    "duplicatedArticleInfo": {
                      "realtorCount": 2,
                      "representativePriceInfo": {
                        "dealPrice": {
                          "minPrice": 1230000000,
                          "maxPrice": 1250000000
                        }
                      },
                      "articleInfoList": [
                        {
                          "articleNumber": "2612345678",
                          "priceInfo": { "dealPrice": 1250000000 },
                          "brokerInfo": { "brokerageName": "구성역공인중개사" }
                        },
                        {
                          "articleNumber": "2612345699",
                          "priceInfo": { "dealPrice": 1230000000 },
                          "brokerInfo": { "brokerageName": "플랫폼공인중개사" },
                          "verificationInfo": { "articleConfirmDate": "2026-12-24" }
                        }
                      ]
                    }
                  },
                  {
                    "representativeArticleInfo": {
                      "articleNumber": "2612349900",
                      "tradeType": "B2",
                      "dongName": "108",
                      "spaceInfo": {
                        "nameType": "80",
                        "supplySpace": 80.5,
                        "exclusiveSpace": 59.98
                      },
                      "articleDetail": {
                        "floorInfo": "중/25",
                        "direction": "SS"
                      },
                      "priceInfo": {
                        "dealPrice": 0,
                        "warrantyPrice": 100000000,
                        "rentPrice": 1800000
                      },
                      "verificationInfo": {
                        "articleConfirmDate": "2026-12-22"
                      }
                    }
                  },
                  {
                    "representativeArticleInfo": {
                      "articleNumber": "2612349999",
                      "tradeType": "B3",
                      "dongName": "105",
                      "priceInfo": {
                        "warrantyPrice": 30000000,
                        "rentPrice": 2500000
                      }
                    }
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val page = NaverLandResponseParser.parseFinArticlePage(json, sampleOverview())
        assertTrue(page.hasNextPage)
        assertEquals("seed_abc123", page.seed)
        assertNotNull(page.lastInfo)
        assertEquals(2, page.lastInfo!!.length())

        // 대표 매물 1건 + 중복 묶음의 다른 중개사 1건 + 월세 1건 = 3건 (B3 단기임대 제외, 중복 articleNumber 1건 제거)
        assertEquals(3, page.articles.size)

        val rep = page.articles[0]
        assertEquals("2612345678", rep.articleNo)
        assertEquals("A1", rep.tradeTypeCode)
        assertEquals("매매", rep.tradeTypeName)
        assertEquals("2", rep.areaNo)
        assertEquals("114A㎡", rep.areaName)
        assertEquals("101동", rep.buildingName)
        assertEquals("15/32", rep.floorInfo)
        assertEquals("남서향", rep.direction)
        assertEquals(125000L, rep.priceManwon)
        assertEquals("12억 5,000", rep.dealOrWarrantPrc)
        assertEquals("20261223", rep.articleConfirmYmd)
        assertEquals("구성역공인중개사", rep.realtorName)
        assertEquals(2, rep.sameAddrCnt)
        assertEquals("12억 3,000", rep.sameAddrMinPrc)
        assertEquals("12억 5,000", rep.sameAddrMaxPrc)
        assertEquals(listOf("역세권", "올수리"), rep.tagList)

        // 중복 묶음에서 펼쳐진 두 번째 중개사 매물은 대표 매물의 동·평형·층·향을 상속해야 합니다.
        val dupChild = page.articles[1]
        assertEquals("2612345699", dupChild.articleNo)
        assertEquals("101동", dupChild.buildingName)
        assertEquals("15/32", dupChild.floorInfo)
        assertEquals("남서향", dupChild.direction)
        assertEquals("2", dupChild.areaNo)
        assertEquals(123000L, dupChild.priceManwon)
        assertEquals("플랫폼공인중개사", dupChild.realtorName)
        assertEquals("20261224", dupChild.articleConfirmYmd)

        // 월세(B2)는 원 → 만원 변환 및 보증금/월세 분리 검증
        val rent = page.articles[2]
        assertEquals("2612349900", rent.articleNo)
        assertEquals("B2", rent.tradeTypeCode)
        assertEquals("월세", rent.tradeTypeName)
        assertEquals("108동", rent.buildingName)
        assertEquals("남향", rent.direction)
        assertEquals(10000L, rent.priceManwon)
        assertEquals(180L, rent.rentPriceManwon)
        assertEquals("180", rent.rentPrc)
    }

    @Test
    fun parseFinRealTransactions_convertsWonSkipsNaverReportDateAndTracksCancelled() {
        val pyeong = sampleOverview().pyeongList[1]
        val dealJson = JSONObject(
            """
            {
              "isSuccess": true,
              "result": {
                "hasNextPage": true,
                "list": [
                  {
                    "tradeDate": "2026-11-20",
                    "floor": 18,
                    "dealPrice": 1245000000,
                    "isDelete": false,
                    "tradeCategory": "중개거래",
                    "registrationDate": "2026-11-25"
                  },
                  {
                    "tradeDate": "2026-10-05",
                    "floor": 7,
                    "dealPrice": 1190000000,
                    "isDelete": true,
                    "tradeCategory": "직거래"
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val dealPage = NaverLandResponseParser.parseFinRealTransactions(dealJson, pyeong, "A1", "매매")
        assertTrue(dealPage.hasNextPage)
        assertEquals(2, dealPage.items.size)

        val first = dealPage.items[0]
        assertEquals(2026, first.tradeYear)
        assertEquals(11, first.tradeMonth)
        assertEquals(20, first.tradeDate)
        assertEquals("18층", first.floor)
        assertEquals(124500L, first.dealPriceManwon)
        assertEquals("12억 4,500", first.formattedPrice)
        assertEquals("중개거래", first.tradeTypeDetail)
        assertFalse(first.isCancelled)
        // fin.land 의 registrationDate 는 실거래 신고일이므로 등기일로 채워지지 않아야 합니다.
        assertEquals("", first.registrationDate)

        val cancelled = dealPage.items[1]
        assertTrue(cancelled.isCancelled)
        assertEquals("직거래", cancelled.tradeTypeDetail)

        val rentJson = JSONObject(
            """
            {
              "isSuccess": true,
              "result": {
                "hasNextPage": false,
                "list": [
                  {
                    "tradeDate": "2026-12-01",
                    "floor": 12,
                    "deposit": 150000000,
                    "monthlyRent": 1650000,
                    "isDelete": false
                  }
                ]
              }
            }
            """.trimIndent()
        )
        val rentPage = NaverLandResponseParser.parseFinRealTransactions(rentJson, pyeong, "B2", "월세")
        assertFalse(rentPage.hasNextPage)
        assertEquals(1, rentPage.items.size)
        assertEquals(15000L, rentPage.items[0].dealPriceManwon)
        assertEquals(165L, rentPage.items[0].monthlyRentManwon)
        assertEquals("1억 5,000/165", rentPage.items[0].formattedPrice)
    }

    @Test
    fun parseFinDeclaredValue_convertsPyeongRangeToManwon() {
        val pyeong = sampleOverview().pyeongList[1]
        val json = JSONObject(
            """
            {
              "isSuccess": true,
              "result": {
                "baseDate": "2026-01-01",
                "minPrice": 612000000,
                "maxPrice": 745000000
              }
            }
            """.trimIndent()
        )

        val item = NaverLandResponseParser.parseFinDeclaredValue(json, pyeong)
        assertNotNull(item)
        assertEquals(2026, item!!.baseYear)
        assertEquals("2", item.areaNo)
        assertEquals("114A㎡", item.areaName)
        assertEquals("단지 전체", item.dongName)
        assertEquals("최고가 기준", item.hoName)
        assertEquals(61200L, item.minOfficialPriceManwon)
        assertEquals(74500L, item.maxOfficialPriceManwon)
        assertEquals(74500L, item.officialPriceManwon)
        assertEquals("7억 4,500", item.formattedPrice)

        val emptyJson = JSONObject("""{"isSuccess":true,"result":{}}""")
        assertNull(NaverLandResponseParser.parseFinDeclaredValue(emptyJson, pyeong))
    }
}
