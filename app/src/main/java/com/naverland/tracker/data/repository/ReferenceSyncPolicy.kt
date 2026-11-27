package com.naverland.tracker.data.repository

import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.remote.ReferenceReport

/**
 * 이번 동기화에서 부가 정보(실거래가·공시가격)까지 받을지 정합니다.
 * 요청 수가 많고(평형 × 거래유형 + 동 수) 자주 바뀌지 않는 정보라 매번 받지 않습니다.
 */
internal object ReferenceSyncPolicy {

    /** 정상적으로 받은 뒤에는 하루에 한 번 정도만 다시 받습니다. */
    const val REFRESH_INTERVAL_MS = 20L * 60 * 60 * 1000

    /**
     * 직전 수집에 실패·0건 항목이 있으면 하루를 기다리지 않고 다시 시도합니다.
     * 다만 수동 동기화나 재시도가 이어질 때마다 전부 다시 요청하지 않도록 최소 간격을 둡니다.
     * (지금 바로 받으려면 화면의 "다시 받기"가 이 제한과 무관하게 동작합니다.)
     */
    const val RETRY_INTERVAL_MS = 60L * 60 * 1000

    /**
     * @param existing 이미 등록된 단지의 현재 기록. 처음 등록하는 단지면 null.
     * @param now 이번 동기화 시작 시각
     */
    fun shouldFetch(forceReference: Boolean, existing: ComplexEntity?, now: Long): Boolean {
        if (forceReference || existing == null) return true

        val elapsed = now - existing.lastReferenceSyncedAt
        if (elapsed >= REFRESH_INTERVAL_MS) return true

        return ReferenceReport.isIncomplete(existing.referenceSyncReport) && elapsed >= RETRY_INTERVAL_MS
    }
}
