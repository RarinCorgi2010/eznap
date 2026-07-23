package net.ezpay.commands

import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player

/**
 * /napthe — mở menu (Dialog hoặc GUI tùy server); /napthe <loại> <giá> <seri> <pin> — nạp nhanh CLI.
 */
class NapCmd(
    private val config: MainConfig,
    private val language: Language,
    private val openMenu: (Player) -> Unit,
    private val cardManager: CardManager
) : TabExecutor {

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) {
            sender.sendMessage(language.msg("general.player-only"))
            return true
        }
        if (!config.cardEnabled) {
            language.send(sender, "card.disabled")
            return true
        }
        if (!cardManager.checkSubmitCooldown(sender.uniqueId)) {
            language.send(sender, "card.rate-limit", "max" to config.maxPendingPerPlayer)
            return true
        }
        if (args.isEmpty()) {
            openMenu(sender)
            return true
        }
        if (args.size != 4) {
            language.send(sender, "card.usage")
            return true
        }
        val type = CardType.fromString(args[0])
        if (type == null || type !in config.enabledCardTypes) {
            language.send(sender, "card.type-disabled")
            return true
        }
        val price = args[1].toIntOrNull()
        if (price == null || price !in config.donateAmounts.keys) {
            language.send(sender, "card.invalid-price")
            return true
        }
        cardManager.submit(sender.uniqueId, sender.name, type, price, args[2], args[3])
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> =
        when (args.size) {
            1 -> config.enabledCardTypes.map { it.name.lowercase() }.filter { it.startsWith(args[0].lowercase()) }
            2 -> config.donateAmounts.keys.sorted().map { it.toString() }.filter { it.startsWith(args[1]) }
            else -> emptyList()
        }
}
