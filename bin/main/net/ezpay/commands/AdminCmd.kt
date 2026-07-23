package net.ezpay.commands

import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.BankLogDAO
import net.ezpay.database.CardLogDAO
import net.ezpay.database.PlayerDataDAO
import net.ezpay.hooks.EconomyHook
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.milestone.MilestoneManager
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * /ezpay <reload|give|adddonate|log|check|nap|milestone|khuyenmai|stats> — permission ezpay.admin.
 */
class AdminCmd(
    private val config: MainConfig,
    private val language: Language,
    private val cardLogDAO: CardLogDAO,
    private val bankLogDAO: BankLogDAO,
    private val economy: EconomyHook,
    private val cardManager: CardManager,
    private val bankManager: BankManager,
    private val milestones: MilestoneManager,
    private val playerDataDAO: PlayerDataDAO,
    private val leaderBoard: LeaderBoard,
    private val reloadAll: () -> Unit
) : TabExecutor {

    companion object {
        const val PAGE_SIZE = 10
    }

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (!sender.hasPermission("ezpay.admin")) {
            language.send(sender, "general.no-permission")
            return true
        }
        when (args.getOrNull(0)?.lowercase()) {
            "reload" -> {
                try {
                    reloadAll()
                    language.send(sender, "admin.reloaded")
                } catch (e: Exception) {
                    sender.sendMessage(language.msg("admin.reload-failed", "error" to (e.message ?: "unknown")))
                }
            }
            "give" -> handleGive(sender, args)
            "adddonate" -> handleAddDonate(sender, args)
            "log" -> handleLog(sender, args)
            "nap" -> handleNap(sender, args)
            "check" -> {
                val requestId = args.getOrNull(1)
                if (requestId == null) language.send(sender, "admin.usage-check")
                else cardManager.adminCheck(requestId) { sender.sendMessage(it) }
            }
            "milestone" -> handleMilestone(sender, args)
            "khuyenmai" -> handleKhuyenMai(sender, args)
            "stats" -> handleStats(sender)
            else -> language.sendList(sender, "admin.help")
        }
        return true
    }

    private fun handleGive(sender: CommandSender, args: Array<String>) {
        val target = args.getOrNull(1)
        val point = args.getOrNull(2)?.toIntOrNull()
        if (target == null || point == null || point <= 0) {
            language.send(sender, "admin.usage-give")
            return
        }
        val reason = if (args.size > 3) args.drop(3).joinToString(" ") else "admin give"
        val stored = playerDataDAO.findByName(target)
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to target)
            return
        }
        val uuid = stored.uuid
        SchedulerUtils.runAsync {
            val ok = economy.addPoints(uuid, point)
            SchedulerUtils.runSync {
                if (ok) {
                    language.send(sender, "admin.give-success",
                        "player" to target, "point" to point, "unit" to config.pointUnit)
                    Bukkit.getPlayer(uuid)?.let {
                        language.send(it, "admin.give-received",
                            "point" to point, "unit" to config.pointUnit, "reason" to reason)
                    }
                    Bukkit.getLogger().info("[EzPay] Admin ${sender.name} give $point point cho $target (lý do: $reason)")
                } else {
                    language.send(sender, "admin.give-failed")
                }
            }
        }
    }

    private fun handleAddDonate(sender: CommandSender, args: Array<String>) {
        val target = args.getOrNull(1)
        val amount = args.getOrNull(2)?.replace(".", "")?.replace(",", "")?.toLongOrNull()
        if (target == null || amount == null || amount <= 0) {
            language.send(sender, "admin.usage-adddonate")
            return
        }
        val stored = playerDataDAO.findByName(target)
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to target)
            return
        }
        val uuid = stored.uuid
        val playerName = stored.name
        SchedulerUtils.runAsync {
            try {
                playerDataDAO.addHistoricalDonate(uuid, playerName, amount)
                leaderBoard.refreshNow()
                SchedulerUtils.runSync {
                    language.send(sender, "admin.adddonate-success",
                        "player" to playerName, "amount" to FormatUtils.formatVnd(amount))
                    Bukkit.getLogger().info(
                        "[EzPay] Admin ${sender.name} cộng donate lịch sử $amount cho $playerName"
                    )
                }
            } catch (e: Exception) {
                SchedulerUtils.runSync {
                    language.send(sender, "admin.adddonate-failed", "error" to (e.message ?: "unknown"))
                }
            }
        }
    }

    private fun handleLog(sender: CommandSender, args: Array<String>) {
        val kind = args.getOrNull(1)?.lowercase()
        val target = args.getOrNull(2)
        if (kind !in setOf("card", "bank") || target == null) {
            language.send(sender, "admin.usage-log")
            return
        }
        val page = (args.getOrNull(3)?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val stored = playerDataDAO.findByName(target)
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to target)
            return
        }
        val uuid = stored.uuid

        SchedulerUtils.runAsync {
            val lines: List<String> = if (kind == "card") {
                cardLogDAO.history(uuid, (page - 1) * PAGE_SIZE, PAGE_SIZE).map { row ->
                    language.raw("admin.log-card-entry",
                        "id" to row.id,
                        "time" to (row.createdAt?.let { dateFmt.format(it) } ?: "?"),
                        "type" to row.cardType,
                        "price" to FormatUtils.formatVnd(row.cardPrice.toLong()),
                        "seri" to FormatUtils.maskSecret(row.seri),
                        "pin" to FormatUtils.maskSecret(row.pin),
                        "status" to row.status,
                        "point" to row.pointGiven)
                }
            } else {
                bankLogDAO.history(uuid, (page - 1) * PAGE_SIZE, PAGE_SIZE).map { tx ->
                    language.raw("admin.log-bank-entry",
                        "id" to tx.id,
                        "time" to dateFmt.format(java.util.Date(tx.createdAtMillis)),
                        "amount" to FormatUtils.formatVnd(tx.amount),
                        "content" to tx.content,
                        "status" to tx.status,
                        "point" to tx.pointGiven)
                }
            }
            SchedulerUtils.runSync {
                sender.sendMessage(language.msg("admin.log-header", "player" to target, "page" to page))
                if (lines.isEmpty()) language.send(sender, "admin.log-empty")
                else lines.forEach { sender.sendMessage(it) }
            }
        }
    }

    private fun handleNap(sender: CommandSender, args: Array<String>) {
        val target = args.getOrNull(1)
        val amount = args.getOrNull(2)?.replace(".", "")?.toLongOrNull()
        if (target == null || amount == null || amount <= 0) {
            language.send(sender, "admin.usage-nap")
            return
        }
        val stored = playerDataDAO.findByName(target)
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to target)
            return
        }
        bankManager.simulate(stored.uuid, stored.name, amount)
        language.send(sender, "admin.nap-triggered",
            "player" to target, "amount" to FormatUtils.formatVnd(amount))
    }

    private fun handleMilestone(sender: CommandSender, args: Array<String>) {
        if (!args.getOrNull(1).equals("reset", true) || args.getOrNull(2) == null) {
            language.send(sender, "admin.usage-milestone")
            return
        }
        val target = args[2]
        val stored = playerDataDAO.findByName(target)
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to target)
            return
        }
        SchedulerUtils.runAsync {
            val removed = milestones.resetSeasonal(stored.uuid)
            SchedulerUtils.runSync {
                language.send(sender, "admin.milestone-reset", "player" to target, "count" to removed)
            }
        }
    }

    private fun handleKhuyenMai(sender: CommandSender, args: Array<String>) {
        val rate = args.getOrNull(1)?.toDoubleOrNull()
        if (rate == null || rate < 0 || args.size < 4) {
            language.send(sender, "admin.usage-khuyenmai")
            return
        }
        val dateStr = "${args[2]} ${args[3]}"
        val until = MainConfig.parseDate(dateStr)
        if (until <= System.currentTimeMillis()) {
            language.send(sender, "admin.khuyenmai-invalid-date")
            return
        }
        config.setPromo(rate, until)
        language.send(sender, "admin.khuyenmai-set",
            "percent" to (rate * 100).toInt(), "until" to dateStr)
    }

    private fun handleStats(sender: CommandSender) {
        SchedulerUtils.runAsync {
            val cardDay = cardLogDAO.statsSince("1 ngày")
            val cardWeek = cardLogDAO.statsSince("7 ngày")
            val cardMonth = cardLogDAO.statsSince("30 ngày")
            val bankDay = bankLogDAO.statsSince(1)
            val bankWeek = bankLogDAO.statsSince(7)
            val bankMonth = bankLogDAO.statsSince(30)
            val pendingCards = cardLogDAO.countPendingAll()
            val pendingBanks = bankLogDAO.countPendingAll()

            SchedulerUtils.runSync {
                sender.sendMessage(language.msg("admin.stats-header"))
                sender.sendMessage(language.raw("admin.stats-line",
                    "period" to language.raw("top.period-day"),
                    "count" to (cardDay.first + bankDay.first),
                    "amount" to FormatUtils.formatVnd(cardDay.second + bankDay.second)))
                sender.sendMessage(language.raw("admin.stats-line",
                    "period" to language.raw("top.period-week"),
                    "count" to (cardWeek.first + bankWeek.first),
                    "amount" to FormatUtils.formatVnd(cardWeek.second + bankWeek.second)))
                sender.sendMessage(language.raw("admin.stats-line",
                    "period" to language.raw("top.period-month"),
                    "count" to (cardMonth.first + bankMonth.first),
                    "amount" to FormatUtils.formatVnd(cardMonth.second + bankMonth.second)))
                sender.sendMessage(language.raw("admin.stats-pending",
                    "cards" to pendingCards, "banks" to pendingBanks))
            }
        }
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> {
        if (!sender.hasPermission("ezpay.admin")) return emptyList()
        return when (args.size) {
            1 -> listOf("reload", "give", "adddonate", "log", "check", "nap", "milestone", "khuyenmai", "stats")
                .filter { it.startsWith(args[0].lowercase()) }
            2 -> when (args[0].lowercase()) {
                "log" -> listOf("card", "bank").filter { it.startsWith(args[1].lowercase()) }
                "milestone" -> listOf("reset").filter { it.startsWith(args[1].lowercase()) }
                "give", "adddonate", "nap" -> Bukkit.getOnlinePlayers().map { it.name }
                    .filter { it.startsWith(args[1], true) }
                else -> emptyList()
            }
            3 -> when (args[0].lowercase()) {
                "log", "milestone" -> Bukkit.getOnlinePlayers().map { it.name }
                    .filter { it.startsWith(args[2], true) }
                else -> emptyList()
            }
            else -> emptyList()
        }
    }
}
