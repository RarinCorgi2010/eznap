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
            val explicit = cfg.string("api-url").trim()
            if (explicit.isNotBlank()) return explicit
            val bank = HttpUtils.enc(cfg.string("bank", "mb").trim().lowercase())
            val password = HttpUtils.enc(cfg.string("password").trim())
            val account = HttpUtils.enc(cfg.string("account-number").trim())
            val token = HttpUtils.enc(cfg.string("token").trim())
            return "https://api.web2m.com/historyapi$bank/$password/$account/$token"
        }

    private var warnedNotConfigured = false

    override fun fetchIncoming(): List<IncomingPayment> {
        val token = cfg.string("token").trim()
        if (cfg.string("api-url").trim().isBlank() && (token.isBlank() || token.startsWith("YOUR_"))) {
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
            val statusOk = json.optBoolean("status", false) ||
                json.optBoolean("success", false) ||
                json.optInt("status", 0) == 1 ||
                json.optString("status", "").equals("success", true)
            val arr = if (statusOk) json.optJSONArray("transactions") else null
            if (arr == null) emptyList() else buildList {
                for (i in 0 until arr.length()) {
                    val tx = arr.optJSONObject(i) ?: continue
                    // Chỉ nhận tiền VÀO ("IN" / "+" / "CREDIT"); nếu null/thiếu mặc định "IN"
                    val type = if (tx.isNull("type")) "IN" else tx.optString("type", "IN").trim().uppercase()
                    if (type.isNotEmpty() && type != "IN" && type != "+" && type != "CREDIT") continue
                    val rawAmount = if (!tx.isNull("amount")) tx.opt("amount")?.toString()
                    else if (!tx.isNull("creditAmount")) tx.opt("creditAmount")?.toString()
                    else "0"
                    var amount = FormatUtils.parseApiAmount(rawAmount ?: "0")
                    if (amount <= 0 && !tx.isNull("creditAmount")) {
                        amount = FormatUtils.parseApiAmount(tx.opt("creditAmount")?.toString() ?: "0")
                    }
                    if (amount <= 0) continue
                    val txId = (if (tx.isNull("transactionID")) "" else tx.optString("transactionID", "")).trim()
                        .ifBlank { (if (tx.isNull("id")) null else tx.opt("id")?.toString())?.trim() ?: "" }
                    if (txId.isBlank()) continue
                    val desc = if (tx.isNull("description")) "" else tx.optString("description", "")
                    add(
                        IncomingPayment(
                            txId = "web2m-$txId",
                            content = desc,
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
