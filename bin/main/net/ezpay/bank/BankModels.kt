package net.ezpay.bank

import java.security.SecureRandom
import java.util.UUID

data class BankTransaction(
    val id: Long,
    val uuid: UUID,
    val playerName: String,
    val amount: Long,
    val content: String,
    val provider: String,
    val bankTxId: String?,
    val status: String,
    val pointGiven: Int,
    val expiredAtMillis: Long,
    val createdAtMillis: Long,
    val source: String = "MINECRAFT",
    val payerDiscordId: String? = null,
    val payerName: String? = null,
    val externalRequestId: String? = null,
    val discordMessageId: String? = null,
    val receivedAmount: Long? = null,
    val payerUuid: UUID? = null,
    val payBankCode: String? = null,
    val payAccountNumber: String? = null,
    val payAccountName: String? = null,
    val payContent: String? = null,
    val payCheckoutUrl: String? = null
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean = expiredAtMillis in 1 until now
}

object ContentGenerator {
    private const val CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    fun generate(prefix: String, length: Int = 7): String = buildString {
        append(prefix)
        repeat(length) { append(CHARS[random.nextInt(CHARS.length)]) }
    }

    fun generateUnique(prefix: String, exists: (String) -> Boolean): String {
        repeat(10) {
            val content = generate(prefix)
            if (!exists(content)) return content
        }
        return generate(prefix) + (System.currentTimeMillis() % 1000)
    }
}
