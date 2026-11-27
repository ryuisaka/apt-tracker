package com.naverland.tracker.data.remote

/**
 * 부가 정보(실거래가·공시가격) 수집 결과 한 줄의 형식을 한곳에서 정합니다.
 * 수집 쪽은 여기서 문장을 만들고, 저장소·화면은 여기서 그 문장의 뜻(수집됨 / 0건 / 실패)을 읽습니다.
 *
 * 문장 일부를 직접 검색하면 "120건 수집"이 "0건"으로 읽히는 식의 오판이 생기므로,
 * 결과를 해석할 때는 반드시 이 객체의 함수를 사용하세요.
 */
object ReferenceReport {

    private const val DETAIL_SEPARATOR = " — "
    private const val EMPTY_SUFFIX = " 0건"
    private const val FAILED_SUFFIX = " 수집 실패"

    /** @param note 수집 범위에 대해 덧붙일 말(예: "84개 동 중 40개 동"). 없으면 빈 문자열. */
    fun collected(label: String, count: Int, note: String = ""): String =
        if (note.isBlank()) "$label ${count}건 수집" else "$label ${count}건 수집 ($note)"

    fun empty(label: String, responseShape: String): String =
        "$label 0건${DETAIL_SEPARATOR}응답은 받았지만 읽을 항목이 없음. 응답 구조: $responseShape"

    fun failed(label: String, reason: String?): String =
        "$label 수집 실패$DETAIL_SEPARATOR${reason ?: "알 수 없는 오류"}"

    /** 사유·응답 구조를 뺀 앞부분. 예: "실거래가 447건 수집", "공시가격 수집 실패" */
    fun headline(line: String): String = line.substringBefore(DETAIL_SEPARATOR)

    /** 응답은 받았지만 읽어낸 항목이 없었던 줄인지 */
    fun isEmpty(line: String): Boolean = headline(line).endsWith(EMPTY_SUFFIX)

    /** 수집에 실패한 줄인지 */
    fun isFailed(line: String): Boolean = headline(line).endsWith(FAILED_SUFFIX)

    /**
     * 여러 줄로 된 수집 결과에 실패했거나 0건인 항목이 하나라도 있는지.
     * 비어 있으면 아직 한 번도 수집하지 않은 것이므로 완전하지 않은 것으로 봅니다.
     */
    fun isIncomplete(report: String): Boolean =
        report.isBlank() || report.lineSequence().any { isEmpty(it) || isFailed(it) }
}
