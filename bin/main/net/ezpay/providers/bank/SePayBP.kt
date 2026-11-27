package net.ezpay.providers.bank

import net.ezpay.config.ProviderConfig
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.logging.Logger

/**
 * SePay — polling GET https://my.sepay.vn/userapi/transactions/list
 * Authorization: Bearer <api-token>
 */
class SePayBP(private val cfg: ProviderConfig, private val logger: Logger) : BankProvider {

    override val name: String get() = "sepay"

    private val baseUrl get() = cfg.string("api-url", "https://my.sepay.vn/userapi/transactions/list").trim()
    private val apiToken get() = cfg.string("api-token").trim()
    private val accountNumber get() = cfg.string("account-number").trim()

    private var warnedNotConfigured = false

    override fun fetchIncoming(): List<IncomingPayment> {
        // Chưa điền token thì đừng gọi API mỗi 20s cho spam console — báo 1 lần rồi thôi
        val token = apiToken
        if (token.isBlank() || token.startsWith("YOUR_")) {
            if (!warnedNotConfigured) {
                warnedNotConfigured = true
                logger.severe("SePay chưa được cấu hình api-token (providers/sepay.yml) — bank sẽ KHÔNG tự cộng point!")
            }
            return emptyList()
        }
        val since = LocalDateTime.now(VN_ZONE).minusHours(24).format(SEPAY_DATE_FMT)
        val url = buildString {
            append(baseUrl)
            append("?limit=50")
            append("&transaction_date_min=").append(HttpUtils.enc(since))
            if (accountNumber.isNotBlank()) append("&account_number=").append(HttpUtils.enc(accountNumber))
        }
        val response = HttpUtils.get(url, mapOf("Authorization" to "Bearer $token")) ?: return emptyList()
        return parse(response, logger)
    }

    companion object {
        private val VN_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
        private val SEPAY_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun parse(response: String, logger: Logger? = null): List<IncomingPayment> = try {
            val json = JSONObject(response)
            val arr: JSONArray? = json.optJSONArray("transactions")
            if (arr == null) {
                val err = json.optString("error", json.optString("message", "")).takeIf {
                    !json.isNull("error") || !json.isNull("message")
                }
                if (!err.isNullOrBlank()) logger?.warning("SePay API trả lỗi: $err")
                emptyList()
            } else buildList {
                for (i in 0 until arr.length()) {
                    val tx = arr.optJSONObject(i) ?: continue
                    val rawAmount = if (tx.isNull("amount_in")) "0" else (tx.opt("amount_in")?.toString() ?: "0")
                    val amountIn = FormatUtils.parseApiAmount(rawAmount)
                    if (amountIn <= 0) continue
                    val idObj = if (tx.isNull("id")) null else tx.opt("id")
                    val id = idObj?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    val content = if (tx.isNull("transaction_content")) "" else tx.optString("transaction_content", "")
                    add(
                        IncomingPayment(
                            txId = "sepay-$id",
                            content = content,
                            amount = amountIn
                        )
                    )
                }
            }
        } catch (e: Exception) {
            logger?.warning("SePay trả về response không hợp lệ: ${e.message}")
            emptyList()
        }
    }
}
