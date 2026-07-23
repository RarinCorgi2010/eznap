package net.ezpay.leaderboard

import net.ezpay.database.PlayerDataDAO
import net.ezpay.database.TopEntry
import net.ezpay.utils.SchedulerUtils
import java.util.concurrent.ConcurrentHashMap

/**
 * Cache top ngày/tuần/tháng/tổng — refresh mỗi 5 phút async, đọc từ main thread an toàn.
 */
class LeaderBoard(private val playerDataDAO: PlayerDataDAO) {

    companion object {
        const val TOP_LIMIT = 10
        val PERIODS = listOf("day", "week", "month", "total")
    }

    private val cache = ConcurrentHashMap<String, List<TopEntry>>()

    fun startAutoRefresh() {
        // 5 phút = 6000 ticks; lần đầu chạy sau 1 giây
        SchedulerUtils.runAsyncRepeat(20L, 6000L) { refreshNow() }
    }

    /** Refresh ngay (blocking DB) — chỉ gọi từ async thread. */
    fun refreshNow() {
        PERIODS.forEach { period ->
            cache[period] = playerDataDAO.getTopDonators(period, TOP_LIMIT)
        }
    }

    fun refreshAsync() {
        SchedulerUtils.runAsync { refreshNow() }
    }

    /** rank 1-based. Đọc từ cache, không chạm DB — an toàn trên main thread. */
    fun get(period: String, rank: Int): TopEntry? = cache[period]?.getOrNull(rank - 1)

    fun getTop(period: String): List<TopEntry> = cache[period] ?: emptyList()
}
