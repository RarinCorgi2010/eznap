package net.ezpay.providers.bank

import net.ezpay.config.ProviderConfig
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.logging.Logger

/**
 * SePay — polling GET https://my.sepay.vn/userapi/transactions/list
 * Authorization: Bearer <api-token>
 */
class SePayBP(private val cfg: ProviderConfig, private val logger: Logger) : BankProvider {

    override val name: String get() = "sepay"

    private val baseUrl get() = cfg.string("api-url", "https://my.sepay.vn/userapi/transactions/list")
    private val apiToken get() = cfg.string("api-token")
    private val accountNumber get() = cfg.string("account-number")

    private var warnedNotConfigured = false

    override fun fetchIncoming(): List<IncomingPayment> {
        // Chưa điền token thì đừng gọi API mỗi 20s cho spam console — báo 1 lần rồi thôi
        val token = apiToken.trim()
        if (token.isBlank() || token.startsWith("YOUR_")) {
            if (!warnedNotConfigured) {
                warnedNotConfigured = true
                logger.severe("SePay chưa được cấu hình api-token (providers/sepay.yml) — bank sẽ KHÔNG tự cộng point!")
            }
            return emptyList()
        }
        val url = buildString {
            append(baseUrl)
            append("?limit=20")
            append("&transaction_date_min=").append(HttpUtils.enc(LocalDate.now().toString() + " 00:00:00"))
            if (accountNumber.isNotBlank()) append("&account_number=").append(HttpUtils.enc(accountNumber))
        }
        val response = HttpUtils.get(url, mapOf("Authorization" to "Bearer $apiToken")) ?: return emptyList()
        return parse(response, logger)
    }

    companion object {
        fun parse(response: String, logger: Logger? = null): List<IncomingPayment> = try {
            val json = JSONObject(response)
            val arr: JSONArray = json.optJSONArray("transactions") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val tx = arr.getJSONObject(i)
                    val amountIn = FormatUtils.parseAmount(tx.optString("amount_in", "0"))
                    if (amountIn <= 0) continue
                    val id = tx.opt("id")?.toString() ?: continue
                    add(
                        IncomingPayment(
                            txId = "sepay-$id",
                            content = tx.optString("transaction_content", ""),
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
