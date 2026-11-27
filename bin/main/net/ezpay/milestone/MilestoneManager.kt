package net.ezpay.milestone

import net.ezpay.config.Milestones
import net.ezpay.database.DatabaseManager
import net.ezpay.database.exec
import net.ezpay.database.query
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import java.sql.SQLException
import java.util.UUID

class MilestoneManager(
    private val seasonal: Milestones,
    private val total: Milestones,
    private val db: DatabaseManager
) {
    fun check(uuid: UUID, playerName: String, newTotal: Long) {
        checkOne(seasonal, uuid, playerName, newTotal)
        checkOne(total, uuid, playerName, newTotal)
    }

    private fun checkOne(config: Milestones, uuid: UUID, playerName: String, newTotal: Long) {
        if (!config.enabled) return
        for (entry in config.entries) {
            if (newTotal < entry.threshold) break
            val key = config.milestoneKey(entry.threshold)
            if (hasClaimed(uuid, key) || !markClaimed(uuid, key)) continue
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

    fun resetSeasonal(uuid: UUID): Int = db.exec(
        "DELETE FROM ezpay_milestones WHERE uuid = ? AND milestone LIKE ?"
    ) {
        setString(1, uuid.toString())
        setString(2, "${seasonal.keyPrefix}%")
    }

    private fun hasClaimed(uuid: UUID, milestone: String): Boolean = db.query(
        "SELECT 1 FROM ezpay_milestones WHERE uuid = ? AND milestone = ?",
        { setString(1, uuid.toString()); setString(2, milestone) }
    ) { true } == true

    private fun markClaimed(uuid: UUID, milestone: String): Boolean = try {
        db.exec("INSERT INTO ezpay_milestones (uuid, milestone) VALUES (?, ?)") {
            setString(1, uuid.toString()); setString(2, milestone)
        } > 0
    } catch (_: SQLException) { false }
}
