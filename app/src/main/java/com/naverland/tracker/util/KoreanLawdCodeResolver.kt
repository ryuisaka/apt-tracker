package com.naverland.tracker.util

/**
 * 단지 주소 문자열("경기도 용인시 기흥구 마북동" 등) 또는 10자리 법정동코드(cortarNo)에서
 * 국토교통부 실거래가 Open API 조회에 필요한 5자리 시군구 법정동코드(LAWD_CD)와 읍면동 정보를 추출합니다.
 *
 * 우선순위:
 * 1) 네이버 부동산 응답의 `cortarNo`(10자리 법정동코드, 예: "4146311100" → LAWD_CD "41463", umdCd "11100")
 * 2) 네이버 지역 목록 API(`/api/regions/list`)를 통한 동적 조회 (신설·개편 행정구역 대응)
 * 3) 오프라인 상태나 `cortarNo` 누락 단지를 위한 내장 시군구 법정동코드 사전([resolveLawdCd])
 */
object KoreanLawdCodeResolver {

    data class ResolvedRegion(
        val lawdCd: String,
        val umdCd: String = "",
        val umdName: String = ""
    )

    data class JibunNumber(
        val isSan: Boolean = false,
        val bonbun: Int,
        val bubun: Int = 0
    )

    data class RoadNumber(
        val roadName: String,
        val bonbun: Int,
        val bubun: Int = 0
    )

    private val tenDigitRegex = Regex("""^\d{10}$""")
    private val fiveDigitRegex = Regex("""^\d{5}$""")
    private val jibunRegex = Regex("""(산\s*)?(\d+)(?:-(\d+))?""")
    private val roadAddrRegex = Regex("""([가-힣A-Za-z0-9]+(?:대로|로|길))\s*(\d+)(?:-(\d+))?""")

    fun resolve(cortarNo: String, cortarAddress: String): ResolvedRegion? {
        val cleanCode = cortarNo.trim()
        val umdFromAddr = extractUmdName(cortarAddress)
        if (tenDigitRegex.matches(cleanCode)) {
            val lawd = cleanCode.substring(0, 5)
            val umd = cleanCode.substring(5, 10).takeIf { it != "00000" }.orEmpty()
            return ResolvedRegion(lawdCd = lawd, umdCd = umd, umdName = umdFromAddr)
        }
        if (fiveDigitRegex.matches(cleanCode)) {
            return ResolvedRegion(lawdCd = cleanCode, umdName = umdFromAddr)
        }

        val fallbackLawd = resolveLawdCdFromAddress(cortarAddress) ?: return null
        return ResolvedRegion(lawdCd = fallbackLawd, umdName = umdFromAddr)
    }

    /** 주소 문자열에서 읍·면·동·가(법정동 단위) 토큰을 추출합니다. */
    fun extractUmdName(address: String): String {
        val tokens = address.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ""
        // 뒤쪽 토큰부터 '동', '읍', '면', '가' 로 끝나는 법정동 이름을 찾습니다 (번지·도로명 제외).
        for (i in tokens.indices.reversed()) {
            val cleaned = tokens[i].trim().trim('(', ')', ',')
            if (cleaned.length < 2) continue
            if (cleaned.endsWith("대로") || cleaned.endsWith("로") || cleaned.endsWith("길")) continue
            if (cleaned.endsWith("시") || cleaned.endsWith("군") || cleaned.endsWith("구") || cleaned.endsWith("도")) continue
            if (cleaned.endsWith("동") || cleaned.endsWith("읍") || cleaned.endsWith("면") || cleaned.endsWith("가")) {
                return cleaned
            }
        }
        return ""
    }

