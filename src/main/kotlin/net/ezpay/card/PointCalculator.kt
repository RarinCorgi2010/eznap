package net.ezpay.card

import kotlin.math.floor

/** Toàn bộ công thức tính point — thuần hàm để unit test được. */
object PointCalculator {

    /** Áp khuyến mãi: point = base * (1 + extraRate). */
    fun applyPromo(base: Int, extraRate: Double): Int =
        if (extraRate <= 0.0) base else floor(base * (1.0 + extraRate)).toInt()

    /** Point gốc theo mệnh giá; nếu mệnh giá không có trong config thì quy đổi 1000đ = 1 point. */
    fun basePointFor(price: Int, donateAmounts: Map<Int, Int>): Int =
        donateAmounts[price] ?: (price / 1000)

    /** Sai mệnh giá (accept-real): point theo giá trị thật trừ đi phạt. */
    fun wrongPricePoint(realPrice: Int, donateAmounts: Map<Int, Int>, penalty: Double): Int {
        val base = basePointFor(realPrice, donateAmounts)
        return floor(base * (1.0 - penalty.coerceIn(0.0, 1.0))).toInt().coerceAtLeast(0)
    }

    /** Point nạp bank: amount / 1000 * rate, rồi áp khuyến mãi. */
    fun bankPoint(amount: Long, rate: Double, extraRate: Double): Int {
        val base = floor(amount / 1000.0 * rate).toInt()
        return applyPromo(base, extraRate)
    }
}
