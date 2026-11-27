package com.naverland.tracker

import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.remote.ReferenceReport
import com.naverland.tracker.data.repository.ReferenceSyncPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 부가 정보(실거래가·공시가격) 수집 결과 문장의 해석과, 다시 받을지 판단하는 규칙 검증. */
class ReferenceSyncPolicyTest {

    private val minute = 60L * 1000
    private val hour = 60 * minute
    private val now = 1_800_000_000_000L

    private fun complex(report: String, referenceSyncedAgoMs: Long) = ComplexEntity(
        complexNo = "999001",
        complexName = "테스트단지",
        lastReferenceSyncedAt = now - referenceSyncedAgoMs,
        referenceSyncReport = report
    )

    private val complete = listOf(
        ReferenceReport.collected("실거래가", 120),
        ReferenceReport.collected("공시가격", 2400)
    ).joinToString("\n")

    @Test
    fun countsEndingInZero_areNotMistakenForEmptyResults() {
        // "120건", "2400건"에는 "0건"이라는 글자가 들어 있지만 0건이 아님
        assertFalse(ReferenceReport.isIncomplete(complete))
        assertFalse(ReferenceReport.isEmpty(ReferenceReport.collected("실거래가", 10)))
        assertFalse(ReferenceReport.isFailed(ReferenceReport.collected("실거래가", 10)))
    }

    @Test
    fun collectedResultWithScopeNote_isStillComplete() {
        val partialScope = ReferenceReport.collected("공시가격", 3200, "84개 동 중 40개 동")

        assertEquals("공시가격 3200건 수집 (84개 동 중 40개 동)", partialScope)
        assertFalse(ReferenceReport.isEmpty(partialScope))
        assertFalse(ReferenceReport.isFailed(partialScope))
        assertFalse(ReferenceReport.isIncomplete(ReferenceReport.collected("실거래가", 447) + "\n" + partialScope))
    }

    @Test
    fun emptyFailedAndMissingResults_areIncomplete() {
        val empty = ReferenceReport.empty("공시가격", "{buildingList:[{dongNo}]}")
        val failed = ReferenceReport.failed("공시가격", "네이버 부동산이 요청을 일시 제한했습니다 (HTTP 429)")

        assertTrue(ReferenceReport.isEmpty(empty))
        assertTrue(ReferenceReport.isFailed(failed))
        assertTrue(ReferenceReport.isIncomplete(ReferenceReport.collected("실거래가", 447) + "\n" + empty))
        assertTrue(ReferenceReport.isIncomplete(ReferenceReport.collected("실거래가", 447) + "\n" + failed))
        assertTrue("한 번도 수집하지 않은 상태", ReferenceReport.isIncomplete(""))

        assertEquals("공시가격 0건", ReferenceReport.headline(empty))
        assertEquals("공시가격 수집 실패", ReferenceReport.headline(failed))
    }

    @Test
    fun completeResult_isRefetchedOnlyAfterDailyInterval() {
        assertFalse(ReferenceSyncPolicy.shouldFetch(false, complex(complete, 5 * minute), now))
        assertFalse(ReferenceSyncPolicy.shouldFetch(false, complex(complete, 19 * hour), now))
        assertTrue(ReferenceSyncPolicy.shouldFetch(false, complex(complete, 20 * hour), now))
    }

    @Test
    fun incompleteResult_isRetriedEarlierButNotOnEverySync() {
        val incomplete = ReferenceReport.collected("실거래가", 447) + "\n" +
            ReferenceReport.empty("공시가격", "{buildingList:[]}")

        assertFalse("직후의 연속 동기화에서는 다시 요청하지 않음",
            ReferenceSyncPolicy.shouldFetch(false, complex(incomplete, 5 * minute), now))
        assertTrue("간격이 지나면 하루를 기다리지 않고 재시도",
            ReferenceSyncPolicy.shouldFetch(false, complex(incomplete, 2 * hour), now))
    }

    @Test
    fun forcedOrFirstSync_alwaysFetches() {
        assertTrue(ReferenceSyncPolicy.shouldFetch(true, complex(complete, 1 * minute), now))
        assertTrue(ReferenceSyncPolicy.shouldFetch(false, null, now))
    }
}
