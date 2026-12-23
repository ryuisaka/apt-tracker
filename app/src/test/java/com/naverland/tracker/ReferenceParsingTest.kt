package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.remote.JsonShape
import com.naverland.tracker.data.remote.NaverLandResponseParser
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 실거래가·공시가격 응답 해석과 응답 구조 요약 검증.
 */
class ReferenceParsingTest {

    private val pyeong = ComplexPyeongInfo("1", "84A㎡", 112.0, 84.9, "34평")
    private val overview = RemoteComplexOverview(
        complexNo = "162257",
        complexName = "테스트단지",
        cortarAddress = "경기도 용인시",
        realEstateTypeName = "아파트",
        totalHouseholdCount = 1000,
        totalDongCount = 10,
        useApproveYmd = "20230101",
        minSupplyArea = 84.0,
        maxSupplyArea = 112.0,
        pyeongList = listOf(pyeong)
    )

    @Test
    fun realTransactions_parsesActiveAndCancelledRowsAndSkipsUndated() {
        val json = JSONObject(
            """
            {
              "realPriceOnMonthList": [
                {
                  "tradeBaseYear": "2026",
                  "realPriceList": [
                    {"tradeYear":"2026","tradeMonth":10,"tradeDate":"27","dealPrice":120500,"floor":16,"deleteYn":"N","formattedPrice":"12억 500"},
                    {"tradeYear":"2026","tradeMonth":10,"tradeDate":"20","dealPrice":119000,"floor":9,"deleteYn":"Y"},
                    {"tradeYear":"2026","tradeMonth":10,"dealPrice":118000,"floor":3}
                  ]
                }
              ],
              "addedRowCount": 3,
              "totalRowCount": 3
            }
            """.trimIndent()
        )

        val rows = NaverLandResponseParser.parseRealTransactions(json, pyeong, "A1", "매매")

        assertEquals("날짜 없는 거래만 제외하고 취소 거래는 isCancelled=true 로 보존", 2, rows.size)
        val row = rows[0]
        assertEquals(2026, row.tradeYear)
        assertEquals(10, row.tradeMonth)
        assertEquals(27, row.tradeDate)
        assertEquals(120500L, row.dealPriceManwon)
        assertEquals("12억 500", row.formattedPrice)
        assertEquals("16층", row.floor)
        assertEquals("1", row.areaNo)
        assertFalse(row.isCancelled)

        val cancelledRow = rows[1]
        assertEquals(20, cancelledRow.tradeDate)
        assertEquals(119000L, cancelledRow.dealPriceManwon)
        assertTrue(cancelledRow.isCancelled)
    }

