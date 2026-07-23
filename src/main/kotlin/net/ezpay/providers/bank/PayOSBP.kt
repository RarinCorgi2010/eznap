package net.ezpay.providers.bank

import net.ezpay.config.ProviderConfig
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

/**
 * PayOS — REST API https://api-merchant.payos.vn
 * - createTransaction: POST /v2/payment-requests (tạo payment link, orderCode = số từ content)
 * - fetchIncoming: GET /v2/payment-requests/{orderCode} cho từng order đang theo dõi
 *
 * Signature tạo link: HMAC_SHA256(checksum-key,
 *   "amount=<a>&cancelUrl=<c>&description=<d>&orderCode=<o>&returnUrl=<r>")
 */
class PayOSBP(private val cfg: ProviderConfig, private val logger: Logger) : BankProvider {

    override val name: String get() = "payos"

    private val baseUrl get() = cfg.string("api-url", "https://api-merchant.payos.vn")
    private val clientId get() = cfg.string("client-id")
    private val apiKey get() = cfg.string("api-key")
    private val checksumKey get() = cfg.string("checksum-key")
    private val returnUrl get() = cfg.string("return-url", "https://example.com/success")
    private val cancelUrl get() = cfg.string("cancel-url", "https://example.com/cancel")

    /** orderCode -> content, các payment link đang chờ tiền về. */
    private val watching = ConcurrentHashMap<Long, String>()

    private fun headers() = mapOf("x-client-id" to clientId, "x-api-key" to apiKey)

    private var warnedNotConfigured = false

    private fun isConfigured(): Boolean {
        val ok = clientId.isNotBlank() && !clientId.startsWith("YOUR_") &&
            apiKey.isNotBlank() && !apiKey.startsWith("YOUR_")
        if (!ok && !warnedNotConfigured) {
            warnedNotConfigured = true
            logger.severe("PayOS chưa được cấu hình client-id/api-key (providers/payos.yml) — bank sẽ KHÔNG tự cộng point!")
        }
        return ok
    }

    override fun createTransaction(content: String, amount: Long) {
        if (!isConfigured()) return
        val orderCode = orderCodeOf(content)
        val description = content.take(25) // PayOS giới hạn 25 ký tự
        val signData = "amount=$amount&cancelUrl=$cancelUrl&description=$description" +
            "&orderCode=$orderCode&returnUrl=$returnUrl"
        val signature = FormatUtils.hmacSha256Hex(checksumKey, signData)
        val body = JSONObject()
            .put("orderCode", orderCode)
            .put("amount", amount)
            .put("description", description)
            .put("returnUrl", returnUrl)
            .put("cancelUrl", cancelUrl)
            .put("signature", signature)
            .toString()
        val response = HttpUtils.postJson("$baseUrl/v2/payment-requests", body, headers())
        if (response == null) {
            logger.warning("PayOS: không tạo được payment link cho $content")
            return
        }
        try {
            val json = JSONObject(response)
            if (json.optString("code") == "00") {
                watching[orderCode] = content
            } else {
                logger.warning("PayOS tạo link lỗi: ${json.optString("desc")}")
            }
        } catch (e: Exception) {
            logger.warning("PayOS trả về response không hợp lệ: ${e.message}")
        }
    }

    override fun fetchIncoming(): List<IncomingPayment> {
        if (watching.isEmpty() || !isConfigured()) return emptyList()
        val result = mutableListOf<IncomingPayment>()
        for ((orderCode, content) in watching) {
            val response = HttpUtils.get("$baseUrl/v2/payment-requests/$orderCode", headers()) ?: continue
            val payment = parseStatus(response, orderCode, content, logger) ?: continue
            result += payment
            watching.remove(orderCode)
        }
        return result
    }

    /** Đăng ký lại các giao dịch PENDING sau restart. */
    fun watch(content: String) {
        watching[orderCodeOf(content)] = content
    }

    fun unwatch(content: String) {
        watching.remove(orderCodeOf(content))
    }

    companion object {
        /** orderCode PayOS phải là số — băm content thành số dương ổn định. */
        fun orderCodeOf(content: String): Long {
            var h = 1125899906842597L
            for (c in content) h = 31 * h + c.code
            return Math.floorMod(h, 9_000_000_000_000L) + 1
        }

        fun parseStatus(response: String, orderCode: Long, content: String, logger: Logger? = null): IncomingPayment? =
            try {
                val json = JSONObject(response)
                val data = json.optJSONObject("data")
                if (json.optString("code") == "00" && data != null &&
                    data.optString("status").equals("PAID", true)
                ) {
                    IncomingPayment(
                        txId = "payos-$orderCode",
                        content = content,
                        amount = data.optLong("amountPaid", data.optLong("amount", 0L))
                    )
                } else null
            } catch (e: Exception) {
                logger?.warning("PayOS trả về response không hợp lệ: ${e.message}")
                null
            }
    }
}
