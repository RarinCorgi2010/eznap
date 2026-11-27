package net.ezpay.commands

import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.BankLogDAO
import net.ezpay.database.CardLogDAO
import net.ezpay.database.PlayerDataDAO
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class DonateCmd(private val language: Language, private val openMenu: (Player) -> Unit) : CommandExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val player = sender as? Player
        if (player == null) language.send(sender, "general.player-only") else openMenu(player)
        return true
    }
}

class NapCmd(
    private val config: MainConfig,
    private val language: Language,
    private val openMenu: (Player) -> Unit,
    private val cardManager: CardManager
) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) { sender.sendMessage(language.msg("general.player-only")); return true }
        if (!config.canUseCard(sender)) { language.send(sender, "card.disabled"); return true }
        if (!cardManager.checkSubmitCooldown(sender.uniqueId)) {
            language.send(sender, "card.rate-limit", "max" to config.maxPendingPerPlayer); return true
        }
        if (args.isEmpty()) { openMenu(sender); return true }
        if (args.size != 4) { language.send(sender, "card.usage"); return true }
        val type = CardType.fromString(args[0])
        if (type == null || type !in config.enabledCardTypes) {
            language.send(sender, "card.type-disabled"); return true
        }
        val price = args[1].toIntOrNull()
        if (price == null || price !in config.donateAmounts.keys) {
            language.send(sender, "card.invalid-price"); return true
        }
        cardManager.submit(sender.uniqueId, sender.name, type, price, args[2], args[3])
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>) =
        when (args.size) {
            1 -> config.enabledCardTypes.map { it.name.lowercase() }.filter { it.startsWith(args[0].lowercase()) }
            2 -> config.donateAmounts.keys.sorted().map { it.toString() }.filter { it.startsWith(args[1]) }
            else -> emptyList()
        }
}

class BankCmd(
    private val config: MainConfig,
    private val language: Language,
    private val openMenu: (Player) -> Unit,
    private val bankManager: BankManager
) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) { sender.sendMessage(language.msg("general.player-only")); return true }
        if (!config.canUseBank(sender)) { language.send(sender, "bank.disabled"); return true }
        when {
            args.isEmpty() -> openMenu(sender)
            args[0].equals("check", true) -> bankManager.manualCheck(sender)
            args[0].equals("cancel", true) -> bankManager.cancel(sender)
            else -> {
                val amount = args[0].replace(".", "").replace(",", "").toLongOrNull()
                if (amount == null) language.send(sender, "bank.usage") else bankManager.create(sender, amount)
            }
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>) =
        if (args.size == 1) (listOf("check", "cancel") + config.amountsGui.map { it.toString() })
            .filter { it.startsWith(args[0].lowercase()) }
        else emptyList()
}

class NapGiftCmd(
    private val config: MainConfig,
    private val language: Language,
    private val bankManager: BankManager,
    private val openGiftMenu: (Player, UUID, String) -> Unit,
    private val playerDataDAO: PlayerDataDAO
) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) { language.send(sender, "general.player-only"); return true }
        if (!config.canUseGift(sender)) { language.send(sender, "gift.disabled"); return true }
        if (args.size !in 1..2) { language.send(sender, "bank.gift-usage"); return true }
        val stored = playerDataDAO.resolveByName(args[0])
        if (stored == null) { language.send(sender, "general.player-not-found", "player" to args[0]); return true }
        if (stored.uuid == sender.uniqueId) { language.send(sender, "bank.gift-self"); return true }
        if (args.size == 1) openGiftMenu(sender, stored.uuid, stored.name)
        else {
            if (!config.canUseGiftBank(sender)) { language.send(sender, "bank.disabled"); return true }
            val amount = args[1].replace(".", "").replace(",", "").toLongOrNull()
            if (amount == null || amount <= 0) language.send(sender, "bank.gift-usage")
            else bankManager.createGift(sender, stored.uuid, stored.name, amount)
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>) =
        when (args.size) {
            1 -> Bukkit.getOnlinePlayers().asSequence().map { it.name }
                .filter { it.startsWith(args[0], true) }.toList()
            2 -> config.amountsGui.map(Long::toString).filter { it.startsWith(args[1]) }
            else -> emptyList()
        }
}

class TopNapCmd(private val language: Language, private val leaderBoard: LeaderBoard) : TabExecutor {
    private val periods = mapOf(
        "ngay" to "day", "ngày" to "day", "day" to "day",
        "tuan" to "week", "tuần" to "week", "week" to "week",
        "thang" to "month", "tháng" to "month", "month" to "month",
        "tong" to "total", "tổng" to "total", "total" to "total"
    )

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val period = periods[args.getOrNull(0)?.lowercase() ?: "tổng"]
        if (period == null) { language.send(sender, "top.usage"); return true }
        sender.sendMessage(language.msg("top.header", "period" to language.raw("top.period-$period")))
        val entries = leaderBoard.getTop(period)
        if (entries.isEmpty()) { language.send(sender, "top.empty"); return true }
        entries.forEachIndexed { i, e ->
            sender.sendMessage(language.raw("top.entry",
                "rank" to i + 1, "player" to e.name, "amount" to FormatUtils.formatVnd(e.amount)))
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>) =
        if (args.size == 1) listOf("ngay", "tuan", "thang", "tong").filter { it.startsWith(args[0].lowercase()) }
        else emptyList()
}

class LichSuCmd(
    private val language: Language,
    private val cardLogDAO: CardLogDAO,
    private val bankLogDAO: BankLogDAO
) : CommandExecutor {
    private val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.US)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) { sender.sendMessage(language.msg("general.player-only")); return true }
        val uuid = sender.uniqueId
        SchedulerUtils.runAsync {
            data class Entry(val time: Long, val line: String)
            val cards = cardLogDAO.history(uuid, 0, 10).map { row ->
                Entry(row.createdAt?.time ?: 0L, language.raw("history.card-entry",
                    "time" to fmt.format(row.createdAt ?: Date(0)), "type" to row.cardType,
                    "price" to FormatUtils.formatVnd(row.cardPrice.toLong()),
                    "status" to language.raw("status.${row.status.lowercase()}"), "point" to row.pointGiven))
            }
            val banks = bankLogDAO.history(uuid, 0, 10).map { tx ->
                Entry(tx.createdAtMillis, language.raw("history.bank-entry",
                    "time" to fmt.format(Date(tx.createdAtMillis)),
                    "amount" to FormatUtils.formatVnd(tx.amount),
                    "status" to language.raw("status.${tx.status.lowercase()}"), "point" to tx.pointGiven))
            }
            val merged = (cards + banks).sortedByDescending { it.time }.take(10)
            SchedulerUtils.runSync {
                val p = Bukkit.getPlayer(uuid) ?: return@runSync
                p.sendMessage(language.msg("history.header"))
                if (merged.isEmpty()) language.send(p, "history.empty") else merged.forEach { p.sendMessage(it.line) }
            }
        }
        return true
    }
}
