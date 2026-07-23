package net.ezpay.utils

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.logging.Logger

/**
 * HTTP client dùng chung: timeout 15s, retry 1 lần, không bao giờ throw khi lỗi mạng
 * (trả về null để caller xử lý mềm).
 */
object HttpUtils {

    var logger: Logger? = null

    private val TIMEOUT: Duration = Duration.ofSeconds(15)

    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(TIMEOUT)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    fun enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8)

    fun get(url: String, headers: Map<String, String> = emptyMap()): String? =
        executeWithRetry(url) {
            val b = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET()
            headers.forEach { (k, v) -> b.header(k, v) }
            b.build()
        }

    fun postForm(url: String, params: Map<String, String>, headers: Map<String, String> = emptyMap()): String? =
        executeWithRetry(url) {
            val body = params.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
            val b = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
            headers.forEach { (k, v) -> b.header(k, v) }
            b.build()
        }

    fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()): String? =
        executeWithRetry(url) {
            val b = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
            headers.forEach { (k, v) -> b.header(k, v) }
            b.build()
        }

    /** POST JSON và chỉ trả true khi server xác nhận bằng HTTP 2xx. Dùng cho callback/outbox. */
    fun postJsonOk(url: String, json: String, headers: Map<String, String> = emptyMap()): Boolean {
        repeat(2) { attempt ->
            try {
                val builder = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                headers.forEach { (key, value) -> builder.header(key, value) }
                val response = client.send(builder.build(), HttpResponse.BodyHandlers.discarding())
                if (response.statusCode() in 200..299) return true
                if (response.statusCode() in 400..499) return false
            } catch (e: Exception) {
                if (attempt == 1) warnThrottled(url, "Lỗi callback $url: ${e.message}")
            }
        }
        return false
    }

    /**
     * Chống spam console: polling lặp mỗi vài chục giây nên cùng một lỗi
     * (sai API key, mất mạng...) chỉ log tối đa 1 lần mỗi 5 phút.
     */
    private val lastErrorLog = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val LOG_THROTTLE_MS = 5 * 60_000L

    private fun warnThrottled(url: String, detail: String) {
        val key = try {
            val uri = URI.create(url)
            "${uri.host}${uri.path}|$detail".take(160)
        } catch (e: Exception) {
            detail
        }
        val now = System.currentTimeMillis()
        val last = lastErrorLog[key] ?: 0L
        if (now - last >= LOG_THROTTLE_MS) {
            lastErrorLog[key] = now
            logger?.warning("$detail (cảnh báo lặp lại sẽ bị ẩn trong 5 phút)")
        }
    }

    /** Tải dữ liệu nhị phân (ảnh QR). */
    fun downloadBytes(url: String): ByteArray? {
        repeat(2) { attempt ->
            try {
                val req = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build()
                val resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray())
                if (resp.statusCode() in 200..299) return resp.body()
                warnThrottled(url, "HTTP ${resp.statusCode()} khi tải $url")
            } catch (e: Exception) {
                if (attempt == 1) warnThrottled(url, "Lỗi tải $url: ${e.message}")
            }
        }
        return null
    }

    private fun executeWithRetry(url: String, build: () -> HttpRequest): String? {
        repeat(2) { attempt ->
            try {
                val resp = client.send(build(), HttpResponse.BodyHandlers.ofString())
                val code = resp.statusCode()
                when {
                    code in 200..299 -> return resp.body()
                    // 401/403 = sai/thiếu API key — body thường là HTML, đừng đưa cho parser
                    code == 401 || code == 403 ->  {
                        warnThrottled(url, "HTTP $code từ $url — kiểm tra API key trong providers/*.yml")
                        return null
                    }
                    // 4xx khác không tự khỏi khi retry — trả body để caller parse thông báo lỗi
                    code in 400..499 -> {
                        warnThrottled(url, "HTTP $code từ $url")
                        return resp.body()
                    }
                    else -> warnThrottled(url, "HTTP $code từ $url")
                }
            } catch (e: Exception) {
                if (attempt == 1) warnThrottled(url, "Lỗi kết nối $url: ${e.message}")
            }
        }
        return null
    }
}
