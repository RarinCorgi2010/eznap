package net.ezpay.milestone

import net.ezpay.config.Milestones
import net.ezpay.database.MilestoneDAO
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import java.util.UUID

/**
 * Check + trao mốc đợt (mocnap.yml) và mốc tổng (mocnaptong.yml) sau mỗi giao dịch SUCCESS.
 * Gọi từ ASYNC thread — phần dispatch command tự switch về main thread.
 */
class MilestoneManager(
    private val seasonal: Milestones,
    private val total: Milestones,
    private val milestoneDAO: MilestoneDAO
) {

    /** Gọi sau khi upsertTotal xong. newTotal = tổng nạp mới (thẻ + bank). */
    fun check(uuid: UUID, playerName: String, newTotal: Long) {
        checkOne(seasonal, uuid, playerName, newTotal)
        checkOne(total, uuid, playerName, newTotal)
    }

    private fun checkOne(config: Milestones, uuid: UUID, playerName: String, newTotal: Long) {
        if (!config.enabled) return
        // Vượt nhiều mốc cùng lúc → trao tất cả; DB PRIMARY KEY chống nhận lại
        for (entry in config.entries) {
            if (newTotal < entry.threshold) break
            val key = config.milestoneKey(entry.threshold)
            if (milestoneDAO.hasClaimed(uuid, key)) continue
            if (!milestoneDAO.markClaimed(uuid, key)) continue
            SchedulerUtils.runSync {
                entry.commands.forEach { cmd ->
                    Bukkit.dispatchCommand(
                        Bukkit.getConsoleSender(),
                        cmd.replace("%PLAYER%", playerName)
                            .replace("%MILESTONE%", FormatUtils.formatVnd(entry.threshold))
                    )
                }
                if (entry.message.isNotBlank()) {
                    Bukkit.getPlayer(uuid)?.sendMessage(FormatUtils.parseColor(entry.message))
                }
            }
        }
    }

    fun resetSeasonal(uuid: UUID): Int = milestoneDAO.resetSeasonal(uuid, seasonal.keyPrefix)
}
