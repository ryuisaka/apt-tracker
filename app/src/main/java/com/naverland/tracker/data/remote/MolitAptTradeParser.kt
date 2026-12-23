package com.naverland.tracker.data.remote

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 공공데이터포털 국토교통부 「아파트 매매 실거래가 상세 자료」(RTMSDataSvcAptTradeDev) 응답 해석기.
 * 네트워크와 분리된 순수 함수로 구성되어 단위 테스트에서 XML/JSON 응답으로 직접 검증할 수 있습니다.
 */
object MolitAptTradeParser {

    data class MolitTradeItem(
        val sggCd: String,
        val umdCd: String,
        val umdNm: String,
        val jibun: String,
        val bonbun: Int,
        val bubun: Int,
        val isSan: Boolean,
        val roadNm: String,
        val roadNmBonbun: Int,
        val roadNmBubun: Int,
        val aptNm: String,
        val aptSeq: String,
        val buildYear: Int,
        val excluUseAr: Double,
        val dealYear: Int,
        val dealMonth: Int,
        val dealDay: Int,
        val dealAmountManwon: Long,
        val floor: Int,
        val aptDong: String, // 정규화된 동 표기(예: "101동"), 미등기 시 ""
        val rgstDate: String, // 정규화된 등기일자(예: "2026.11.15"), 미등기 시 ""
        val dealingGbn: String, // "중개거래" / "직거래" 등
        val estateAgentSggNm: String,
        val isCancelled: Boolean, // cdealType == "O"
        val cancelDate: String, // 정규화된 해제사유발생일(예: "2026.07.10")
        val sellerType: String, // 개인 / 법인 / 공공기관 / 기타
        val buyerType: String
    )

    data class MolitPageResult(
        val items: List<MolitTradeItem>,
        val totalCount: Int,
        val pageNo: Int,
        val numOfRows: Int
    )

    class MolitApiException(
        val code: String,
        override val message: String
    ) : Exception(message)

    private val percentEncodedRegex = Regex("""%[0-9A-Fa-f]{2}""")
    private val pureDigitsOrHyphenDongRegex = Regex("""^제?\s*(\d+(?:-\d+)?)\s*동?$""")

    /**
     * 사용자가 공공데이터포털의 '일반 인증키(Encoding)' 또는 '일반 인증키(Decoding)' 중
     * 어느 쪽을 붙여넣더라도 이중 인코딩 없이 URL 쿼리에 넣을 수 있는 형태로 정규화합니다.
     */
    fun encodeServiceKey(rawKey: String): String {
        var cleaned = rawKey.trim()
            .removePrefix("serviceKey=")
            .removePrefix("ServiceKey=")
            .trim()
        // 줄바꿈이나 공백이 섞여 복사된 경우 제거
        cleaned = cleaned.replace(Regex("""\s+"""), "")
        if (cleaned.isEmpty()) return ""
        return if (percentEncodedRegex.containsMatchIn(cleaned)) {
            cleaned
        } else {
            URLEncoder.encode(cleaned, "UTF-8")
        }
    }

