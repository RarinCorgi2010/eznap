package net.ezpay.card

import java.util.UUID
import kotlin.math.floor

enum class CardType(val display: String) {
    VIETTEL("Viettel"), MOBIFONE("Mobifone"), VINAPHONE("Vinaphone"),
    VIETNAMOBILE("Vietnamobile"), ZING("Zing"), GARENA("Garena"),
    VCOIN("Vcoin"), GATE("Gate");

    companion object {
        fun fromString(s: String): CardType? = entries.firstOrNull { it.name.equals(s, true) }
    }
}

data class CardPrice(val price: Int, val basePoint: Int, val commands: List<String>)

data class Card(
    val type: CardType, val price: Int, val seri: String, val pin: String,
    val requestId: String, val logId: Long
)

data class CardWaiting(
    val logId: Long, val uuid: UUID, val playerName: String, val type: CardType,
    val price: Int, val seri: String, val pin: String, val requestId: String, val createdAtMillis: Long
)

sealed class CardResult {
    data class Success(val realPrice: Int) : CardResult()
    data class Pending(val requestId: String) : CardResult()
    data class Failed(val message: String) : CardResult()
}

object PointCalculator {
    fun applyPromo(base: Int, extraRate: Double): Int =
        if (extraRate <= 0.0) base else floor(base * (1.0 + extraRate)).toInt()

    fun basePointFor(price: Int, donateAmounts: Map<Int, Int>): Int =
        donateAmounts[price] ?: (price / 1000)

    fun wrongPricePoint(realPrice: Int, donateAmounts: Map<Int, Int>, penalty: Double): Int =
        floor(basePointFor(realPrice, donateAmounts) * (1.0 - penalty.coerceIn(0.0, 1.0)))
            .toInt().coerceAtLeast(0)

    fun bankPoint(amount: Long, rate: Double, extraRate: Double): Int =
        applyPromo(floor(amount / 1000.0 * rate).toInt(), extraRate)
}
