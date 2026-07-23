package net.ezpay.bank

import java.security.SecureRandom

/**
 * Sinh nội dung chuyển khoản duy nhất: "<prefix><7 ký tự A-Z0-9>".
 * Tách thuần hàm để unit test.
 */
object ContentGenerator {

    private const val CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // bỏ I,O,0,1 dễ nhầm
    private val random = SecureRandom()

    fun generate(prefix: String, length: Int = 7): String = buildString {
        append(prefix)
        repeat(length) { append(CHARS[random.nextInt(CHARS.length)]) }
    }

    /** Sinh đến khi không trùng (kiểm tra qua [exists]), tối đa 10 lần thử. */
    fun generateUnique(prefix: String, exists: (String) -> Boolean): String {
        repeat(10) {
            val content = generate(prefix)
            if (!exists(content)) return content
        }
        // Xác suất trùng 10 lần liên tiếp gần như bằng 0 — thêm timestamp cho chắc
        return generate(prefix) + (System.currentTimeMillis() % 1000)
    }
}
