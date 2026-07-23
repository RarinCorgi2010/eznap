package net.ezpay.bank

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
    val payerUuid: UUID? = null
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        expiredAtMillis in 1 until now
}
