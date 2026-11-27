package net.ezpay.bank

import com.sun.net.httpserver.HttpServer
import net.ezpay.config.MainConfig
import net.ezpay.config.ProviderConfig
import net.ezpay.providers.bank.IncomingPayment
import net.ezpay.utils.FormatUtils
import org.bukkit.plugin.java.JavaPlugin
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * HTTP server nhận webhook SePay/PayOS (bank.mode=webhook).
 * Path bí mật trong config, verify api-key header (SePay) hoặc HMAC signature (PayOS) trước khi xử lý.
 */
class WebhookServer(
    private val plugin: JavaPlugin,
    private val config: MainConfig,
    private val providerConfig: ProviderConfig,
    private val bankManager: BankManager
) {

    private var server: HttpServer? = null
    private var executor: ExecutorService? = null

    sealed class WebhookParseResult {
        data class Payment(val payment: IncomingPayment) : WebhookParseResult()
        data object Ignored : WebhookParseResult()
        data object Invalid : WebhookParseResult()
    }

    fun start() {
        try {
            val expectedKey = providerConfig.string("webhook-api-key").trim()
                .takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
            val checksumKey = providerConfig.string("checksum-key").trim()
                .takeIf { config.bankProvider == "payos" && it.isNotBlank() && !it.startsWith("YOUR_") }
            if (expectedKey == null && checksumKey == null) {
                plugin.logger.severe(
                    if (config.bankProvider == "payos")
                        "Webhook PayOS bị tắt: thiếu checksum-key (hoặc webhook-api-key) hợp lệ trong providers/payos.yml."
                    else
                        "Webhook bị tắt: thiếu webhook-api-key hợp lệ."
                )
                return
            }
            val rawPath = config.webhookPath.trim().ifBlank { "/ezpay/callback" }
            val path = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
            val srv = HttpServer.create(InetSocketAddress(config.webhookPort), 0)
            srv.createContext(path) { exchange ->
                try {
                    if (!exchange.requestMethod.equals("POST", ignoreCase = true)) {
                        respond(exchange, 405, "method not allowed")
                        return@createContext
                    }
                    val bodyBytes = exchange.requestBody.readNBytes(MAX_BODY_BYTES + 1)
                    if (bodyBytes.size > MAX_BODY_BYTES) {
                        respond(exchange, 413, "payload too large")
                        return@createContext
                    }
                    val body = bodyBytes.toString(Charsets.UTF_8)
                    val headerAuthorized = expectedKey != null && isHeaderAuthorized(
                        exchange.requestHeaders.getFirst("Authorization")
                            ?: exchange.requestHeaders.getFirst("X-Api-Key")
                            ?: "",
                        expectedKey
                    )
                    val payosAuthorized = checksumKey != null && verifyPayOSSignature(body, checksumKey)
                    if (!headerAuthorized && !payosAuthorized) {
                        respond(exchange, 401, "unauthorized")
                        return@createContext
                    }
                    when (val parsed = parseWebhookResult(body)) {
                        is WebhookParseResult.Payment -> {
                            // Đã ở thread pool riêng (không phải main thread) — xử lý trực tiếp
                            bankManager.handleIncoming(parsed.payment)
                            respond(exchange, 200, "{\"success\":true}")
                        }
                        WebhookParseResult.Ignored -> {
                            respond(exchange, 200, "{\"success\":true,\"ignored\":true}")
                        }
                        WebhookParseResult.Invalid -> {
                            respond(exchange, 400, "bad payload")
                        }
                    }
                } catch (e: Exception) {
                    plugin.logger.warning("Lỗi xử lý webhook: ${e.message}")
                    respond(exchange, 500, "error")
                }
            }
            val pool = Executors.newFixedThreadPool(2) { task ->
                Thread(task, "EzPay-Webhook").apply { isDaemon = true }
            }
            executor = pool
            srv.executor = pool
            srv.start()
            server = srv
            plugin.logger.info("Webhook server chạy tại port ${config.webhookPort}$path")
        } catch (e: Exception) {
            plugin.logger.severe("Không mở được webhook server port ${config.webhookPort}: ${e.message}")
        }
    }

    fun stop() {
        server?.stop(0)
        server = null
        executor?.shutdown()
        try {
            if (executor?.awaitTermination(3, TimeUnit.SECONDS) == false) executor?.shutdownNow()
        } catch (_: InterruptedException) {
            executor?.shutdownNow()
            Thread.currentThread().interrupt()
        }
        executor = null
    }

    private fun respond(exchange: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    companion object {
        private const val MAX_BODY_BYTES = 64 * 1024
        private fun secureEquals(actual: String, expected: String): Boolean = MessageDigest.isEqual(
            actual.toByteArray(StandardCharsets.UTF_8),
            expected.toByteArray(StandardCharsets.UTF_8)
        )

        fun isHeaderAuthorized(rawHeader: String, expectedKey: String): Boolean {
            val trimmed = rawHeader.trim()
            if (trimmed.isEmpty()) return false
            val token = when {
                trimmed.startsWith("Apikey ", ignoreCase = true) -> trimmed.substring(7).trim()
                trimmed.startsWith("Bearer ", ignoreCase = true) -> trimmed.substring(7).trim()
                else -> trimmed
            }
            return secureEquals(token, expectedKey)
        }

        fun verifyPayOSSignature(body: String, checksumKey: String): Boolean {
            return try {
                val json = JSONObject(body)
                val data = json.optJSONObject("data") ?: return false
                val signature = if (json.isNull("signature")) "" else json.optString("signature", "").trim()
                if (signature.isBlank()) return false
                val signData = data.keys().asSequence().sorted().joinToString("&") { key ->
                    val raw = data.opt(key)
                    val valueStr = when (raw) {
                        null, JSONObject.NULL -> ""
                        is JSONObject, is JSONArray -> raw.toString()
                        else -> raw.toString()
                    }
                    "$key=$valueStr"
                }
                val computed = FormatUtils.hmacSha256Hex(checksumKey, signData)
                secureEquals(computed.lowercase(), signature.lowercase())
            } catch (_: Exception) {
                false
            }
        }

        private fun optNonBlankString(obj: JSONObject, vararg keys: String): String {
            for (k in keys) {
                if (obj.isNull(k)) continue
                val v = obj.opt(k)?.toString()?.trim().orEmpty()
                if (v.isNotEmpty()) return v
            }
            return ""
        }

        fun parseWebhookResult(body: String): WebhookParseResult = try {
            val json = JSONObject(body)
            when {
                json.has("transferType") -> {
                    if (!json.optString("transferType", "").equals("in", true)) {
                        WebhookParseResult.Ignored
                    } else {
                        val id = optNonBlankString(json, "id")
                        val amount = FormatUtils.parseApiAmount(optNonBlankString(json, "transferAmount", "amount"))
                        if (id.isEmpty() || amount <= 0) WebhookParseResult.Ignored
                        else WebhookParseResult.Payment(
                            IncomingPayment(
                                txId = "sepay-$id",
                                content = optNonBlankString(json, "content", "transaction_content"),
                                amount = amount
                            )
                        )
                    }
                }
                json.has("data") -> {
                    val data = json.optJSONObject("data")
                    if (data == null) {
                        WebhookParseResult.Invalid
                    } else if (json.has("success") && !json.optBoolean("success", true)) {
                        WebhookParseResult.Ignored
                    } else if (json.has("code") && json.optString("code", "00") != "00") {
                        WebhookParseResult.Ignored
                    } else {
                        val orderCode = optNonBlankString(data, "orderCode")
                        val amount = FormatUtils.parseApiAmount(optNonBlankString(data, "amount"))
                        if (orderCode.isEmpty() || amount <= 0) WebhookParseResult.Ignored
                        else WebhookParseResult.Payment(
                            IncomingPayment(
                                txId = "payos-$orderCode",
                                content = optNonBlankString(data, "description"),
                                amount = amount
                            )
                        )
                    }
                }
                else -> WebhookParseResult.Invalid
            }
        } catch (_: Exception) {
            WebhookParseResult.Invalid
        }

        /**
         * Parse payload webhook SePay:
         * { "id": 123, "transferType": "in", "transferAmount": 50000, "content": "NAP ABC123" }
         * PayOS gửi format khác ({ data: { orderCode, amount, description } }) — hỗ trợ cả hai.
         */
        fun parseWebhook(body: String): IncomingPayment? =
            (parseWebhookResult(body) as? WebhookParseResult.Payment)?.payment
    }
}