    /** 지번 문자열("643", "0060", "48-2", "산 12-1", "경기도 용인시 기흥구 마북동 643")에서 본번·부번 추출 */
    fun parseJibun(detailAddress: String, fullAddressFallback: String = ""): JibunNumber? {
        val target = detailAddress.trim()
        if (target.isNotEmpty()) {
            val match = jibunRegex.find(target)
            if (match != null) {
                val isSan = match.groupValues[1].isNotBlank()
                val bon = match.groupValues[2].toIntOrNull()
                val bu = match.groupValues[3].toIntOrNull() ?: 0
                if (bon != null && bon > 0) {
                    return JibunNumber(isSan = isSan, bonbun = bon, bubun = bu)
                }
            }
        }

        // detailAddress가 비어 있고 전체 주소 끝에 지번이 붙어 있는 경우("... 마북동 643")
        val tokens = fullAddressFallback.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.size >= 2) {
            val last = tokens.last()
            val prev = tokens[tokens.size - 2]
            if (prev.endsWith("동") || prev.endsWith("읍") || prev.endsWith("면") || prev.endsWith("가") || prev.endsWith("리") || prev == "산") {
                val match = jibunRegex.matchEntire(if (prev == "산") "산 $last" else last)
                if (match != null) {
                    val isSan = match.groupValues[1].isNotBlank()
                    val bon = match.groupValues[2].toIntOrNull()
                    val bu = match.groupValues[3].toIntOrNull() ?: 0
                    if (bon != null && bon > 0) {
                        return JibunNumber(isSan = isSan, bonbun = bon, bubun = bu)
                    }
                }
            }
        }
        return null
    }

    /** 도로명 주소("경기도 용인시 기흥구 구성로 123", "통일로18길 9-1")에서 도로명·본번·부번 추출 */
    fun parseRoadAddress(roadAddress: String): RoadNumber? {
        val trimmed = roadAddress.trim()
        if (trimmed.isEmpty()) return null
        val match = roadAddrRegex.find(trimmed) ?: return null
        val roadName = match.groupValues[1].trim()
        val bon = match.groupValues[2].toIntOrNull() ?: return null
        val bu = match.groupValues[3].toIntOrNull() ?: 0
        if (bon <= 0) return null
        return RoadNumber(roadName = roadName, bonbun = bon, bubun = bu)
    }

    fun resolveLawdCdFromAddress(address: String): String? {
        val tokens = address.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null

        val sido = normalizeSido(tokens[0])
        if (sido == "세종특별자치시") return "36110"

        if (tokens.size >= 3 && sido.isNotEmpty()) {
            val key3 = "$sido ${tokens[1]} ${tokens[2]}"
            LAWD_MAP[key3]?.let { return it }
        }
        if (tokens.size >= 2 && sido.isNotEmpty()) {
            val key2 = "$sido ${tokens[1]}"
            LAWD_MAP[key2]?.let { return it }
        }
        // 시도명이 생략된 주소("용인시 기흥구 마북동", "분당구 정자동") 보조 탐색
        if (tokens.size >= 2) {
            val pairSuffix = " ${tokens[0]} ${tokens[1]}"
            val matches = LAWD_MAP.entries.filter { it.key.endsWith(pairSuffix) }
            if (matches.size == 1) return matches.single().value
        }
        return null
    }

    private fun normalizeSido(raw: String): String = when (raw.trim()) {
        "서울", "서울시", "서울특별시" -> "서울특별시"
        "부산", "부산시", "부산광역시" -> "부산광역시"
        "대구", "대구시", "대구광역시" -> "대구광역시"
        "인천", "인천시", "인천광역시" -> "인천광역시"
        "광주", "광주시", "광주광역시" -> "광주광역시"
        "대전", "대전시", "대전광역시" -> "대전광역시"
        "울산", "울산시", "울산광역시" -> "울산광역시"
        "세종", "세종시", "세종특별자치시" -> "세종특별자치시"
        "경기", "경기도" -> "경기도"
        "강원", "강원도", "강원특별자치도" -> "강원특별자치도"
        "충북", "충청북도" -> "충청북도"
        "충남", "충청남도" -> "충청남도"
        "전북", "전라북도", "전북특별자치도" -> "전북특별자치도"
        "전남", "전라남도" -> "전라남도"
        "경북", "경상북도" -> "경상북도"
        "경남", "경상남도" -> "경상남도"
        "제주", "제주도", "제주특별자치도" -> "제주특별자치도"
        else -> ""
    }

    private val LAWD_MAP: Map<String, String> = mapOf(
        // 서울특별시
        "서울특별시 종로구" to "11110",
        "서울특별시 중구" to "11140",
        "서울특별시 용산구" to "11170",
        "서울특별시 성동구" to "11200",
        "서울특별시 광진구" to "11215",
        "서울특별시 동대문구" to "11230",
        "서울특별시 중랑구" to "11260",
        "서울특별시 성북구" to "11290",
        "서울특별시 강북구" to "11305",
        "서울특별시 도봉구" to "11320",
        "서울특별시 노원구" to "11350",
        "서울특별시 은평구" to "11380",
        "서울특별시 서대문구" to "11410",
        "서울특별시 마포구" to "11440",
        "서울특별시 양천구" to "11470",
        "서울특별시 강서구" to "11500",
        "서울특별시 구로구" to "11530",
        "서울특별시 금천구" to "11545",
        "서울특별시 영등포구" to "11560",
        "서울특별시 동작구" to "11590",
        "서울특별시 관악구" to "11620",
        "서울특별시 서초구" to "11650",
        "서울특별시 강남구" to "11680",
        "서울특별시 송파구" to "11710",
        "서울특별시 강동구" to "11740",
        // 부산광역시
        "부산광역시 중구" to "26110",
        "부산광역시 서구" to "26140",
        "부산광역시 동구" to "26170",
        "부산광역시 영도구" to "26200",
        "부산광역시 부산진구" to "26230",
        "부산광역시 동래구" to "26260",
        "부산광역시 남구" to "26290",
        "부산광역시 북구" to "26320",
        "부산광역시 해운대구" to "26350",
        "부산광역시 사하구" to "26380",
        "부산광역시 금정구" to "26410",
        "부산광역시 강서구" to "26440",
        "부산광역시 연제구" to "26470",
        "부산광역시 수영구" to "26500",
        "부산광역시 사상구" to "26530",
        "부산광역시 기장군" to "26710",
        // 대구광역시 (군위군 편입 반영)
        "대구광역시 중구" to "27110",
        "대구광역시 동구" to "27140",
        "대구광역시 서구" to "27170",
        "대구광역시 남구" to "27200",
        "대구광역시 북구" to "27230",
        "대구광역시 수성구" to "27260",
        "대구광역시 달서구" to "27290",
        "대구광역시 달성군" to "27710",
        "대구광역시 군위군" to "27720",
        // 인천광역시
        "인천광역시 중구" to "28110",
        "인천광역시 동구" to "28140",
        "인천광역시 미추홀구" to "28177",
        "인천광역시 연수구" to "28185",
        "인천광역시 남동구" to "28200",
        "인천광역시 부평구" to "28237",
        "인천광역시 계양구" to "28245",
        "인천광역시 서구" to "28260",
        "인천광역시 서해구" to "28260",
        "인천광역시 강화군" to "28710",
        "인천광역시 옹진군" to "28720",
        // 광주광역시
        "광주광역시 동구" to "29110",
        "광주광역시 서구" to "29140",
        "광주광역시 남구" to "29155",
        "광주광역시 북구" to "29170",
        "광주광역시 광산구" to "29200",
        // 대전광역시
        "대전광역시 동구" to "30110",
        "대전광역시 중구" to "30140",
        "대전광역시 서구" to "30170",
        "대전광역시 유성구" to "30200",
        "대전광역시 대덕구" to "30230",
        // 울산광역시
        "울산광역시 중구" to "31110",
        "울산광역시 남구" to "31140",
        "울산광역시 동구" to "31170",
        "울산광역시 북구" to "31200",
        "울산광역시 울주군" to "31710",
        // 세종특별자치시
        "세종특별자치시" to "36110",
        // 경기도 (부천시 3개 구·화성시 4개 구 반영)
        "경기도 수원시" to "41110",
        "경기도 수원시 장안구" to "41111",
        "경기도 수원시 권선구" to "41113",
        "경기도 수원시 팔달구" to "41115",
        "경기도 수원시 영통구" to "41117",
        "경기도 성남시" to "41130",
        "경기도 성남시 수정구" to "41131",
        "경기도 성남시 중원구" to "41133",
        "경기도 성남시 분당구" to "41135",
        "경기도 의정부시" to "41150",
        "경기도 안양시" to "41170",
        "경기도 안양시 만안구" to "41171",
        "경기도 안양시 동안구" to "41173",
        "경기도 부천시" to "41190",
        "경기도 부천시 원미구" to "41192",
        "경기도 부천시 소사구" to "41194",
        "경기도 부천시 오정구" to "41196",
        "경기도 광명시" to "41210",
        "경기도 평택시" to "41220",
        "경기도 동두천시" to "41250",
        "경기도 안산시" to "41270",
        "경기도 안산시 상록구" to "41271",
        "경기도 안산시 단원구" to "41273",
        "경기도 고양시" to "41280",
        "경기도 고양시 덕양구" to "41281",
        "경기도 고양시 일산동구" to "41285",
        "경기도 고양시 일산서구" to "41287",
        "경기도 과천시" to "41290",
        "경기도 구리시" to "41310",
        "경기도 남양주시" to "41360",
        "경기도 오산시" to "41370",
        "경기도 시흥시" to "41390",
        "경기도 군포시" to "41410",
        "경기도 의왕시" to "41430",
        "경기도 하남시" to "41450",
        "경기도 용인시" to "41460",
        "경기도 용인시 처인구" to "41461",
        "경기도 용인시 기흥구" to "41463",
        "경기도 용인시 수지구" to "41465",
        "경기도 파주시" to "41480",
        "경기도 이천시" to "41500",
        "경기도 안성시" to "41550",
        "경기도 김포시" to "41570",
        "경기도 화성시" to "41590",
        "경기도 화성시 만세구" to "41591",
        "경기도 화성시 효행구" to "41593",
        "경기도 화성시 병점구" to "41595",
        "경기도 화성시 동탄구" to "41597",
        "경기도 광주시" to "41610",
        "경기도 양주시" to "41630",
        "경기도 포천시" to "41650",
        "경기도 여주시" to "41670",
        "경기도 연천군" to "41800",
        "경기도 가평군" to "41820",
        "경기도 양평군" to "41830",
        // 강원특별자치도 (신규 51 코드)
        "강원특별자치도 춘천시" to "51110",
        "강원특별자치도 원주시" to "51130",
        "강원특별자치도 강릉시" to "51150",
        "강원특별자치도 동해시" to "51170",
        "강원특별자치도 태백시" to "51190",
        "강원특별자치도 속초시" to "51210",
        "강원특별자치도 삼척시" to "51230",
        "강원특별자치도 홍천군" to "51720",
        "강원특별자치도 횡성군" to "51730",
        "강원특별자치도 영월군" to "51750",
        "강원특별자치도 평창군" to "51760",
        "강원특별자치도 정선군" to "51770",
        "강원특별자치도 철원군" to "51780",
        "강원특별자치도 화천군" to "51790",
        "강원특별자치도 양구군" to "51800",
        "강원특별자치도 인제군" to "51810",
        "강원특별자치도 고성군" to "51820",
        "강원특별자치도 양양군" to "51830",
        // 충청북도
        "충청북도 청주시" to "43110",
        "충청북도 청주시 상당구" to "43111",
        "충청북도 청주시 서원구" to "43112",
        "충청북도 청주시 흥덕구" to "43113",
        "충청북도 청주시 청원구" to "43114",
        "충청북도 충주시" to "43130",
        "충청북도 제천시" to "43150",
        "충청북도 보은군" to "43720",
        "충청북도 옥천군" to "43730",
        "충청북도 영동군" to "43740",
        "충청북도 증평군" to "43745",
        "충청북도 진천군" to "43750",
        "충청북도 괴산군" to "43760",
        "충청북도 음성군" to "43770",
        "충청북도 단양군" to "43800",
        // 충청남도
        "충청남도 천안시" to "44130",
        "충청남도 천안시 동남구" to "44131",
        "충청남도 천안시 서북구" to "44133",
        "충청남도 공주시" to "44150",
        "충청남도 보령시" to "44180",
        "충청남도 아산시" to "44200",
        "충청남도 서산시" to "44210",
        "충청남도 논산시" to "44230",
        "충청남도 계룡시" to "44250",
        "충청남도 당진시" to "44270",
        "충청남도 금산군" to "44710",
        "충청남도 부여군" to "44760",
        "충청남도 서천군" to "44770",
        "충청남도 청양군" to "44790",
        "충청남도 홍성군" to "44800",
        "충청남도 예산군" to "44810",
        "충청남도 태안군" to "44825",
        // 전북특별자치도 (신규 52 코드)
        "전북특별자치도 전주시" to "52110",
        "전북특별자치도 전주시 완산구" to "52111",
        "전북특별자치도 전주시 덕진구" to "52113",
        "전북특별자치도 군산시" to "52130",
        "전북특별자치도 익산시" to "52140",
        "전북특별자치도 정읍시" to "52180",
        "전북특별자치도 남원시" to "52190",
        "전북특별자치도 김제시" to "52210",
        "전북특별자치도 완주군" to "52710",
        "전북특별자치도 진안군" to "52720",
        "전북특별자치도 무주군" to "52730",
        "전북특별자치도 장수군" to "52740",
        "전북특별자치도 임실군" to "52750",
        "전북특별자치도 순창군" to "52770",
        "전북특별자치도 고창군" to "52790",
        "전북특별자치도 부안군" to "52800",
        // 전라남도
        "전라남도 목포시" to "46110",
        "전라남도 여수시" to "46130",
        "전라남도 순천시" to "46150",
        "전라남도 나주시" to "46170",
        "전라남도 광양시" to "46230",
        "전라남도 담양군" to "46710",
        "전라남도 곡성군" to "46720",
        "전라남도 구례군" to "46730",
        "전라남도 고흥군" to "46770",
        "전라남도 보성군" to "46780",
        "전라남도 화순군" to "46790",
        "전라남도 장흥군" to "46800",
        "전라남도 강진군" to "46810",
        "전라남도 해남군" to "46820",
        "전라남도 영암군" to "46830",
        "전라남도 무안군" to "46840",
        "전라남도 함평군" to "46860",
        "전라남도 영광군" to "46870",
        "전라남도 장성군" to "46880",
        "전라남도 완도군" to "46890",
        "전라남도 진도군" to "46900",
        "전라남도 신안군" to "46910",
        // 경상북도
        "경상북도 포항시" to "47110",
        "경상북도 포항시 남구" to "47111",
        "경상북도 포항시 북구" to "47113",
        "경상북도 경주시" to "47130",
        "경상북도 김천시" to "47150",
        "경상북도 안동시" to "47170",
        "경상북도 구미시" to "47190",
        "경상북도 영주시" to "47210",
        "경상북도 영천시" to "47230",
        "경상북도 상주시" to "47250",
        "경상북도 문경시" to "47280",
        "경상북도 경산시" to "47290",
        "경상북도 의성군" to "47730",
        "경상북도 청송군" to "47750",
        "경상북도 영양군" to "47760",
        "경상북도 영덕군" to "47770",
        "경상북도 청도군" to "47820",
        "경상북도 고령군" to "47830",
        "경상북도 성주군" to "47840",
        "경상북도 칠곡군" to "47850",
        "경상북도 예천군" to "47900",
        "경상북도 봉화군" to "47920",
        "경상북도 울진군" to "47930",
        "경상북도 울릉군" to "47940",
        // 경상남도
        "경상남도 창원시" to "48120",
        "경상남도 창원시 의창구" to "48121",
        "경상남도 창원시 성산구" to "48123",
        "경상남도 창원시 마산합포구" to "48125",
        "경상남도 창원시 마산회원구" to "48127",
        "경상남도 창원시 진해구" to "48129",
        "경상남도 진주시" to "48170",
        "경상남도 통영시" to "48220",
        "경상남도 사천시" to "48240",
        "경상남도 김해시" to "48250",
        "경상남도 밀양시" to "48270",
        "경상남도 거제시" to "48310",
        "경상남도 양산시" to "48330",
        "경상남도 의령군" to "48720",
        "경상남도 함안군" to "48730",
        "경상남도 창녕군" to "48740",
        "경상남도 고성군" to "48820",
        "경상남도 남해군" to "48840",
        "경상남도 하동군" to "48850",
        "경상남도 산청군" to "48860",
        "경상남도 함양군" to "48870",
        "경상남도 거창군" to "48880",
        "경상남도 합천군" to "48890",
        // 제주특별자치도
        "제주특별자치도 제주시" to "50110",
        "제주특별자치도 서귀포시" to "50130"
    )
}