    @Test
    fun leaseTransactions_readDepositEvenWhenDealPriceIsZeroNullOrMissing() {
        // 전세 거래는 매매가 항목(dealPrice)이 0 이거나 비어서 옵니다. 값은 테스트용 가상 데이터입니다.
        val json = JSONObject(
            """
            {
              "realPriceOnMonthList": [
                {
                  "realPriceList": [
                    {"tradeYear":"2026","tradeMonth":11,"tradeDate":"18","dealPrice":0,"leasePrice":80000,"rentPrice":0,"floor":20,"formattedPrice":"8억"},
                    {"tradeYear":"2026","tradeMonth":11,"tradeDate":"13","dealPrice":null,"floor":16,"formattedPrice":"7억 5,000"},
                    {"tradeYear":"2026","tradeMonth":11,"tradeDate":"5","floor":16,"formattedPrice":"6억 6,150"}
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val rows = NaverLandResponseParser.parseRealTransactions(json, pyeong, "B1", "전세")

        assertEquals(listOf(80000L, 75000L, 66150L), rows.map { it.dealPriceManwon })
        assertEquals(listOf(0L, 0L, 0L), rows.map { it.monthlyRentManwon })
        assertEquals(listOf("8억", "7억 5,000", "6억 6,150"), rows.map { it.formattedPrice })
    }

    @Test
    fun monthlyRentTransactions_readDepositAndRent() {
        val json = JSONObject(
            """
            {
              "realPriceOnMonthList": [
                {
                  "realPriceList": [
                    {"tradeYear":"2026","tradeMonth":11,"tradeDate":"4","dealPrice":0,"rentPrice":100,"floor":1,"formattedPrice":"5억/100"},
                    {"tradeYear":"2026","tradeMonth":11,"tradeDate":"4","floor":28,"formattedPrice":"1억/130"}
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val rows = NaverLandResponseParser.parseRealTransactions(json, pyeong, "B2", "월세")

        assertEquals(listOf(50000L, 10000L), rows.map { it.dealPriceManwon })
        assertEquals(listOf(100L, 130L), rows.map { it.monthlyRentManwon })
    }

    @Test
    fun realTransactions_unexpectedShape_returnsEmptyAndShapeExplainsWhy() {
        val json = JSONObject("""{"chartData":{"xAxis":[1,2],"series":[{"name":"매매"}]},"isMore":false}""")

        assertTrue(NaverLandResponseParser.parseRealTransactions(json, pyeong, "A1", "매매").isEmpty())

        val shape = JsonShape.describe(json)
        assertTrue(shape, shape.contains("chartData:{xAxis:[값],series:[{name}]}"))
        assertTrue(shape.contains("isMore"))
        assertFalse("값은 노출하지 않음", shape.contains("매매"))
    }

    @Test
    fun buildingList_and_landPrice_parsesActualNaverFormat() {
        val dongListJson = JSONObject(
            """
            {
              "defaultDongNo": "1",
              "buildingList": [
                {"dongNo": "-1", "bildName": null},
                {"dongNo": "10", "bildName": "110"},
                {"dongNo": "1", "bildName": "101"},
                {"dongNo": "2", "bildName": "102동"}
              ]
            }
            """.trimIndent()
        )
        val dongs = NaverLandResponseParser.parseDongList(dongListJson)
        assertEquals(3, dongs.size)
        assertEquals("1", dongs[0].dongNo)
        assertEquals("101동", dongs[0].dongName)
        assertEquals("102동", dongs[1].dongName)
        assertEquals("110동", dongs[2].dongName)

        val landPriceJson = JSONObject(
            """
            {
              "dongNo": "1",
              "landPriceTotal": {
                "stdrYear": 2026,
                "landPriceFloors": [
                  {
                    "floor": 10,
                    "landPrices": [
                      {"hoNm": "1001", "hoFloor": 10, "price": 750000000, "prevPrice": 700000000, "stdYear": 2026, "totalArea": "112.0"}
                    ]
                  },
                  {
                    "floor": 1,
                    "landPrices": [
                      {"pilotiYn": "Y"},
                      {"hoNm": "201", "hoFloor": 2, "price": 734400000, "prevPrice": 680000000, "stdYear": 2026, "totalArea": "112.0"},
                      {"hoNm": "101", "hoFloor": 1, "price": "700000000", "prevPrice": "680000000", "stdYear": 2026, "totalArea": "112.0"}
                    ]
                  }
                ]
              },
              "landPriceColorSummary": {
                "colorCount": 2,
                "minLandPrice": 700000000,
                "maxLandPrice": 750000000
              }
            }
            """.trimIndent()
        )

        val prices = NaverLandResponseParser.parseOfficialPrices(landPriceJson, "101동", overview)
        assertEquals(3, prices.size)
        assertEquals(listOf("101호", "201호", "1001호"), prices.map { it.hoName })

        val first = prices[0]
        assertEquals(2026, first.baseYear)
        assertEquals("1", first.areaNo)
        assertEquals("84A㎡", first.areaName)
        assertEquals("101동", first.dongName)
        assertEquals("101호", first.hoName)
        assertEquals(70000L, first.officialPriceManwon)
        assertEquals(70000L, first.minOfficialPriceManwon)
        assertEquals(75000L, first.maxOfficialPriceManwon)
        assertEquals("7억", first.formattedPrice)
        assertEquals(2.9, first.yoyChangeRate, 0.01)

        val second = prices[1]
        assertEquals("201호", second.hoName)
        assertEquals(73440L, second.officialPriceManwon)
        assertEquals(8.0, second.yoyChangeRate, 0.01)
    }

    @Test
    fun detailOfficialPrices_parsesLandPriceMaxByPtpFallback() {
        val detailJson = JSONObject(
            """
            {
              "complexPyeongDetailList": [
                {
                  "pyeongNo": "1",
                  "pyeongName": "84A",
                  "exclusiveArea": "84.9",
                  "landPriceMaxByPtp": {
                    "maxPrice": "750000000",
                    "stdYmd": "20260101"
                  }
                }
              ]
            }
            """.trimIndent()
        )

        val prices = NaverLandResponseParser.parseDetailOfficialPrices(detailJson, overview)
        assertEquals(1, prices.size)
        val item = prices.single()
        assertEquals(2026, item.baseYear)
        assertEquals("1", item.areaNo)
        assertEquals("84A㎡", item.areaName)
        assertEquals(75000L, item.officialPriceManwon)
        assertEquals("7억 5,000", item.formattedPrice)
    }

    @Test
    fun officialPrices_prefersPyeongNoAndPyeongNameOverTotalAreaWhenSubtypesShareArea() {
        val multiTypeOverview = overview.copy(
            pyeongList = listOf(
                ComplexPyeongInfo("1", "81A㎡", 81.24, 59.88, "25평"),
                ComplexPyeongInfo("2", "82B㎡", 82.10, 59.94, "25평"),
                ComplexPyeongInfo("3", "81C㎡", 81.24, 59.88, "25평")
            )
        )
        val landPriceJson = JSONObject(
            """
            {
              "landPriceTotal": {
                "stdrYear": 2026,
                "landPriceFloors": [
                  {
                    "floor": 5,
                    "landPrices": [
                      {"hoNm": "501", "price": 620000000, "stdYear": 2026, "pyeongName": "81C", "totalArea": "81.24"},
                      {"hoNm": "502", "price": 630000000, "stdYear": 2026, "pyeongNo": "2", "totalArea": "59.94"}
                    ]
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val prices = NaverLandResponseParser.parseOfficialPrices(landPriceJson, "101동", multiTypeOverview)
        assertEquals(2, prices.size)
        assertEquals("3", prices[0].areaNo)
        assertEquals("81C㎡", prices[0].areaName)
        assertEquals("2", prices[1].areaNo)
        assertEquals("82B㎡", prices[1].areaName)
    }
}
