package net.ezpay.bank

import com.sun.net.httpserver.HttpServer
import net.ezpay.config.MainConfig
import net.ezpay.config.ProviderConfig
import net.ezpay.providers.bank.IncomingPayment
import org.bukkit.plugin.java.JavaPlugin
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * HTTP server nhận webhook SePay/PayOS (bank.mode=webhook).
 * Path bí mật trong config, verify api-key header trước khi xử lý.
 */
class WebhookServer(
    private val plugin: JavaPlugin,
    private val config: MainConfig,
    private val providerConfig: ProviderConfig,
    private val bankManager: BankManager
) {

    private var server: HttpServer? = null
    private var executor: ExecutorService? = null

    fun start() {
        try {
            val expectedKey = providerConfig.string("webhook-api-key").trim()
            if (expectedKey.isBlank() || expectedKey.startsWith("YOUR_")) {
                plugin.logger.severe("Webhook bị tắt: thiếu webhook-api-key hợp lệ.")
                return
            }
            val srv = HttpServer.create(InetSocketAddress(config.webhookPort), 0)
            srv.createContext(config.webhookPath) { exchange ->
                try {
                    if (exchange.requestMethod != "POST") {
                        respond(exchange, 405, "method not allowed")
                        return@createContext
                    }
                    // Verify secret: SePay gửi "Authorization: Apikey <key>"
                    val auth = exchange.requestHeaders.getFirst("Authorization") ?: ""
                    val validHeaders = listOf(expectedKey, "Apikey $expectedKey", "Bearer $expectedKey")
                    if (validHeaders.none { candidate -> secureEquals(auth, candidate) }) {
                        respond(exchange, 401, "unauthorized")
                        return@createContext
                    }
                    val bodyBytes = exchange.requestBody.readNBytes(MAX_BODY_BYTES + 1)
                    if (bodyBytes.size > MAX_BODY_BYTES) {
                        respond(exchange, 413, "payload too large")
                        return@createContext
                    }
                    val body = bodyBytes.toString(Charsets.UTF_8)
                    val payment = parseWebhook(body)
                    if (payment != null) {
                        // Đã ở thread pool riêng (không phải main thread) — xử lý trực tiếp
                        bankManager.handleIncoming(payment)
                        respond(exchange, 200, "{\"success\":true}")
                    } else {
                        respond(exchange, 400, "bad payload")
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
            plugin.logger.info("Webhook server chạy tại port ${config.webhookPort}${config.webhookPath}")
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

        /**
         * Parse payload webhook SePay:
         * { "id": 123, "transferType": "in", "transferAmount": 50000, "content": "NAP ABC123" }
         * PayOS gửi format khác ({ data: { orderCode, amount, description } }) — hỗ trợ cả hai.
         */
        fun parseWebhook(body: String): IncomingPayment? = try {
            val json = JSONObject(body)
            when {
                json.has("transferType") -> {
                    if (!json.optString("transferType").equals("in", true)) null
                    else IncomingPayment(
                        txId = "sepay-" + json.opt("id").toString(),
                        content = json.optString("content", json.optString("transaction_content", "")),
                        amount = json.optLong("transferAmount", 0L)
                    )
                }
                json.has("data") -> {
                    val data = json.getJSONObject("data")
                    IncomingPayment(
                        txId = "payos-" + data.opt("orderCode").toString(),
                        content = data.optString("description", ""),
                        amount = data.optLong("amount", 0L)
                    )
                }
                else -> null
            }?.takeIf { it.amount > 0 }
        } catch (e: Exception) {
            null
        }
    }
}
