package com.naverland.tracker.data.remote

/** 네이버 부동산 수집 실패 사유. userMessage 는 화면·알림에 그대로 노출됩니다. */
enum class FetchFailureReason(val userMessage: String) {
    NETWORK("네트워크에 연결할 수 없습니다"),
    AUTH("네이버 부동산 접속 인증에 실패했습니다"),
    RATE_LIMITED("네이버 부동산이 요청을 일시 제한했습니다. 잠시 후 다시 시도하세요"),
    NOT_FOUND("단지 정보를 찾을 수 없습니다"),
    INVALID_RESPONSE("네이버 부동산 응답을 해석할 수 없습니다"),
    TOO_MANY_ARTICLES("매물이 너무 많아 전체를 수집하지 못했습니다")
}

/**
 * 수집 실패는 반드시 이 예외로 위로 전달합니다.
 * (실패를 빈 목록·대체 데이터로 바꾸면 "전체 삭제"로 오인되어 이력이 오염됩니다.)
 */
class NaverFetchException(
    val reason: FetchFailureReason,
    detail: String? = null,
    cause: Throwable? = null
) : Exception(
    if (detail.isNullOrBlank()) reason.userMessage else "${reason.userMessage} ($detail)",
    cause
)
