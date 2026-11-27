package net.ezpay.utils

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Tiện ích định dạng thuần JVM (không phụ thuộc Bukkit) để có thể unit test.
 */
object FormatUtils {

    private val HEX_PATTERN = Regex("&#([A-Fa-f0-9]{6})")
    private const val COLOR_CHARS = "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx"

    /** formatVnd(1250000) -> "1.250.000đ" */
    fun formatVnd(amount: Long): String =
        String.format(Locale.US, "%,d", amount).replace(",", ".") + "đ"

    fun stripAccents(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')

    /** Chuẩn hóa để so khớp nội dung chuyển khoản: bỏ dấu + uppercase + gộp khoảng trắng. */
    fun normalize(s: String): String =
        stripAccents(s).uppercase().replace(Regex("\\s+"), " ").trim()

    /** Dịch mã màu &x và &#RRGGBB sang mã § của Minecraft. */
    fun parseColor(input: String): String {
        val hexed = HEX_PATTERN.replace(input) { m ->
            buildString {
                append("§x")
                m.groupValues[1].forEach { append('§').append(it.lowercaseChar()) }
            }
        }
        val sb = StringBuilder(hexed.length)
        var i = 0
        while (i < hexed.length) {
            val c = hexed[i]
            if (c == '&' && i + 1 < hexed.length && COLOR_CHARS.indexOf(hexed[i + 1]) > -1) {
                sb.append('§').append(hexed[i + 1].lowercaseChar())
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    fun md5(input: String): String =
        MessageDigest.getInstance("MD5")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun hmacSha256Hex(key: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /**
     * Parse số tiền từ API bank — xử lý cả "50000", "50,000", "50.000" (kiểu VN)
     * và "50000.00" (decimal). Trả 0 nếu không parse được.
     */
    fun parseAmount(raw: String): Long {
        var s = raw.trim().replace(",", "")
        // "50000.00" — phần thập phân 1-2 chữ số cuối là decimal, bỏ đi
        val decimalMatch = Regex("^(\\d+)\\.(\\d{1,2})$").find(s)
        s = if (decimalMatch != null) decimalMatch.groupValues[1] else s.replace(".", "")
        return s.toLongOrNull() ?: 0L
    }

    /**
     * Parse số tiền chuẩn từ JSON/API (hỗ trợ số nguyên, thập phân bất kỳ như 50000.000,
     * ký hiệu khoa học 5E4, và dấu phẩy ngăn cách nghìn như 50,000).
     */
    fun parseApiAmount(raw: String): Long {
        val s = raw.trim().replace(",", "")
        if (s.isEmpty()) return 0L
        return try {
            java.math.BigDecimal(s).toLong().coerceAtLeast(0L)
        } catch (_: Exception) {
            0L
        }
    }

    /** Che bí mật, chỉ hiện 4 ký tự cuối — dùng khi log/hiển thị seri, pin. */
    fun maskSecret(s: String): String =
        if (s.length <= 4) "****" else "*".repeat(s.length - 4) + s.takeLast(4)
}
