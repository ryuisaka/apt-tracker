package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.ComplexPyeongInfo
import com.naverland.tracker.data.local.entity.OfficialPriceEntity
import com.naverland.tracker.data.local.entity.RealTransactionEntity
import com.naverland.tracker.data.remote.MolitAptTradeParser
import com.naverland.tracker.data.remote.MolitTransactionEnricher
import com.naverland.tracker.data.remote.dto.RemoteComplexOverview
import com.naverland.tracker.data.remote.dto.RemoteRealTransactionItem
import com.naverland.tracker.util.KoreanLawdCodeResolver
import com.naverland.tracker.util.RealTransactionSummary
import com.naverland.tracker.util.RealTxListingMatcher
import com.naverland.tracker.util.RealTxVerificationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.YearMonth

class MolitAndVerificationTest {

    private val pyeong84A = ComplexPyeongInfo("1", "114A㎡", 114.42, 84.97, "34A평")
    private val pyeong84C = ComplexPyeongInfo("2", "114C㎡", 114.11, 84.94, "34C평")
    private val pyeongs = listOf(pyeong84A, pyeong84C)

    @Test
    fun `MolitAptTradeParser_handlesBothEncodedAndDecodedServiceKeysWithoutDoubleEncoding`() {
        val rawDecodingKey = "abc+def/123=="
        val alreadyEncodedKey = "abc%2Bdef%2F123%3D%3D"

        assertEquals(alreadyEncodedKey, MolitAptTradeParser.encodeServiceKey(rawDecodingKey))
        assertEquals(alreadyEncodedKey, MolitAptTradeParser.encodeServiceKey(alreadyEncodedKey))
        assertEquals(alreadyEncodedKey, MolitAptTradeParser.encodeServiceKey("serviceKey=$alreadyEncodedKey"))
    }

