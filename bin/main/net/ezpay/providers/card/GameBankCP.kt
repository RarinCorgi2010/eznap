package net.ezpay.providers.card

import net.ezpay.card.Card
import net.ezpay.card.CardResult
import net.ezpay.card.CardWaiting
import net.ezpay.config.ProviderConfig
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils
import org.json.JSONObject

/**
 * GameBank API — https://gamebank.vn/api
 * charge: POST /card, sign = MD5(api_key + pin + seri)
 */
class GameBankCP(private val cfg: ProviderConfig) : CardProvider {

    override val name: String get() = cfg.name

    private val url get() = cfg.string("api-url", "https://api.gamebank.vn/card")
    private val partnerId get() = cfg.string("partner-id")
    private val partnerKey get() = cfg.string("partner-key")

    override fun charge(card: Card): CardResult {
        val sign = FormatUtils.md5(partnerKey + card.pin + card.seri)
        val response = HttpUtils.postForm(
            url,
            mapOf(
                "telco" to card.type.name,
                "pin" to card.pin,
                "seri" to card.seri,
                "amount" to card.price.toString(),
                "transaction_id" to card.requestId,
                "partner_id" to partnerId,
                "sign" to sign,
                "command" to "charging"
            )
        )
        return parseGameBank(response, card.requestId)
    }

    override fun recheck(waiting: CardWaiting): CardResult {
        val sign = FormatUtils.md5(partnerKey + waiting.requestId)
        val response = HttpUtils.postForm(
            url,
            mapOf(
                "transaction_id" to waiting.requestId,
                "partner_id" to partnerId,
                "sign" to sign,
                "command" to "check"
            )
        )
        return parseGameBank(response, waiting.requestId)
    }

    companion object {
        /**
         * GameBank: code=0/1 tùy phiên bản là success; ưu tiên field "status":
         * SUCCESS / PENDING / FAILED, fallback sang chuẩn chargingws.
         */
        fun parseGameBank(response: String?, requestId: String): CardResult {
            if (response.isNullOrBlank()) {
                return CardResult.Failed("Lỗi kết nối API, thẻ chưa bị trừ, vui lòng thử lại")
            }
            return try {
                val json = JSONObject(response)
                when {
                    json.has("status") && json.get("status") is String -> when (json.getString("status").uppercase()) {
                        "SUCCESS" -> CardResult.Success(json.optInt("value", json.optInt("amount", 0)))
                        "PENDING", "PROCESSING" -> CardResult.Pending(json.optString("transaction_id", requestId))
                        else -> CardResult.Failed(json.optString("message", "Thẻ không hợp lệ"))
                    }
                    else -> ChargingWsParser.parse(response, requestId)
                }
            } catch (e: Exception) {
                CardResult.Failed("Lỗi kết nối API, thẻ chưa bị trừ, vui lòng thử lại")
            }
        }
    }
}
