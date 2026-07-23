package net.ezpay.providers.card

import net.ezpay.card.Card
import net.ezpay.card.CardResult
import net.ezpay.card.CardWaiting

/**
 * Cổng gạch thẻ. Mọi method đều BLOCKING (gọi HTTP) — chỉ được gọi từ async thread.
 */
interface CardProvider {
    val name: String

    /** Gửi thẻ lên API. Không throw — mọi lỗi trả về CardResult.Failed. */
    fun charge(card: Card): CardResult

    /** Đối soát thẻ PENDING bằng requestId. */
    fun recheck(waiting: CardWaiting): CardResult
}
