package net.ezpay.card

sealed class CardResult {
    /** API xác nhận thẻ đúng — realPrice là mệnh giá thật API trả về (0 nếu API không gửi). */
    data class Success(val realPrice: Int) : CardResult()

    /** Thẻ đang chờ xử lý — cần recheck định kỳ bằng requestId. */
    data class Pending(val requestId: String) : CardResult()

    data class Failed(val message: String) : CardResult()
}
