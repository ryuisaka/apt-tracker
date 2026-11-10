package com.naverland.tracker.data.remote

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON 응답의 "구조"만 요약합니다(키 이름과 중첩 형태, 값은 포함하지 않음).
 * 응답 형식이 예상과 달라 아무것도 읽지 못했을 때, 실제로 어떤 형태가 왔는지 화면에 보여주기 위한 진단용입니다.
 * 예: {realPriceOnMonthList:[{tradeBaseYear,realPriceList:[{tradeYear,dealPrice,floor}]}],totalRowCount}
 */
object JsonShape {

    private const val MAX_KEYS = 25
    private const val MAX_LENGTH = 500

    fun describe(value: Any?, depth: Int = 3): String {
        val text = build(value, depth)
        return if (text.length > MAX_LENGTH) text.take(MAX_LENGTH) + "…" else text
    }

    private fun build(value: Any?, depth: Int): String = when (value) {
        is JSONObject -> {
            if (depth <= 0) {
                "{…}"
            } else {
                value.keys().asSequence().take(MAX_KEYS).joinToString(",", "{", "}") { key ->
                    val child = value.opt(key)
                    if (child is JSONObject || child is JSONArray) "$key:${build(child, depth - 1)}" else key
                }
            }
        }
        is JSONArray -> when {
            value.length() == 0 -> "[]"
            depth <= 0 -> "[…]"
            else -> "[${build(value.opt(0), depth)}]"
        }
        else -> "값"
    }
}
