package net.ezpay.card

/** Một mệnh giá thẻ được cấu hình trong config.yml (donate-amounts / donate-commands). */
data class CardPrice(
    val price: Int,
    val basePoint: Int,
    val commands: List<String>
)