    @Test
    fun `MolitAptTradeParser_parsesDetailedXmlAndGatewayErrors`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <response>
              <header>
                <resultCode>000</resultCode>
                <resultMsg>OK</resultMsg>
              </header>
              <body>
                <items>
                  <item>
                    <sggCd>41463</sggCd>
                    <umdCd>11100</umdCd>
                    <umdNm>마북동</umdNm>
                    <jibun>643</jibun>
                    <bonbun>0643</bonbun>
                    <bubun>0000</bubun>
                    <roadNm>구성로</roadNm>
                    <roadNmBonbun>00070</roadNmBonbun>
                    <aptNm>이편한세상구성역플랫폼시티</aptNm>
                    <aptSeq>41463-1234</aptSeq>
                    <buildYear>2026</buildYear>
                    <excluUseAr>84.9712</excluUseAr>
                    <dealYear>2026</dealYear>
                    <dealMonth>6</dealMonth>
                    <dealDay>9</dealDay>
                    <dealAmount>144,500</dealAmount>
                    <floor>3</floor>
                    <aptDong>101</aptDong>
                    <rgstDate>26.08.25</rgstDate>
                    <dealingGbn>중개거래</dealingGbn>
                    <cdealType> </cdealType>
                    <cdealDay> </cdealDay>
                    <slerGbn>개인</slerGbn>
                    <buyerGbn>개인</buyerGbn>
                  </item>
                  <item>
                    <sggCd>41463</sggCd>
                    <umdCd>11100</umdCd>
                    <umdNm>마북동</umdNm>
                    <jibun>643</jibun>
                    <bonbun>0643</bonbun>
                    <bubun>0000</bubun>
                    <aptNm>이편한세상구성역플랫폼시티</aptNm>
                    <aptSeq>41463-1234</aptSeq>
                    <buildYear>2026</buildYear>
                    <excluUseAr>84.9712</excluUseAr>
                    <dealYear>2026</dealYear>
                    <dealMonth>6</dealMonth>
                    <dealDay>4</dealDay>
                    <dealAmount>144,500</dealAmount>
                    <floor>2</floor>
                    <aptDong> </aptDong>
                    <rgstDate> </rgstDate>
                    <dealingGbn>중개거래</dealingGbn>
                    <cdealType>O</cdealType>
                    <cdealDay>26.06.10</cdealDay>
                    <slerGbn>개인</slerGbn>
                    <buyerGbn>개인</buyerGbn>
                  </item>
                </items>
                <numOfRows>1000</numOfRows>
                <pageNo>1</pageNo>
                <totalCount>2</totalCount>
              </body>
            </response>
        """.trimIndent()

        val page = MolitAptTradeParser.parseResponse(xml)
        assertEquals(2, page.totalCount)
        assertEquals(2, page.items.size)

        val reg = page.items[0]
        assertEquals("101동", reg.aptDong)
        assertEquals("2026.08.25", reg.rgstDate)
        assertEquals(144500L, reg.dealAmountManwon)
        assertEquals("중개거래", reg.dealingGbn)
        assertFalse(reg.isCancelled)

        val cancelled = page.items[1]
        assertEquals("", cancelled.aptDong)
        assertTrue(cancelled.isCancelled)
        assertEquals("2026.06.10", cancelled.cancelDate)

        val gatewayErrXml = """
            <OpenAPI_ServiceResponse>
              <cmmMsgHeader>
                <errMsg>SERVICE ERROR</errMsg>
                <returnAuthMsg>SERVICE_KEY_IS_NOT_REGISTERED_ERROR</returnAuthMsg>
                <returnReasonCode>30</returnReasonCode>
              </cmmMsgHeader>
            </OpenAPI_ServiceResponse>
        """.trimIndent()
        try {
            MolitAptTradeParser.parseResponse(gatewayErrXml)
            fail("게이트웨이 인증 오류는 예외로 전달되어야 함")
        } catch (e: MolitAptTradeParser.MolitApiException) {
            assertEquals("30", e.code)
            assertTrue(e.message.contains("인증키"))
        }
    }

    @Test
    fun `KoreanLawdCodeResolver_resolvesCortarNoAndFallbackAddresses`() {
        val byCode = KoreanLawdCodeResolver.resolve("4146311100", "경기도 용인시 기흥구 마북동")
        assertNotNull(byCode)
        assertEquals("41463", byCode!!.lawdCd)
        assertEquals("11100", byCode.umdCd)
        assertEquals("마북동", byCode.umdName)

        val byAddr = KoreanLawdCodeResolver.resolve("", "경기도 용인시 기흥구 마북동")
        assertNotNull(byAddr)
        assertEquals("41463", byAddr!!.lawdCd)
        assertEquals("마북동", byAddr.umdName)

        val hwaseong2026 = KoreanLawdCodeResolver.resolve("", "경기도 화성시 동탄구 오산동")
        assertNotNull(hwaseong2026)
        assertEquals("41597", hwaseong2026!!.lawdCd)

        val jibun = KoreanLawdCodeResolver.parseJibun("643-2")
        assertEquals(KoreanLawdCodeResolver.JibunNumber(isSan = false, bonbun = 643, bubun = 2), jibun)

        val road = KoreanLawdCodeResolver.parseRoadAddress("경기도 용인시 기흥구 구성로 70")
        assertEquals(KoreanLawdCodeResolver.RoadNumber(roadName = "구성로", bonbun = 70, bubun = 0), road)
    }

    @Test
    fun `MolitTransactionEnricher_pairsRegisteredAndCancelledDealsAndCarriesForwardHistory`() {
        val overview = RemoteComplexOverview(
            complexNo = "162257",
            complexName = "e편한세상구성역플랫폼시티",
            cortarAddress = "경기도 용인시 기흥구 마북동",
            cortarNo = "4146311100",
            detailAddress = "643",
            realEstateTypeName = "아파트",
            totalHouseholdCount = 999,
            totalDongCount = 12,
            useApproveYmd = "20260530",
            minSupplyArea = 84.0,
            maxSupplyArea = 114.42,
            pyeongList = pyeongs
        )

        // 같은 날(2026.06.04) 같은 층(2층) 같은 가격(14억 4,500)의 재작성(1건 취소 + 1건 등기 완료) + 과거 2024년 거래 1건
        val naverList = listOf(
            RemoteRealTransactionItem(
                tradeTypeCode = "A1",
                tradeTypeName = "매매",
                areaNo = "1",
                areaName = "114A㎡",
                exclusiveArea = 84.97,
                tradeYear = 2026,
                tradeMonth = 6,
                tradeDate = 4,
                dealPriceManwon = 144500L,
                monthlyRentManwon = 0L,
                formattedPrice = "14억 4,500",
                floor = "2층",
                tradeTypeDetail = ""
            ),
            RemoteRealTransactionItem(
                tradeTypeCode = "A1",
                tradeTypeName = "매매",
                areaNo = "1",
                areaName = "114A㎡",
                exclusiveArea = 84.97,
                tradeYear = 2024,
                tradeMonth = 3,
                tradeDate = 15,
                dealPriceManwon = 128000L,
                monthlyRentManwon = 0L,
                formattedPrice = "12억 8,000",
                floor = "11층",
                tradeTypeDetail = ""
            )
        )

        val existingDb = listOf(
            RealTransactionEntity(
                id = 10L,
                complexNo = "162257",
                tradeTypeCode = "A1",
                tradeTypeName = "매매",
                areaNo = "1",
                areaName = "114A㎡",
                exclusiveArea = 84.97,
                buildingName = "105동",
                tradeYear = 2024,
                tradeMonth = 3,
                tradeDate = 15,
                formattedDate = "2024.03.15",
                dealPriceManwon = 128000L,
                monthlyRentManwon = 0L,
                formattedPrice = "12억 8,000",
                floor = "11층",
                tradeTypeDetail = "중개거래",
                registrationDate = "2024.05.10"
            )
        )

        val targetMonths = MolitTransactionEnricher.selectTargetMonths(
            naverTransactions = naverList,
            existingDbTransactions = existingDb,
            todayYearMonth = YearMonth.of(2026, 12),
            forceFullRefresh = false
        )
        // 2024-03은 이미 등기 정보가 DB에 있으므로 재조회 대상에서 제외되고 2026-06만 조회
        assertEquals(listOf(YearMonth.of(2026, 6)), targetMonths)

        val molitXml = """
            <response>
              <header><resultCode>000</resultCode></header>
              <body>
                <items>
                  <item>
                    <sggCd>41463</sggCd><umdCd>11100</umdCd><umdNm>마북동</umdNm>
                    <jibun>643</jibun><bonbun>0643</bonbun><bubun>0000</bubun>
                    <aptNm>이편한세상구성역플랫폼시티</aptNm><aptSeq>41463-1234</aptSeq>
                    <buildYear>2026</buildYear><excluUseAr>84.97</excluUseAr>
                    <dealYear>2026</dealYear><dealMonth>6</dealMonth><dealDay>4</dealDay>
                    <dealAmount>144,500</dealAmount><floor>2</floor>
                    <aptDong>101</aptDong><rgstDate>26.08.01</rgstDate>
                    <dealingGbn>중개거래</dealingGbn><cdealType> </cdealType><cdealDay> </cdealDay>
                    <slerGbn>개인</slerGbn><buyerGbn>개인</buyerGbn>
                  </item>
                  <item>
                    <sggCd>41463</sggCd><umdCd>11100</umdCd><umdNm>마북동</umdNm>
                    <jibun>643</jibun><bonbun>0643</bonbun><bubun>0000</bubun>
                    <aptNm>이편한세상구성역플랫폼시티</aptNm><aptSeq>41463-1234</aptSeq>
                    <buildYear>2026</buildYear><excluUseAr>84.97</excluUseAr>
                    <dealYear>2026</dealYear><dealMonth>6</dealMonth><dealDay>4</dealDay>
                    <dealAmount>144,500</dealAmount><floor>2</floor>
                    <aptDong> </aptDong><rgstDate> </rgstDate>
                    <dealingGbn>중개거래</dealingGbn><cdealType>O</cdealType><cdealDay>26.06.05</cdealDay>
                    <slerGbn>개인</slerGbn><buyerGbn>개인</buyerGbn>
                  </item>
                </items>
                <totalCount>2</totalCount><pageNo>1</pageNo><numOfRows>1000</numOfRows>
              </body>
            </response>
        """.trimIndent()
        val molitItems = MolitAptTradeParser.parseResponse(molitXml).items

        val outcome = MolitTransactionEnricher.enrich(
            overview = overview,
            naverTransactions = naverList,
            molitByMonth = mapOf(YearMonth.of(2026, 6) to molitItems),
            existingDbTransactions = existingDb
        )

        // 유효 거래 2건(2026-06-04 등기 + 2024-03-15 승계) + 보강된 해제 거래 1건 = 총 3건
        assertEquals(3, outcome.items.size)
        assertEquals(1, outcome.addedCancelledCount)

        val active2026 = outcome.items.first { it.tradeYear == 2026 && !it.isCancelled }
        assertEquals("101동", active2026.buildingName)
        assertEquals("2026.08.01", active2026.registrationDate)
        assertEquals("중개거래", active2026.tradeTypeDetail)

        val cancelled2026 = outcome.items.first { it.tradeYear == 2026 && it.isCancelled }
        assertEquals("2026.06.05", cancelled2026.cancelDate)

        val carried2024 = outcome.items.first { it.tradeYear == 2024 }
        assertEquals("105동", carried2024.buildingName)
        assertEquals("2024.05.10", carried2024.registrationDate)
    }

    @Test
    fun `RealTxVerificationEngine_pinsPreRegistrationInferenceAndAuditsAfterRegistrationWithHoEstimate`() {
        // 공시가격 동·호수 세대 지도:
        // 101동 3층에는 114A(areaNo=1)가 301호 단 1세대만 존재 -> 단일 호수 "301호" 정확 역산
        // 102동 3층에는 114A(areaNo=1)가 301호, 304호 2세대 존재 -> "301·304호 후보" 압축
        val officialPrices = listOf(
            officialPrice("101동", "301호", areaNo = "1", areaName = "114A㎡"),
            officialPrice("101동", "302호", areaNo = "2", areaName = "114C㎡"),
            officialPrice("102동", "301호", areaNo = "1", areaName = "114A㎡"),
            officialPrice("102동", "304호", areaNo = "1", areaName = "114A㎡")
        )

        // 종료 매물 이력: 101동 3/25층(호가 14.5억, 2026-06-09 종료), 102동 3/25층(호가 14.8억, 2026-06-07 종료)
        val removedArticles = listOf(
            removedArticle("A_101_3", "UNIT_101_3", "101동", "3/25", 145000L, "14억 5,000", "2026-06-09"),
            removedArticle("A_102_3", "UNIT_102_3", "102동", "3/25", 148000L, "14억 8,000", "2026-06-07")
        )
        val snapshotDates = listOf("2026-06-06", "2026-06-07", "2026-06-08", "2026-06-09", "2026-06-10")

        // 1단계: 미등기 시점(buildingName="", registrationDate="") 실거래 수집
        val unregisteredTx = RealTransactionEntity(
            id = 1L,
            complexNo = "162257",
            tradeTypeCode = "A1",
            tradeTypeName = "매매",
            areaNo = "1",
            areaName = "114A㎡",
            exclusiveArea = 84.97,
            buildingName = "",
            tradeYear = 2026,
            tradeMonth = 6,
            tradeDate = 9,
            formattedDate = "2026.06.09",
            dealPriceManwon = 144500L,
            monthlyRentManwon = 0L,
            formattedPrice = "14억 4,500",
            floor = "3층"
        )

        val preRegMatch = RealTxListingMatcher.matchAll(
            transactions = listOf(unregisteredTx),
            removedArticles = removedArticles,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            officialPrices = officialPrices,
            snapshotDates = snapshotDates
        )
        // 101동 3층이 호가(14.5억 vs 14.45억)와 종료 시점(당일 종료)에서 1순위, 102동 3층이 차순위 후보
        val match1 = preRegMatch.byTxKey[RealTxListingMatcher.transactionKey(unregisteredTx)]
        assertNotNull(match1)
        assertEquals("101동", match1!!.primary.unit.representative.buildingName)
        assertEquals(1, match1.alternatives.size)
        assertEquals("102동", match1.alternatives[0].unit.representative.buildingName)

        // 미등기 상태의 추론 결과를 박제
        val pins = RealTxVerificationEngine.collectInferencesToPin(
            transactions = listOf(unregisteredTx),
            matchingReport = preRegMatch,
            existingPins = emptyList(),
            pyeongs = pyeongs,
            nowMillis = 1000L
        )
        assertEquals(1, pins.size)
        assertEquals("101동", pins.single().primaryDong)

        // 2단계 A: 2개월 뒤 소유권 이전 등기 완료로 실제 동이 "101동"으로 공개된 경우 -> VERIFIED_PRIMARY_HIT + "301호" 단일 특정
        val registeredHitTx = unregisteredTx.copy(
            id = 2L,
            buildingName = "101동",
            registrationDate = "2026.08.25",
            tradeTypeDetail = "중개거래"
        )
        // 등기 완료 후에는 collectInferencesToPin 이 사후 정답으로 박제 레코드를 새로 만들거나 덮어쓰지 않아야 함
        val postRegMatchHit = RealTxListingMatcher.matchAll(
            transactions = listOf(registeredHitTx),
            removedArticles = removedArticles,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            officialPrices = officialPrices,
            snapshotDates = snapshotDates
        )
        assertTrue(
            RealTxVerificationEngine.collectInferencesToPin(
                transactions = listOf(registeredHitTx),
                matchingReport = postRegMatchHit,
                existingPins = emptyList(),
                pyeongs = pyeongs
            ).isEmpty()
        )

        val hitReport = RealTxVerificationEngine.evaluate(
            transactions = listOf(registeredHitTx),
            matchingReport = postRegMatchHit,
            pinnedInferences = pins,
            officialPrices = officialPrices,
            pyeongs = pyeongs
        )
        val hitInsight = hitReport.byTxKey[RealTxListingMatcher.transactionKey(registeredHitTx)]!!
        assertEquals(RealTxVerificationEngine.VerificationStatus.VERIFIED_PRIMARY_HIT, hitInsight.status)
        assertEquals("301호", hitInsight.hoEstimate.exactHo)
        assertEquals("301호", hitInsight.hoEstimate.compactLabel())
        assertEquals(
            RealTxVerificationEngine.VerificationStatus.VERIFIED_PRIMARY_HIT,
            hitReport.verifiedStatusByUnitId["UNIT_101_3"]
        )

        // 2단계 B: 만약 실제 등기 공개 동이 차순위 후보였던 "102동"인 경우 -> VERIFIED_ALT_HIT + "301·304호 후보"
        val registeredAltTx = registeredHitTx.copy(id = 3L, buildingName = "102동")
        val postRegMatchAlt = RealTxListingMatcher.matchAll(
            transactions = listOf(registeredAltTx),
            removedArticles = removedArticles,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            officialPrices = officialPrices,
            snapshotDates = snapshotDates
        )
        val altReport = RealTxVerificationEngine.evaluate(
            transactions = listOf(registeredAltTx),
            matchingReport = postRegMatchAlt,
            pinnedInferences = pins,
            officialPrices = officialPrices,
            pyeongs = pyeongs
        )
        val altInsight = altReport.byTxKey[RealTxListingMatcher.transactionKey(registeredAltTx)]!!
        assertEquals(RealTxVerificationEngine.VerificationStatus.VERIFIED_ALT_HIT, altInsight.status)
        assertNull(altInsight.hoEstimate.exactHo)
        assertEquals("301·304호 후보", altInsight.hoEstimate.compactLabel())

        // 2단계 C: 실제 등기 공개 동이 광고에 나온 적 없던 "109동"인 경우 -> VERIFIED_MISS
        val registeredMissTx = registeredHitTx.copy(id = 4L, buildingName = "109동")
        val postRegMatchMiss = RealTxListingMatcher.matchAll(
            transactions = listOf(registeredMissTx),
            removedArticles = removedArticles,
            latestArticles = emptyList(),
            pyeongs = pyeongs,
            officialPrices = officialPrices,
            snapshotDates = snapshotDates
        )
        val missReport = RealTxVerificationEngine.evaluate(
            transactions = listOf(registeredMissTx),
            matchingReport = postRegMatchMiss,
            pinnedInferences = pins,
            officialPrices = officialPrices,
            pyeongs = pyeongs
        )
        val missInsight = missReport.byTxKey[RealTxListingMatcher.transactionKey(registeredMissTx)]!!
        assertEquals(RealTxVerificationEngine.VerificationStatus.VERIFIED_MISS, missInsight.status)
    }

    @Test
    fun `CancelledTransactions_areExcludedFromSummaryAndListingMatching`() {
        val validTx = RealTransactionEntity(
            id = 1L,
            complexNo = "162257",
            tradeTypeCode = "A1",
            tradeTypeName = "매매",
            areaNo = "1",
            areaName = "114A㎡",
            exclusiveArea = 84.97,
            buildingName = "101동",
            tradeYear = 2026,
            tradeMonth = 6,
            tradeDate = 1,
            formattedDate = "2026.06.01",
            dealPriceManwon = 140000L,
            monthlyRentManwon = 0L,
            formattedPrice = "14억",
            floor = "5층",
            registrationDate = "2026.08.01",
            isCancelled = false
        )
        val cancelledHigherLatestTx = validTx.copy(
            id = 2L,
            buildingName = "",
            tradeDate = 15,
            formattedDate = "2026.06.15",
            dealPriceManwon = 190000L,
            formattedPrice = "19억",
            floor = "3층",
            registrationDate = "",
            isCancelled = true,
            cancelDate = "2026.06.20"
        )

        val summary = RealTransactionSummary.summarize(listOf(cancelledHigherLatestTx, validTx), "A1")
        assertEquals("취소된 신고가 거래는 최고가·최근가 요약에서 제외", "14억", summary.latestPriceText)
        assertEquals("14억", summary.maxPriceText)
        assertEquals("2026.06.01", summary.latestDateText)

        val removed = listOf(
            removedArticle("A_101_3", "UNIT_101_3", "101동", "3/25", 190000L, "19억", "2026-06-15")
        )
        val matchReport = RealTxListingMatcher.matchAll(
            transactions = listOf(cancelledHigherLatestTx),
            removedArticles = removed,
            latestArticles = emptyList(),
            pyeongs = pyeongs
        )
        assertTrue("취소된 거래는 종료 매물과 매칭하지 않음", matchReport.byTxKey.isEmpty())
    }

    private fun officialPrice(
        dong: String,
        ho: String,
        areaNo: String,
        areaName: String
    ) = OfficialPriceEntity(
        complexNo = "162257",
        baseYear = 2026,
        areaNo = areaNo,
        areaName = areaName,
        exclusiveArea = 84.97,
        dongName = dong,
        hoName = ho,
        officialPriceManwon = 90000L,
        minOfficialPriceManwon = 85000L,
        maxOfficialPriceManwon = 95000L,
        formattedPrice = "9억",
        yoyChangeRate = 3.5
    )

    private fun removedArticle(
        articleNo: String,
        unitId: String,
        dong: String,
        floorInfo: String,
        priceManwon: Long,
        priceText: String,
        removedDate: String
    ) = ArticleSnapshotEntity(
        date = removedDate,
        articleNo = articleNo,
        complexNo = "162257",
        unitId = unitId,
        articleName = "e편한세상구성역플랫폼시티",
        tradeTypeCode = "A1",
        tradeTypeName = "매매",
        areaName = "114A㎡",
        areaNo = "1",
        supplyArea = 114.42,
        exclusiveArea = 84.97,
        buildingName = dong,
        floorInfo = floorInfo,
        isExactFloor = true,
        floorClusterLabel = "",
        dealOrWarrantPrc = priceText,
        rentPrc = "",
        priceManwon = priceManwon,
        rentPriceManwon = 0L,
        direction = "남향",
        articleConfirmYmd = "20260520",
        articleFeatureDesc = "올수리",
        tagListText = "",
        realtorName = "테스트공인",
        changeStatus = ArticleSnapshotEntity.CHANGE_REMOVED,
        previousPriceManwon = priceManwon,
        priceDiffManwon = 0L,
        previousArticleNo = "",
        syncedAt = 1000L
    )
}
