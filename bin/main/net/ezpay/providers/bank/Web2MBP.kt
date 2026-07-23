package net.ezpay.providers.bank

import net.ezpay.config.ProviderConfig
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils
import org.json.JSONObject
import java.util.logging.Logger

/**
 * Web2M — polling lịch sử giao dịch:
 * GET https://api.web2m.com/historyapi/<password>/<account>/<token>
 * Response: { "status": true, "transactions": [ { transactionID, amount, description, type } ] }
 */
class Web2MBP(private val cfg: ProviderConfig, private val logger: Logger) : BankProvider {

    override val name: String get() = "web2m"

    private val apiUrl: String
        get() {
            val explicit = cfg.string("api-url")
            if (explicit.isNotBlank()) return explicit
            val bank = cfg.string("bank", "mb").lowercase()
            val password = cfg.string("password")
            val account = cfg.string("account-number")
            val token = cfg.string("token")
            return "https://api.web2m.com/historyapi$bank/$password/$account/$token"
        }

    private var warnedNotConfigured = false

    override fun fetchIncoming(): List<IncomingPayment> {
        val token = cfg.string("token").trim()
        if (cfg.string("api-url").isBlank() && (token.isBlank() || token.startsWith("YOUR_"))) {
            if (!warnedNotConfigured) {
                warnedNotConfigured = true
                logger.severe("Web2M chưa được cấu hình token (providers/web2m.yml) — bank sẽ KHÔNG tự cộng point!")
            }
            return emptyList()
        }
        val response = HttpUtils.get(apiUrl) ?: return emptyList()
        return parse(response, logger)
    }

    companion object {
        fun parse(response: String, logger: Logger? = null): List<IncomingPayment> = try {
            val json = JSONObject(response)
            val arr = if (json.optBoolean("status", false)) json.optJSONArray("transactions") else null
            if (arr == null) emptyList() else buildList {
                for (i in 0 until arr.length()) {
                    val tx = arr.getJSONObject(i)
                    // Chỉ nhận tiền VÀO ("IN"); một số phiên bản dùng type=+ hoặc creditAmount
                    val type = tx.optString("type", "IN").uppercase()
                    if (type != "IN" && type != "+") continue
                    val amount = FormatUtils.parseAmount(tx.optString("amount", "0"))
                    if (amount <= 0) continue
                    val txId = tx.optString("transactionID", "").ifBlank { tx.opt("id")?.toString() ?: "" }
                    if (txId.isBlank()) continue
                    add(
                        IncomingPayment(
                            txId = "web2m-$txId",
                            content = tx.optString("description", ""),
                            amount = amount
                        )
                    )
                }
            }
        } catch (e: Exception) {
            logger?.warning("Web2M trả về response không hợp lệ: ${e.message}")
            emptyList()
        }
    }
}
