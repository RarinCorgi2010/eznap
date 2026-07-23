package net.ezpay.hooks

import me.clip.placeholderapi.expansion.PlaceholderExpansion
import net.ezpay.config.MainConfig
import net.ezpay.database.PlayerDataDAO
import net.ezpay.database.PlayerTotals
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.OfflinePlayer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * PlaceholderAPI expansion. Placeholder gọi từ main thread nên tổng cá nhân
 * được cache và refresh async định kỳ (30s) — không query DB trên main thread.
 */
class PapiExpansion(
    private val config: MainConfig,
    private val playerDataDAO: PlayerDataDAO,
    private val leaderBoard: LeaderBoard,
    private val pluginVersion: String
) : PlaceholderExpansion() {

    private val totalsCache = ConcurrentHashMap<UUID, PlayerTotals>()
    private val rankCache = ConcurrentHashMap<UUID, Int>()

    override fun getIdentifier(): String = "ezpay"
    override fun getAuthor(): String = "EzPay"
    override fun getVersion(): String = pluginVersion
    override fun persist(): Boolean = true

    fun startCacheRefresh() {
        SchedulerUtils.runAsyncRepeat(20L, 600L) {
            totalsCache.keys.toList().forEach { uuid ->
                totalsCache[uuid] = playerDataDAO.getTotals(uuid)
                rankCache[uuid] = playerDataDAO.getRank(uuid)
            }
        }
    }

    override fun onRequest(player: OfflinePlayer?, params: String): String? {
        val p = params.lowercase()

        // Placeholder top không cần player
        parseTop(p)?.let { return it }

        if (p == "khuyenmai") return (config.currentExtraRate() * 100).toInt().toString()

        val uuid = player?.uniqueId ?: return null
        val totals = totalsCache.getOrPut(uuid) {
            // Miss lần đầu: nạp async cho lần sau, trả 0 tạm để không block main thread
            SchedulerUtils.runAsync {
                totalsCache[uuid] = playerDataDAO.getTotals(uuid)
                rankCache[uuid] = playerDataDAO.getRank(uuid)
            }
            PlayerTotals(0, 0, 0)
        }

        return when (p) {
            "total" -> totals.total.toString()
            "total_card" -> totals.totalCard.toString()
            "total_bank" -> totals.totalBank.toString()
            "total_formatted" -> FormatUtils.formatVnd(totals.total)
            "point_total" -> totals.totalPoint.toString()
            "rank" -> (rankCache[uuid] ?: 0).toString()
            else -> null
        }
    }

    /** top_name_<n> | top_value_<n> | top_name_day_<n> | top_value_week_<n> ... */
    private fun parseTop(p: String): String? {
        if (!p.startsWith("top_")) return null
        val parts = p.split("_")
        // top_name_3 (tổng) hoặc top_name_day_3
        val kind = parts.getOrNull(1) ?: return null
        if (kind != "name" && kind != "value") return null
        val (period, rankStr) = when (parts.size) {
            3 -> "total" to parts[2]
            4 -> parts[2] to parts[3]
            else -> return null
        }
        if (period !in LeaderBoard.PERIODS) return null
        val rank = rankStr.toIntOrNull() ?: return null
        val entry = leaderBoard.get(period, rank) ?: return if (kind == "name") "---" else "0"
        return if (kind == "name") entry.name else FormatUtils.formatVnd(entry.amount)
    }
}
