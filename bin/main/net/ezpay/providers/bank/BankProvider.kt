package net.ezpay.providers.bank

/** Một khoản tiền vào phát hiện được từ ngân hàng. */
data class IncomingPayment(
    /** ID giao dịch phía ngân hàng/cổng — dùng làm bank_tx_id chống dupe. */
    val txId: String,
    val content: String,
    val amount: Long
)

/** Thông tin tài khoản/link thanh toán riêng do cổng trả về (như PayOS). */
data class BankOrderDetails(
    val bankCode: String? = null,
    val accountNumber: String? = null,
    val accountName: String? = null,
    val content: String? = null,
    val checkoutUrl: String? = null
)

/**
 * Cổng kiểm tra chuyển khoản. Mọi method BLOCKING — chỉ gọi từ async thread.
 */
interface BankProvider {
    val name: String

    /**
     * Lấy các giao dịch tiền vào gần đây. Trả list rỗng nếu lỗi mạng (không throw).
     * BankManager tự lo khớp content + chống trùng.
     */
    fun fetchIncoming(): List<IncomingPayment>

    /** Hook khi tạo giao dịch (PayOS cần tạo payment link; provider polling thì không cần). */
    fun createTransaction(content: String, amount: Long): BankOrderDetails? = null

    fun orderDetails(content: String): BankOrderDetails? = null

    fun watch(content: String) {}

    fun unwatch(content: String) {}
}
