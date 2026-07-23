package net.ezpay

import net.ezpay.card.PointCalculator
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class PointCalculatorTest {

    private val donateAmounts = mapOf(
        10_000 to 10, 20_000 to 20, 50_000 to 50,
        100_000 to 100, 200_000 to 200, 500_000 to 500, 1_000_000 to 1000
    )

    @Test
    fun `khong khuyen mai giu nguyen point`() {
        assertEquals(100, PointCalculator.applyPromo(100, 0.0))
    }

    @Test
    fun `khuyen mai 20 phan tram`() {
        assertEquals(120, PointCalculator.applyPromo(100, 0.2))
    }

    @Test
    fun `khuyen mai lam tron xuong`() {
        // 10 * 1.15 = 11.5 -> 11
        assertEquals(11, PointCalculator.applyPromo(10, 0.15))
    }

    @Test
    fun `basePoint lay tu config`() {
        assertEquals(50, PointCalculator.basePointFor(50_000, donateAmounts))
    }

    @Test
    fun `basePoint menh gia la quy doi 1000d bang 1 point`() {
        assertEquals(30, PointCalculator.basePointFor(30_000, donateAmounts))
    }

    @Test
    fun `sai menh gia penalty 50 phan tram`() {
        // Khai 100k nhung the that 50k -> base 50, penalty 0.5 -> 25
        assertEquals(25, PointCalculator.wrongPricePoint(50_000, donateAmounts, 0.5))
    }

    @Test
    fun `sai menh gia penalty 0 giu nguyen`() {
        assertEquals(50, PointCalculator.wrongPricePoint(50_000, donateAmounts, 0.0))
    }

    @Test
    fun `sai menh gia penalty 1 mat het`() {
        assertEquals(0, PointCalculator.wrongPricePoint(50_000, donateAmounts, 1.0))
    }

    @Test
    fun `penalty ngoai khoang bi kep ve 0 den 1`() {
        assertEquals(0, PointCalculator.wrongPricePoint(50_000, donateAmounts, 5.0))
        assertEquals(50, PointCalculator.wrongPricePoint(50_000, donateAmounts, -1.0))
    }

    @Test
    fun `bank point rate 1`() {
        assertEquals(50, PointCalculator.bankPoint(50_000, 1.0, 0.0))
    }

    @Test
    fun `bank point rate 2 va khuyen mai 10 phan tram`() {
        // 50000/1000*2 = 100, +10% = 110
        assertEquals(110, PointCalculator.bankPoint(50_000, 2.0, 0.1))
    }
}
