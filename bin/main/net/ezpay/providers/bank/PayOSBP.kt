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

    private val baseUrl get() = cfg.string("api-url", "https://api-merchant.payos.vn").trim().trimEnd('/')
    private val clientId get() = cfg.string("client-id").trim()
    private val apiKey get() = cfg.string("api-key").trim()
    private val checksumKey get() = cfg.string("checksum-key").trim()
    private val returnUrl get() = cfg.string("return-url", "https://example.com/success").trim()
    private val cancelUrl get() = cfg.string("cancel-url", "https://example.com/cancel").trim()

    /** orderCode -> content, các payment link đang chờ tiền về. */
    private val watching = ConcurrentHashMap<Long, String>()
    private val orderDetailsCache = ConcurrentHashMap<String, BankOrderDetails>()

    private fun headers() = mapOf("x-client-id" to clientId, "x-api-key" to apiKey)

    private var warnedNotConfigured = false

    private fun isConfigured(): Boolean {
        val ok = clientId.isNotBlank() && !clientId.startsWith("YOUR_") &&
            apiKey.isNotBlank() && !apiKey.startsWith("YOUR_") &&
            checksumKey.isNotBlank() && !checksumKey.startsWith("YOUR_")
        if (!ok && !warnedNotConfigured) {
            warnedNotConfigured = true
            logger.severe("PayOS chưa được cấu hình đủ client-id/api-key/checksum-key (providers/payos.yml) — bank sẽ KHÔNG hoạt động!")
        }
        return ok
    }

    override fun createTransaction(content: String, amount: Long): BankOrderDetails? {
        if (!isConfigured()) {
            throw IllegalStateException("PayOS chưa được cấu hình client-id/api-key/checksum-key")
        }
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
            ?: throw IllegalStateException("PayOS: không kết nối được tới API tạo payment link cho $content")
        val json = try {
            JSONObject(response)
        } catch (e: Exception) {
            throw IllegalStateException("PayOS trả về response không hợp lệ: ${e.message}", e)
        }
        val code = json.optString("code")
        if (code != "00") {
            val desc = json.optString("desc", "unknown error")
            logger.warning("PayOS tạo link lỗi ($code): $desc")
            throw IllegalStateException("PayOS tạo link lỗi ($code): $desc")
        }
        val data = json.optJSONObject("data")
            ?: throw IllegalStateException("PayOS trả về data rỗng cho $content")
        val details = BankOrderDetails(
            bankCode = data.optString("bin", "").takeIf { !data.isNull("bin") && it.isNotBlank() },
            accountNumber = data.optString("accountNumber", "").takeIf { !data.isNull("accountNumber") && it.isNotBlank() },
            accountName = data.optString("accountName", "").takeIf { !data.isNull("accountName") && it.isNotBlank() },
            content = data.optString("description", "").takeIf { !data.isNull("description") && it.isNotBlank() },
            checkoutUrl = data.optString("checkoutUrl", "").takeIf { !data.isNull("checkoutUrl") && it.isNotBlank() }
        )
        watching[orderCode] = content
        orderDetailsCache[content] = details
        return details
    }

    override fun orderDetails(content: String): BankOrderDetails? {
        orderDetailsCache[content]?.let { return it }
        if (!isConfigured()) return null
        val orderCode = orderCodeOf(content)
        val response = HttpUtils.get("$baseUrl/v2/payment-requests/$orderCode", headers()) ?: return null
        return try {
            val json = JSONObject(response)
            if (json.optString("code") != "00") return null
            val data = json.optJSONObject("data") ?: return null
            BankOrderDetails(
                bankCode = data.optString("bin", "").takeIf { !data.isNull("bin") && it.isNotBlank() },
                accountNumber = data.optString("accountNumber", "").takeIf { !data.isNull("accountNumber") && it.isNotBlank() },
                accountName = data.optString("accountName", "").takeIf { !data.isNull("accountName") && it.isNotBlank() },
                content = data.optString("description", "").takeIf { !data.isNull("description") && it.isNotBlank() },
                checkoutUrl = data.optString("checkoutUrl", "").takeIf { !data.isNull("checkoutUrl") && it.isNotBlank() }
            ).also { orderDetailsCache[content] = it }
        } catch (_: Exception) {
            null
        }
    }

    override fun fetchIncoming(): List<IncomingPayment> {
        if (watching.isEmpty() || !isConfigured()) return emptyList()
        val result = mutableListOf<IncomingPayment>()
        for ((orderCode, content) in watching.entries.toList()) {
            val response = HttpUtils.get("$baseUrl/v2/payment-requests/$orderCode", headers()) ?: continue
            val status = parseRemoteStatus(response)
            if (status == "CANCELLED" || status == "EXPIRED") {
                watching.remove(orderCode)
                orderDetailsCache.remove(content)
                continue
            }
            val payment = parseStatus(response, orderCode, content, logger) ?: continue
            result += payment
        }
        return result
    }

    /** Đăng ký lại các giao dịch PENDING sau restart. */
    override fun watch(content: String) {
        watching[orderCodeOf(content)] = content
    }

    override fun unwatch(content: String) {
        watching.remove(orderCodeOf(content))
        orderDetailsCache.remove(content)
    }

    companion object {
        /** orderCode PayOS phải là số — băm content thành số dương ổn định. */
        fun orderCodeOf(content: String): Long {
            var h = -3750763034362895579L
            for (c in content) {
                h = h xor c.code.toLong()
                h *= 1099511628211L
            }
            return Math.floorMod(h, 9_000_000_000_000L) + 1
        }

        private fun parseRemoteStatus(response: String): String? = try {
            val json = JSONObject(response)
            val data = json.optJSONObject("data")
            if (json.optString("code") == "00" && data != null) {
                data.optString("status", "").uppercase()
            } else null
        } catch (_: Exception) {
            null
        }

        fun parseStatus(response: String, orderCode: Long, content: String, logger: Logger? = null): IncomingPayment? =
            try {
                val json = JSONObject(response)
                val data = json.optJSONObject("data")
                if (json.optString("code") == "00" && data != null &&
                    data.optString("status").equals("PAID", true)
                ) {
                    val paid = data.optLong("amountPaid", 0L)
                    val amount = if (paid > 0) paid else data.optLong("amount", 0L)
                    IncomingPayment(
                        txId = "payos-$orderCode",
                        content = content,
                        amount = amount
                    )
                } else null
            } catch (e: Exception) {
                logger?.warning("PayOS trả về response không hợp lệ: ${e.message}")
                null
            }
    }
}
