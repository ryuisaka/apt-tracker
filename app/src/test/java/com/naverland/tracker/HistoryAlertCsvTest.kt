package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ArticleSnapshotEntity
import com.naverland.tracker.data.local.entity.DailySnapshotEntity
import com.naverland.tracker.util.AlertSettings
import com.naverland.tracker.util.CsvExporter
import com.naverland.tracker.util.ListingAlert
import com.naverland.tracker.util.ListingAlertEvaluator
import com.naverland.tracker.util.ListingUnit
import com.naverland.tracker.util.UnitHistoryBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 세대별 호가 이력, 변동 알림 조건, CSV 내보내기 검증. 값은 모두 테스트용 가상 데이터입니다. */
class HistoryAlertCsvTest {

    private fun row(
        date: String,
        articleNo: String,
        price: Long,
        status: String = ArticleSnapshotEntity.CHANGE_UNCHANGED,
        unitId: String = "U1",
        trade: String = "A1",
        rent: Long = 0L,
        realtor: String = "가공인",
        diff: Long = 0L,
        desc: String = ""
    ) = ArticleSnapshotEntity(
        complexNo = "999001",
        date = date,
        articleNo = articleNo,
        unitId = unitId,
        articleName = "테스트단지",
        tradeTypeCode = trade,
        tradeTypeName = when (trade) {
            "A1" -> "매매"
            "B1" -> "전세"
            else -> "월세"
        },
        areaNo = "1",
        areaName = "84A㎡",
        exclusiveArea = 84.9,
        buildingName = "101동",
        floorInfo = "10/20",
        direction = "남향",
        priceManwon = price,
        rentPriceManwon = rent,
        realtorName = realtor,
        articleFeatureDesc = desc,
        changeStatus = status,
        priceDiffManwon = diff
    )

    @Test
    fun unitHistory_tracksLowestAskAcrossDaysAndBrokers() {
        val history = UnitHistoryBuilder.build(
            listOf(
                row("2026-11-08", "1001", 120000L),
                // 둘째 날: 다른 중개사가 더 낮은 호가로 광고 추가
                row("2026-11-09", "1001", 120000L),
                row("2026-11-09", "1002", 118000L, status = ArticleSnapshotEntity.CHANGE_AD_ADDED, realtor = "나공인"),
                // 셋째 날: 한 곳이 광고를 내렸지만(기록만 남음) 세대는 계속 노출
                row("2026-11-10", "1002", 118000L, realtor = "나공인"),
                row("2026-11-10", "1001", 120000L, status = ArticleSnapshotEntity.CHANGE_AD_WITHDRAWN),
                // 넷째 날: 세대 종료
                row("2026-11-11", "1002", 118000L, status = ArticleSnapshotEntity.CHANGE_REMOVED, realtor = "나공인")
            )
        )

        assertEquals(listOf("2026-11-08", "2026-11-09", "2026-11-10", "2026-11-11"), history.map { it.date })

        assertEquals(120000L, history[0].minPriceManwon)
        assertEquals(0L, history[0].diffFromPreviousManwon)

        assertEquals(118000L, history[1].minPriceManwon)
        assertEquals(120000L, history[1].maxPriceManwon)
        assertEquals(2, history[1].adCount)
        assertEquals(-2000L, history[1].diffFromPreviousManwon)

        assertEquals("광고 내림 기록은 노출 광고 수에 넣지 않음", 1, history[2].adCount)
        assertEquals(0L, history[2].diffFromPreviousManwon)

        assertFalse(history[3].isListed)
    }

    @Test
    fun alerts_followEventSwitchesTradeFilterAndPriceCeiling() {
        val units = ListingUnit.fromArticles(
            listOf(
                row("2026-11-10", "1", 110000L, status = ArticleSnapshotEntity.CHANGE_NEW, unitId = "A"),
                row("2026-11-10", "2", 130000L, status = ArticleSnapshotEntity.CHANGE_NEW, unitId = "B"),
                row("2026-11-10", "3", 115000L, status = ArticleSnapshotEntity.CHANGE_PRICE_DOWN, unitId = "C", diff = -2000L),
                row("2026-11-10", "4", 60000L, status = ArticleSnapshotEntity.CHANGE_NEW, unitId = "D", trade = "B1"),
                row("2026-11-10", "5", 100000L, status = ArticleSnapshotEntity.CHANGE_REMOVED, unitId = "E"),
                row("2026-11-10", "6", 125000L, unitId = "F")
            )
        )

        // 기본값: 신규 + 인하, 종료는 알리지 않음
        val defaults = ListingAlertEvaluator.evaluate(units, AlertSettings())
        assertEquals(3, defaults.count { it.kind == ListingAlert.Kind.NEW })
        assertEquals(1, defaults.count { it.kind == ListingAlert.Kind.PRICE_DOWN })
        assertEquals(0, defaults.count { it.kind == ListingAlert.Kind.REMOVED })
        assertTrue(defaults.first { it.kind == ListingAlert.Kind.PRICE_DOWN }.text.contains("▼2,000만"))

        // 매매만 + 12억 이하: 13억 신규(B)와 전세 신규(D)는 제외
        val filtered = ListingAlertEvaluator.evaluate(
            units,
            AlertSettings(tradeTypes = setOf("A1"), maxDealPriceManwon = 120000L)
        )
        assertEquals(2, filtered.size)
        assertEquals(1, filtered.count { it.kind == ListingAlert.Kind.NEW })

        // 종료만 켠 경우
        val removedOnly = ListingAlertEvaluator.evaluate(
            units,
            AlertSettings(notifyNewListing = false, notifyPriceDown = false, notifyRemoved = true)
        )
        assertEquals(listOf(ListingAlert.Kind.REMOVED), removedOnly.map { it.kind })

        // 모두 끄면 알림 없음
        assertTrue(
            ListingAlertEvaluator.evaluate(
                units,
                AlertSettings(notifyNewListing = false, notifyPriceDown = false, notifyRemoved = false)
            ).isEmpty()
        )
    }

