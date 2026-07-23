package net.ezpay.commands

import net.ezpay.config.Language
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.utils.FormatUtils
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor

/**
 * /topnap [ngày|tuần|tháng|tổng] — đọc từ cache LeaderBoard, không chạm DB.
 */
class TopNapCmd(
    private val language: Language,
    private val leaderBoard: LeaderBoard
) : TabExecutor {

    private val periodNames = mapOf(
        "ngay" to "day", "ngày" to "day", "day" to "day",
        "tuan" to "week", "tuần" to "week", "week" to "week",
        "thang" to "month", "tháng" to "month", "month" to "month",
        "tong" to "total", "tổng" to "total", "total" to "total"
    )

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val periodArg = args.getOrNull(0)?.lowercase() ?: "tổng"
        val period = periodNames[periodArg]
        if (period == null) {
            language.send(sender, "top.usage")
            return true
        }
        val periodDisplay = language.raw("top.period-$period")
        sender.sendMessage(language.msg("top.header", "period" to periodDisplay))
        val entries = leaderBoard.getTop(period)
        if (entries.isEmpty()) {
            language.send(sender, "top.empty")
            return true
        }
        entries.forEachIndexed { index, entry ->
            sender.sendMessage(
                language.raw("top.entry",
                    "rank" to index + 1,
                    "player" to entry.name,
                    "amount" to FormatUtils.formatVnd(entry.amount))
            )
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> =
        if (args.size == 1) listOf("ngay", "tuan", "thang", "tong").filter { it.startsWith(args[0].lowercase()) }
        else emptyList()
}
