package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.remote.SampleComplexCatalog
import com.naverland.tracker.data.remote.dto.RemoteArticleItem
import com.naverland.tracker.util.ArticleIdentityMatcher
import com.naverland.tracker.util.NaverLandUrlParser
import com.naverland.tracker.util.PriceParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NaverLandParserAndCatalogTest {

    @Test
    fun parseNaverLandComplexUrl_extractsComplexNoAndParams() {
        val url = "https://new.land.naver.com/complexes/162257?ms=2AAHrA,3zn7tj,17&a=APT:PRE:ABYG:JGC&e=RETAIL"
        val parsed = NaverLandUrlParser.parseInput(url)
        assertEquals("162257", parsed.complexNo)
        assertEquals("APT:PRE:ABYG:JGC", parsed.realEstateType)
        assertEquals("RETAIL", parsed.priceType)
        assertNull(parsed.searchKeyword)
    }

    @Test
    fun parseFinLandComplexUrl_supportsPathAndComplexNumberParam() {
        val finPathUrl = "https://fin.land.naver.com/complexes/162257?tab=article"
        val parsedPath = NaverLandUrlParser.parseInput(finPathUrl)
        assertEquals("162257", parsedPath.complexNo)
        assertNull(parsedPath.searchKeyword)

        val finQueryUrl = "https://fin.land.naver.com/map?complexNumber=104358&tradeType=A1"
        val parsedQuery = NaverLandUrlParser.parseInput(finQueryUrl)
        assertEquals("104358", parsedQuery.complexNo)

        assertEquals(
            "https://fin.land.naver.com/complexes/162257",
            NaverLandUrlParser.buildComplexWebUrl("162257")
        )
    }

    @Test
    fun parseDirectComplexNoAndKeyword_worksCorrectly() {
        val byNo = NaverLandUrlParser.parseInput("162257")
        assertEquals("162257", byNo.complexNo)

        val byKeyword = NaverLandUrlParser.parseInput("e편한세상구성역플랫폼시티")
        assertNull(byKeyword.complexNo)
        assertEquals("e편한세상구성역플랫폼시티", byKeyword.searchKeyword)
    }

    @Test
    fun priceParser_convertsManwonAccurately() {
        assertEquals(125000L, PriceParser.parseToManwon("12억 5,000"))
        assertEquals(110000L, PriceParser.parseToManwon("11억"))
        assertEquals(8500L, PriceParser.parseToManwon("8,500"))
        assertEquals("12억 5,000", PriceParser.formatManwon(125000L))
        assertEquals("12.5억", PriceParser.formatShortEok(125000L))
    }

    @Test
    fun articleIdentityMatcher_detectsRelistedArticlesAndDisambiguatesVagueFloors() {
        val bundle = SampleComplexCatalog.buildFallbackBundle("162257")
        val (_, yesterdayArticles) =
            SampleComplexCatalog.generateInitialHistoricalSnapshots("162257", bundle)

        val output = ArticleIdentityMatcher.matchArticles(
            complexNo = "162257",
            todayStr = "2026-11-10",
            currentItems = bundle.articles,
            previousActiveArticles = yesterdayArticles,
            isFirstSnapshot = false
        )

        // 1. 삭제 후 매물번호가 바뀌고 가격이 인하된 매물 (#261088777 -> #261100301) 식별 검증
        val relistedDown = output.activeResults.find { it.item.articleNo == "261100301" }
        assertNotNull(relistedDown)
        assertEquals(ArticleSnapshotEntity.CHANGE_RELISTED_PRICE_DOWN, relistedDown!!.changeStatus)
        assertEquals("261088777", relistedDown.previousArticleNo)
        assertEquals(-1500L, relistedDown.priceDiffManwon)

        // 2. 비노출 '중/32' 층수이지만 동일 중개사·동일 세대 특성으로 재등록된 매물 (#261077555 -> #261100201) 식별 검증
        val relistedVagueFloor = output.activeResults.find { it.item.articleNo == "261100201" }
        assertNotNull(relistedVagueFloor)
        assertEquals(ArticleSnapshotEntity.CHANGE_RELISTED, relistedVagueFloor!!.changeStatus)
        assertEquals("261077555", relistedVagueFloor.previousArticleNo)

        // 3. 동일 108동 84A㎡ '중/35' 남향이지만 서로 다른 세대(공실 올확장 #261100302 vs 세입자 기본상태 #261100310)가
        // 동일 매물로 오인되지 않고 별개의 매물로 정확히 분리 인식되는지 검증
        val unitA = output.activeResults.find { it.item.articleNo == "261100302" }
        val unitB = output.activeResults.find { it.item.articleNo == "261100310" }
        assertNotNull(unitA)
        assertNotNull(unitB)
        assertNotEquals(unitA!!.propertyUid, unitB!!.propertyUid)
        assertEquals(ArticleSnapshotEntity.CHANGE_UNCHANGED, unitA.changeStatus)
        assertEquals(ArticleSnapshotEntity.CHANGE_NEW, unitB.changeStatus)
        assertTrue(unitA.floorClusterLabel.contains("개별매물 #1"))
        assertTrue(unitB.floorClusterLabel.contains("개별매물 #2"))
    }

    @Test
    fun articleIdentityMatcher_preventsFalseMergeWhenVagueFloorRemovedAndDifferentUnitAppears() {
        // 어제 108동 84A㎡ 중/35 '공실 올확장 즉시입주' 매물이 삭제되고,
        // 오늘 108동 84A㎡ 중/35 '세입자 만기협의 비확장 기본상태' 다른 집 매물이 올라온 경우
        // 절대 재등록(동일 매물)으로 오인하지 않고 순수 신규(NEW) + 기존 매물 삭제(REMOVED)로 분리해야 함!
        val yesterdayVagueUnit = ArticleSnapshotEntity(
            complexNo = "162257",
            date = "2026-11-09",
            articleNo = "111111",
            articleName = "e편한세상구성역플랫폼시티",
            tradeTypeCode = "A1",
            tradeTypeName = "매매",
            areaNo = "4",
            areaName = "84A㎡",
            supplyArea = 112.6,
            exclusiveArea = 84.97,
            buildingName = "108동",
            floorInfo = "중/35",
            direction = "남향",
            dealOrWarrantPrc = "12억 3,000",
            priceManwon = 123000L,
            articleFeatureDesc = "공실 즉시입주 가능, 전실 올확장 풀리모델링 완료",
            tagListText = "공실,올확장",
            realtorName = "A공인중개사"
        )

        val todayDifferentVagueUnit = RemoteArticleItem(
            articleNo = "222222",
            articleName = "e편한세상구성역플랫폼시티",
            tradeTypeCode = "A1",
            tradeTypeName = "매매",
            areaNo = "4",
            areaName = "84A㎡",
            supplyArea = 112.6,
            exclusiveArea = 84.97,
            buildingName = "108동",
            floorInfo = "중/35",
            direction = "남향",
            dealOrWarrantPrc = "11억 4,000",
            priceManwon = 114000L,
            rentPrc = "",
            rentPriceManwon = 0L,
            articleConfirmYmd = "20261110",
            articleFeatureDesc = "세입자 거주중 전세안고 갭투자, 비확장 기본상태 급매",
            tagList = listOf("갭투자", "세입자"),
            realtorName = "B공인중개사",
            sameAddrCnt = 1,
            sameAddrMaxPrc = "11억 4,000",
            sameAddrMinPrc = "11억 4,000"
        )

        val output = ArticleIdentityMatcher.matchArticles(
            complexNo = "162257",
            todayStr = "2026-11-10",
            currentItems = listOf(todayDifferentVagueUnit),
            previousActiveArticles = listOf(yesterdayVagueUnit),
            isFirstSnapshot = false
        )

        assertEquals(1, output.activeResults.size)
        assertEquals(ArticleSnapshotEntity.CHANGE_NEW, output.activeResults[0].changeStatus)
        assertFalse(output.activeResults[0].isExactFloor)
        assertEquals(1, output.stillRemovedEntities.size)
        assertEquals("111111", output.stillRemovedEntities[0].articleNo)
    }
}