    /**
     * 국토부 동 표기("101", " 101동 ", "제102동", "A")를 앱 표준 동 표기("101동", "102동", "A동")로 정규화합니다.
     */
    fun normalizeDongName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "-") return ""
        val numMatch = pureDigitsOrHyphenDongRegex.matchEntire(trimmed)
        if (numMatch != null) {
            return "${numMatch.groupValues[1]}동"
        }
        return if (trimmed.endsWith("동")) trimmed else "${trimmed}동"
    }

    /**
     * 국토부 등기일자·해제일자("26.11.15", "2026.11.15", "2026-11-15", "20261115")를
     * "YYYY.MM.DD" 형식으로 통일합니다. 비어 있거나 공백이면 "" 반환.
     */
    fun normalizeMolitDate(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "-") return ""

        val parts = trimmed.split('.', '-', '/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size == 3) {
            val yRaw = parts[0].toIntOrNull() ?: return trimmed
            val m = parts[1].toIntOrNull() ?: return trimmed
            val d = parts[2].toIntOrNull() ?: return trimmed
            val year = when {
                yRaw in 0..99 -> 2000 + yRaw
                yRaw >= 1900 -> yRaw
                else -> return trimmed
            }
            if (m in 1..12 && d in 1..31) {
                return String.format("%04d.%02d.%02d", year, m, d)
            }
        }

        val digits = trimmed.filter { it.isDigit() }
        if (digits.length == 8) {
            val y = digits.substring(0, 4).toIntOrNull() ?: return trimmed
            val m = digits.substring(4, 6).toIntOrNull() ?: return trimmed
            val d = digits.substring(6, 8).toIntOrNull() ?: return trimmed
            if (m in 1..12 && d in 1..31) {
                return String.format("%04d.%02d.%02d", y, m, d)
            }
        } else if (digits.length == 6) {
            val y = 2000 + (digits.substring(0, 2).toIntOrNull() ?: return trimmed)
            val m = digits.substring(2, 4).toIntOrNull() ?: return trimmed
            val d = digits.substring(4, 6).toIntOrNull() ?: return trimmed
            if (m in 1..12 && d in 1..31) {
                return String.format("%04d.%02d.%02d", y, m, d)
            }
        }
        return trimmed
    }

    fun parseResponse(body: String): MolitPageResult {
        val trimmed = body.trimStart()
        if (trimmed.isEmpty()) {
            throw MolitApiException("EMPTY", "국토부 API 빈 응답")
        }
        if (trimmed.startsWith("{")) {
            return parseJsonResponse(trimmed)
        }
        return parseXmlResponse(trimmed)
    }

    private fun parseXmlResponse(xmlText: String): MolitPageResult {
        val doc = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xmlText)))
        } catch (e: Exception) {
            throw MolitApiException("INVALID_XML", "국토부 API 응답을 해석할 수 없습니다")
        }

        val root = doc.documentElement ?: throw MolitApiException("INVALID_XML", "국토부 API 루트 요소 없음")

        // 공공데이터포털 게이트웨이 오류(<OpenAPI_ServiceResponse>)
        if (root.tagName.contains("OpenAPI_ServiceResponse", ignoreCase = true) ||
            doc.getElementsByTagName("cmmMsgHeader").length > 0
        ) {
            val reasonCode = firstTagText(root, "returnReasonCode")
            val authMsg = firstTagText(root, "returnAuthMsg")
            val errMsg = firstTagText(root, "errMsg")
            throw MolitApiException(
                code = reasonCode.ifBlank { "GATEWAY_ERROR" },
                message = translateErrorMessage(reasonCode, authMsg.ifBlank { errMsg })
            )
        }

        val resultCode = firstTagText(root, "resultCode").trim()
        val resultMsg = firstTagText(root, "resultMsg").trim()
        if (resultCode.isNotEmpty() && !isSuccessCode(resultCode)) {
            throw MolitApiException(
                code = resultCode,
                message = translateErrorMessage(resultCode, resultMsg)
            )
        }

        val totalCount = firstTagText(root, "totalCount").trim().toIntOrNull() ?: 0
        val pageNo = firstTagText(root, "pageNo").trim().toIntOrNull() ?: 1
        val numOfRows = firstTagText(root, "numOfRows").trim().toIntOrNull() ?: 1000

        val itemNodes = doc.getElementsByTagName("item")
        val items = ArrayList<MolitTradeItem>(itemNodes.length)
        for (i in 0 until itemNodes.length) {
            val node = itemNodes.item(i)
            if (node !is Element) continue
            val map = childElementMap(node)
            parseItemFromMap(map)?.let { items.add(it) }
        }

        return MolitPageResult(
            items = items,
            totalCount = totalCount,
            pageNo = pageNo,
            numOfRows = numOfRows
        )
    }

    private fun parseJsonResponse(jsonText: String): MolitPageResult {
        val root = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            throw MolitApiException("INVALID_JSON", "국토부 API JSON 해석 실패")
        }
        val response = root.optJSONObject("response") ?: root
        val header = response.optJSONObject("header")
        val resultCode = header?.optString("resultCode").orEmpty().trim()
        val resultMsg = header?.optString("resultMsg").orEmpty().trim()
        if (resultCode.isNotEmpty() && !isSuccessCode(resultCode)) {
            throw MolitApiException(resultCode, translateErrorMessage(resultCode, resultMsg))
        }

        val body = response.optJSONObject("body")
            ?: return MolitPageResult(emptyList(), 0, 1, 1000)
        val totalCount = body.optInt("totalCount", 0)
        val pageNo = body.optInt("pageNo", 1)
        val numOfRows = body.optInt("numOfRows", 1000)

        val rawItems = mutableListOf<JSONObject>()
        when (val itemsField = body.opt("items")) {
            is JSONObject -> {
                when (val inner = itemsField.opt("item")) {
                    is JSONArray -> for (i in 0 until inner.length()) {
                        inner.optJSONObject(i)?.let { rawItems.add(it) }
                    }
                    is JSONObject -> rawItems.add(inner)
                }
            }
            is JSONArray -> {
                for (i in 0 until itemsField.length()) {
                    itemsField.optJSONObject(i)?.let { rawItems.add(it) }
                }
            }
        }

        val parsed = rawItems.mapNotNull { obj ->
            val map = HashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!obj.isNull(k)) map[k] = obj.opt(k)?.toString().orEmpty()
            }
            parseItemFromMap(map)
        }
        return MolitPageResult(parsed, totalCount, pageNo, numOfRows)
    }

    private fun parseItemFromMap(map: Map<String, String>): MolitTradeItem? {
        val dealYear = map["dealYear"]?.trim()?.toIntOrNull()
            ?: map["년"]?.trim()?.toIntOrNull()
            ?: return null
        val dealMonth = map["dealMonth"]?.trim()?.toIntOrNull()
            ?: map["월"]?.trim()?.toIntOrNull()
            ?: return null
        val dealDay = map["dealDay"]?.trim()?.toIntOrNull()
            ?: map["일"]?.trim()?.toIntOrNull()
            ?: return null
        if (dealYear <= 0 || dealMonth !in 1..12 || dealDay !in 1..31) return null

        val rawAmount = (map["dealAmount"] ?: map["거래금액"]).orEmpty()
            .replace(",", "")
            .trim()
        val dealAmountManwon = rawAmount.toLongOrNull() ?: return null
        if (dealAmountManwon <= 0L) return null

        val floor = (map["floor"] ?: map["층"]).orEmpty().trim().toIntOrNull() ?: 0
        val excluUseAr = (map["excluUseAr"] ?: map["전용면적"]).orEmpty().trim().toDoubleOrNull() ?: 0.0
        val jibun = (map["jibun"] ?: map["지번"]).orEmpty().trim()
        val landCd = map["landCd"].orEmpty().trim()
        val isSan = landCd == "2" || jibun.startsWith("산")

        val bonbunFromTag = map["bonbun"].orEmpty().trim().trimStart('0').toIntOrNull()
        val bubunFromTag = map["bubun"].orEmpty().trim().trimStart('0').toIntOrNull()
        val cleanJibun = jibun.removePrefix("산").trim()
        val bonbun = bonbunFromTag ?: cleanJibun.substringBefore("-").trim().toIntOrNull() ?: 0
        val bubun = bubunFromTag ?: cleanJibun.substringAfter("-", "0").trim().toIntOrNull() ?: 0

        val roadNm = (map["roadNm"] ?: map["도로명"]).orEmpty().trim()
        val roadBonbun = map["roadNmBonbun"].orEmpty().trim().trimStart('0').toIntOrNull() ?: 0
        val roadBubun = map["roadNmBubun"].orEmpty().trim().trimStart('0').toIntOrNull() ?: 0

        val cdealType = (map["cdealType"] ?: map["해제여부"]).orEmpty().trim()
        val cdealDayRaw = (map["cdealDay"] ?: map["해제사유발생일"]).orEmpty().trim()
        val isCancelled = cdealType.equals("O", ignoreCase = true) ||
            cdealType.equals("Y", ignoreCase = true) ||
            cdealDayRaw.isNotEmpty()

        return MolitTradeItem(
            sggCd = (map["sggCd"] ?: map["지역코드"]).orEmpty().trim(),
            umdCd = map["umdCd"].orEmpty().trim(),
            umdNm = (map["umdNm"] ?: map["법정동"]).orEmpty().trim(),
            jibun = jibun,
            bonbun = bonbun,
            bubun = bubun,
            isSan = isSan,
            roadNm = roadNm,
            roadNmBonbun = roadBonbun,
            roadNmBubun = roadBubun,
            aptNm = (map["aptNm"] ?: map["아파트"]).orEmpty().trim(),
            aptSeq = map["aptSeq"].orEmpty().trim(),
            buildYear = (map["buildYear"] ?: map["건축년도"]).orEmpty().trim().toIntOrNull() ?: 0,
            excluUseAr = excluUseAr,
            dealYear = dealYear,
            dealMonth = dealMonth,
            dealDay = dealDay,
            dealAmountManwon = dealAmountManwon,
            floor = floor,
            aptDong = normalizeDongName((map["aptDong"] ?: map["동"]).orEmpty()),
            rgstDate = normalizeMolitDate((map["rgstDate"] ?: map["등기일자"]).orEmpty()),
            dealingGbn = (map["dealingGbn"] ?: map["거래유형"]).orEmpty().trim(),
            estateAgentSggNm = (map["estateAgentSggNm"] ?: map["중개사소재지"]).orEmpty().trim(),
            isCancelled = isCancelled,
            cancelDate = normalizeMolitDate(cdealDayRaw),
            sellerType = (map["slerGbn"] ?: map["매도자"]).orEmpty().trim(),
            buyerType = (map["buyerGbn"] ?: map["매수자"]).orEmpty().trim()
        )
    }

    private fun isSuccessCode(code: String): Boolean =
        code == "00" || code == "000" || code.all { it == '0' }

    private fun firstTagText(parent: Element, tagName: String): String {
        val list = parent.getElementsByTagName(tagName)
        if (list.length == 0) return ""
        return list.item(0)?.textContent.orEmpty().trim()
    }

    private fun childElementMap(element: Element): Map<String, String> {
        val map = HashMap<String, String>()
        var child: Node? = element.firstChild
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                map[child.nodeName] = child.textContent.orEmpty()
            }
            child = child.nextSibling
        }
        return map
    }

    private fun translateErrorMessage(code: String, rawMsg: String): String = when (code.trim()) {
        "20", "APPLICATION_ACCESS_DENIED_ERROR" ->
            "국토부 실거래 상세 API 활용신청 승인이 필요합니다 (코드 20)"
        "22", "LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR" ->
            "공공데이터 일일 호출 한도를 초과했습니다 (코드 22)"
        "30", "SERVICE_KEY_IS_NOT_REGISTERED_ERROR" ->
            "등록되지 않은 공공데이터 인증키입니다. 설정에서 키를 확인하세요 (코드 30)"
        "31", "DEADLINE_HAS_EXPIRED_ERROR" ->
            "만료된 공공데이터 인증키입니다 (코드 31)"
        else -> if (rawMsg.isNotBlank()) "국토부 API 오류($code): $rawMsg" else "국토부 API 오류($code)"
    }
}
