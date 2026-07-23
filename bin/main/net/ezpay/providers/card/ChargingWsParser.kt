package net.ezpay.providers.card

import net.ezpay.card.CardResult
import org.json.JSONObject

/**
 * Parser chuẩn chargingws/v2 (TheSieuRe / Card2K / GameBank dùng chung).
 * Tách riêng khỏi HTTP để unit test bằng mock JSON.
 */
object ChargingWsParser {

    /**
     * status=1 → SUCCESS, status=99 → PENDING, còn lại → FAILED.
     * Response null/HTML/malformed → FAILED với message thân thiện.
     */
    fun parse(response: String?, fallbackRequestId: String): CardResult {
        if (response.isNullOrBlank()) {
            return CardResult.Failed("Lỗi kết nối API, thẻ chưa bị trừ, vui lòng thử lại")
        }
        return try {
            val json = JSONObject(response)
            when (json.optInt("status", -1)) {
                1 -> CardResult.Success(realPrice = json.optInt("value", json.optInt("amount", 0)))
                99 -> CardResult.Pending(json.optString("request_id", fallbackRequestId))
                else -> CardResult.Failed(json.optString("message", "Thẻ không hợp lệ"))
            }
        } catch (e: Exception) {
            CardResult.Failed("Lỗi kết nối API, thẻ chưa bị trừ, vui lòng thử lại")
        }
    }

    /**
     * Parse kết quả recheck: status=99 vẫn là Pending (tiếp tục chờ).
     */
    fun parseRecheck(response: String?, requestId: String): CardResult = parse(response, requestId)
}
