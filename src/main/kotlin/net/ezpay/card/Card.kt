package net.ezpay.card

/** Thẻ đã được insert log PENDING, sẵn sàng gửi sang provider. */
data class Card(
    val type: CardType,
    val price: Int,
    val seri: String,
    val pin: String,
    val requestId: String,
    val logId: Long
)
