package com.naverland.tracker.util

/**
 * 네이버페이 부동산(fin.land.naver.com) 및 구 네이버 부동산(new.land.naver.com) URL 또는
 * 단지 번호 입력 문자열에서 complexNo 등을 추출합니다.
 * 예: https://fin.land.naver.com/complexes/162257
 *     https://new.land.naver.com/complexes/162257?ms=...&a=APT:PRE:ABYG:JGC&e=RETAIL
 */
object NaverLandUrlParser {

    private val COMPLEX_PATH_REGEX = Regex("""(?:complexes|complex/info)/(\d+)""")
    private val COMPLEX_PARAM_REGEX = Regex("""[?&](?:complexNo|complexNumber)=(\d+)""")
    private val DIGITS_ONLY_REGEX = Regex("""^\d{1,10}$""")

    data class ParsedComplexInput(
        val complexNo: String?,
        val realEstateType: String = "APT:PRE:ABYG:JGC",
        val priceType: String = "RETAIL",
        val searchKeyword: String? = null
    )

    fun parseInput(rawInput: String): ParsedComplexInput {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return ParsedComplexInput(complexNo = null)
        }

        // 1. 순수 숫자만 입력한 경우 (예: "162257")
        if (DIGITS_ONLY_REGEX.matches(trimmed)) {
            return ParsedComplexInput(complexNo = trimmed)
        }

        // 2. URL 형태인 경우 (/complexes/162257, ?complexNo=..., ?complexNumber=... 등)
        val pathMatch = COMPLEX_PATH_REGEX.find(trimmed)
        val paramMatch = COMPLEX_PARAM_REGEX.find(trimmed)
        val extractedNo = pathMatch?.groupValues?.getOrNull(1)
            ?: paramMatch?.groupValues?.getOrNull(1)

        if (extractedNo != null) {
            val realEstateType = Regex("""[?&]a=([^&#]+)""").find(trimmed)?.groupValues?.getOrNull(1)
                ?: "APT:PRE:ABYG:JGC"
            val priceType = Regex("""[?&]e=([^&#]+)""").find(trimmed)?.groupValues?.getOrNull(1)
                ?: "RETAIL"
            return ParsedComplexInput(
                complexNo = extractedNo,
                realEstateType = realEstateType,
                priceType = priceType
            )
        }

        // 3. 단지명 검색어인 경우 (예: "e편한세상구성역플랫폼시티")
        return ParsedComplexInput(
            complexNo = null,
            searchKeyword = trimmed
        )
    }

    fun buildComplexWebUrl(
        complexNo: String,
        @Suppress("UNUSED_PARAMETER") realEstateType: String = "APT:PRE:ABYG:JGC",
        @Suppress("UNUSED_PARAMETER") priceType: String = "RETAIL"
    ): String {
        return "https://fin.land.naver.com/complexes/$complexNo"
    }
}
