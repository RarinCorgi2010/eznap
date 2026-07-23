package net.ezpay.card

import java.util.UUID

/** Thẻ PENDING đang chờ đối soát (giữ trong RAM + DB, khôi phục sau restart). */
data class CardWaiting(
    val logId: Long,
    val uuid: UUID,
    val playerName: String,
    val type: CardType,
    val price: Int,
    val seri: String,
    val pin: String,
    val requestId: String,
    val createdAtMillis: Long
)