    @Test
    fun csv_escapesSpecialCharactersAndKeepsOneLinePerRecord() {
        assertEquals("plain", CsvExporter.escape("plain"))
        assertEquals("\"a,b\"", CsvExporter.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvExporter.escape("say \"hi\""))

        val csv = CsvExporter.articleSnapshotsCsv(
            listOf(
                row("2026-11-10", "2", 120000L, desc = "남향, 올수리 \"급매\""),
                row("2026-11-09", "1", 121000L, status = ArticleSnapshotEntity.CHANGE_NEW)
            )
        )
        val lines = csv.trimEnd().split("\r\n")
        assertEquals("머리글 + 2건", 3, lines.size)
        assertTrue(lines[0].startsWith("날짜,세대ID,매물번호,상태"))
        assertTrue("날짜순 정렬", lines[1].startsWith("2026-11-09,U1,1,신규"))
        assertTrue(lines[2].endsWith("\"남향, 올수리 \"\"급매\"\"\""))

        val daily = CsvExporter.dailySnapshotsCsv(
            listOf(
                DailySnapshotEntity(complexNo = "999001", date = "2026-11-10", areaNo = "1", areaName = "84A㎡", dealCount = 3),
                DailySnapshotEntity(complexNo = "999001", date = "2026-11-10", areaNo = "ALL", areaName = "전체", dealCount = 5, totalAdCount = 9)
            )
        )
        val dailyLines = daily.trimEnd().split("\r\n")
        assertEquals(3, dailyLines.size)
        assertTrue("같은 날짜에서는 전체 집계가 먼저", dailyLines[1].startsWith("2026-11-10,전체,5,0,0,9"))
    }

    @Test
    fun csv_writtenDayByDay_equalsTheWholeExport() {
        val day1 = listOf(
            row("2026-11-09", "2", 120000L, unitId = "U2"),
            row("2026-11-09", "1", 121000L, unitId = "U1", desc = "남향, 올수리")
        )
        val day2 = listOf(
            row("2026-11-10", "3", 99000L, unitId = "U3", status = ArticleSnapshotEntity.CHANGE_NEW),
            row("2026-11-10", "1", 120000L, unitId = "U1", status = ArticleSnapshotEntity.CHANGE_PRICE_DOWN, diff = -1000L)
        )

        // 내보내기는 머리글을 쓴 뒤 하루치씩 본문을 이어 씁니다. 결과는 한 번에 만든 것과 같아야 합니다.
        val pieceByPiece = CsvExporter.articleSnapshotsHeader() +
            CsvExporter.articleSnapshotRows(day1) +
            CsvExporter.articleSnapshotRows(day2)

        assertEquals(CsvExporter.articleSnapshotsCsv(day2 + day1), pieceByPiece)
        assertEquals("머리글 + 4건", 5, pieceByPiece.trimEnd().split("\r\n").size)
        assertEquals("", CsvExporter.articleSnapshotRows(emptyList()))
    }

    @Test
    fun csv_keepsFormulaLikeTextAsTextButLeavesNumbersAlone() {
        assertEquals("'=급매= 올수리", CsvExporter.neutralizeFormula("=급매= 올수리"))
        assertEquals("'-입주협의-", CsvExporter.neutralizeFormula("-입주협의-"))
        assertEquals("'+확장", CsvExporter.neutralizeFormula("+확장"))
        assertEquals("'@문의", CsvExporter.neutralizeFormula("@문의"))
        assertEquals("남향 올수리", CsvExporter.neutralizeFormula("남향 올수리"))
        assertEquals("", CsvExporter.neutralizeFormula(""))

        val csv = CsvExporter.articleSnapshotsCsv(
            listOf(
                row(
                    "2026-11-10", "1", 118000L,
                    status = ArticleSnapshotEntity.CHANGE_PRICE_DOWN,
                    diff = -2000L,
                    desc = "=급매=, 올수리"
                )
            )
        )
        val line = csv.trimEnd().split("\r\n")[1]
        assertTrue("설명은 글자로 보호", line.endsWith("\"'=급매=, 올수리\""))
        assertTrue("음수 변동액은 숫자 그대로", line.contains(",-2000,"))
    }
}
