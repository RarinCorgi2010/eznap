package net.ezpay.commands

import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.BankLogDAO
import net.ezpay.database.CardLogDAO
import net.ezpay.database.PlayerDataDAO
import net.ezpay.database.StoredPlayer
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
import java.util.Date
import java.util.Locale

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

    private val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
    private fun date(d: Date) = fmt.format(d)

    private fun resolve(sender: CommandSender, name: String?): StoredPlayer? {
        if (name == null) return null
        val stored = playerDataDAO.resolveByName(name)
        if (stored == null) language.send(sender, "general.player-not-found", "player" to name)
        return stored
    }

    private fun asyncReply(sender: CommandSender, work: () -> List<String>) {
        SchedulerUtils.runAsync {
            val lines = try { work() } catch (e: Exception) {
                listOf(language.msg("admin.adddonate-failed", "error" to (e.message ?: "unknown")))
            }
            SchedulerUtils.runSync { lines.forEach { sender.sendMessage(it) } }
        }
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (!sender.hasPermission("ezpay.admin")) { language.send(sender, "general.no-permission"); return true }
        when (args.getOrNull(0)?.lowercase()) {
            "reload" -> try {
                reloadAll(); language.send(sender, "admin.reloaded")
            } catch (e: Exception) {
                sender.sendMessage(language.msg("admin.reload-failed", "error" to (e.message ?: "unknown")))
            }
            "give" -> {
                val point = args.getOrNull(2)?.toIntOrNull()
                if (point == null || point <= 0) { language.send(sender, "admin.usage-give"); return true }
                val stored = resolve(sender, args.getOrNull(1)) ?: return true
                val reason = args.drop(3).joinToString(" ").ifBlank { "admin give" }
                SchedulerUtils.runAsync {
                    val ok = try {
                        if (economy.requiresMainThread) SchedulerUtils.callSync { economy.addPoints(stored.uuid, point) }
                        else economy.addPoints(stored.uuid, point)
                    } catch (e: Exception) { false }
                    SchedulerUtils.runSync {
                        if (!ok) { language.send(sender, "admin.give-failed"); return@runSync }
                        language.send(sender, "admin.give-success",
                            "player" to stored.name, "point" to point, "unit" to config.pointUnit)
                        Bukkit.getPlayer(stored.uuid)?.let {
                            language.send(it, "admin.give-received",
                                "point" to point, "unit" to config.pointUnit, "reason" to reason)
                        }
                        Bukkit.getLogger().info("[EzPay] Admin ${sender.name} give $point point cho ${stored.name} ($reason)")
                    }
                }
            }
            "adddonate" -> {
                val amount = args.getOrNull(2)?.replace(".", "")?.replace(",", "")?.toLongOrNull()
                if (amount == null || amount <= 0) { language.send(sender, "admin.usage-adddonate"); return true }
                val stored = resolve(sender, args.getOrNull(1)) ?: return true
                asyncReply(sender) {
                    playerDataDAO.addHistoricalDonate(stored.uuid, stored.name, amount)
                    leaderBoard.refreshNow()
                    Bukkit.getLogger().info("[EzPay] Admin ${sender.name} cộng donate lịch sử $amount cho ${stored.name}")
                    listOf(language.msg("admin.adddonate-success",
                        "player" to stored.name, "amount" to FormatUtils.formatVnd(amount)))
                }
            }
            "setdonate" -> {
                val amount = args.getOrNull(2)?.replace(".", "")?.replace(",", "")?.toLongOrNull()
                if (amount == null || amount < 0) { language.send(sender, "admin.usage-setdonate"); return true }
                val stored = resolve(sender, args.getOrNull(1)) ?: return true
                asyncReply(sender) {
                    val old = playerDataDAO.getTotals(stored.uuid)
                    playerDataDAO.setTotalDonate(stored.uuid, stored.name, amount)
                    leaderBoard.refreshNow()
                    Bukkit.getLogger().info(
                        "[EzPay] Admin ${sender.name} setdonate ${stored.name}: ${old.total} → $amount"
                    )
                    listOf(language.msg("admin.setdonate-success",
                        "player" to stored.name,
                        "old" to FormatUtils.formatVnd(old.total),
                        "amount" to FormatUtils.formatVnd(amount)))
                }
            }
            "log" -> {
                val kind = args.getOrNull(1)?.lowercase()
                if (kind !in setOf("card", "bank") || args.getOrNull(2) == null) {
                    language.send(sender, "admin.usage-log"); return true
                }
                val page = (args.getOrNull(3)?.toIntOrNull() ?: 1).coerceAtLeast(1)
                val stored = resolve(sender, args[2]) ?: return true
                asyncReply(sender) {
                    val offset = (page - 1) * 10
                    val lines = if (kind == "card") {
                        cardLogDAO.history(stored.uuid, offset, 10).map { row ->
                            language.raw("admin.log-card-entry",
                                "id" to row.id, "time" to (row.createdAt?.let(::date) ?: "?"),
                                "type" to row.cardType, "price" to FormatUtils.formatVnd(row.cardPrice.toLong()),
                                "seri" to FormatUtils.maskSecret(row.seri), "pin" to FormatUtils.maskSecret(row.pin),
                                "status" to row.status, "point" to row.pointGiven)
                        }
                    } else {
                        bankLogDAO.history(stored.uuid, offset, 10).map { tx ->
                            language.raw("admin.log-bank-entry",
                                "id" to tx.id, "time" to date(Date(tx.createdAtMillis)),
                                "amount" to FormatUtils.formatVnd(tx.amount), "content" to tx.content,
                                "status" to tx.status, "point" to tx.pointGiven)
                        }
                    }
                    listOf(language.msg("admin.log-header", "player" to stored.name, "page" to page)) +
                        if (lines.isEmpty()) listOf(language.msg("admin.log-empty")) else lines
                }
            }
            "check" -> {
                val id = args.getOrNull(1)
                if (id == null) language.send(sender, "admin.usage-check")
                else cardManager.adminCheck(id) { sender.sendMessage(it) }
            }
            "nap" -> {
                val amount = args.getOrNull(2)?.replace(".", "")?.toLongOrNull()
                if (amount == null || amount <= 0) { language.send(sender, "admin.usage-nap"); return true }
                val stored = resolve(sender, args.getOrNull(1)) ?: return true
                bankManager.simulate(stored.uuid, stored.name, amount)
                language.send(sender, "admin.nap-triggered",
                    "player" to stored.name, "amount" to FormatUtils.formatVnd(amount))
            }
            "milestone" -> {
                if (!args.getOrNull(1).equals("reset", true) || args.getOrNull(2) == null) {
                    language.send(sender, "admin.usage-milestone"); return true
                }
                val stored = resolve(sender, args[2]) ?: return true
                asyncReply(sender) {
                    listOf(language.msg("admin.milestone-reset",
                        "player" to stored.name, "count" to milestones.resetSeasonal(stored.uuid)))
                }
            }
            "khuyenmai" -> {
                val rate = args.getOrNull(1)?.toDoubleOrNull()
                if (rate == null || rate < 0 || args.size < 4) {
                    language.send(sender, "admin.usage-khuyenmai"); return true
                }
                val dateStr = "${args[2]} ${args[3]}"
                val until = MainConfig.parseDate(dateStr)
                if (until <= System.currentTimeMillis()) {
                    language.send(sender, "admin.khuyenmai-invalid-date"); return true
                }
                config.setPromo(rate, until)
                language.send(sender, "admin.khuyenmai-set", "percent" to (rate * 100).toInt(), "until" to dateStr)
            }
            "stats" -> asyncReply(sender) {
                fun sum(days: Int, cardKey: String): Pair<Int, Long> {
                    val c = cardLogDAO.statsSince(cardKey)
                    val b = bankLogDAO.statsSince(days)
                    return (c.first + b.first) to (c.second + b.second)
                }
                val day = sum(1, "1 ngày"); val week = sum(7, "7 ngày"); val month = sum(30, "30 ngày")
                listOf(
                    language.msg("admin.stats-header"),
                    language.raw("admin.stats-line", "period" to language.raw("top.period-day"),
                        "count" to day.first, "amount" to FormatUtils.formatVnd(day.second)),
                    language.raw("admin.stats-line", "period" to language.raw("top.period-week"),
                        "count" to week.first, "amount" to FormatUtils.formatVnd(week.second)),
                    language.raw("admin.stats-line", "period" to language.raw("top.period-month"),
                        "count" to month.first, "amount" to FormatUtils.formatVnd(month.second)),
                    language.raw("admin.stats-pending",
                        "cards" to cardLogDAO.countPendingAll(), "banks" to bankLogDAO.countPendingAll())
                )
            }
            else -> language.sendList(sender, "admin.help")
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> {
        if (!sender.hasPermission("ezpay.admin")) return emptyList()
        val online = { Bukkit.getOnlinePlayers().map { it.name }.filter { it.startsWith(args.last(), true) } }
        return when (args.size) {
            1 -> listOf("reload", "give", "adddonate", "setdonate", "log", "check", "nap", "milestone", "khuyenmai", "stats")
                .filter { it.startsWith(args[0].lowercase()) }
            2 -> when (args[0].lowercase()) {
                "log" -> listOf("card", "bank").filter { it.startsWith(args[1].lowercase()) }
                "milestone" -> listOf("reset").filter { it.startsWith(args[1].lowercase()) }
                "give", "adddonate", "setdonate", "nap" -> online()
                else -> emptyList()
            }
            3 -> if (args[0].lowercase() in setOf("log", "milestone")) online() else emptyList()
            else -> emptyList()
        }
    }
}
