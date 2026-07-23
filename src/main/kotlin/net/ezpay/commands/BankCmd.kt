package net.ezpay.commands

import net.ezpay.bank.BankManager
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player

/**
 * /bank [số tiền] | /bank check | /bank cancel
 */
class BankCmd(
    private val config: MainConfig,
    private val language: Language,
    private val openMenu: (Player) -> Unit,
    private val bankManager: BankManager
) : TabExecutor {

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) {
            sender.sendMessage(language.msg("general.player-only"))
            return true
        }
        if (!config.bankEnabled) {
            language.send(sender, "bank.disabled")
            return true
        }
        when {
            args.isEmpty() -> openMenu(sender)
            args[0].equals("check", true) -> bankManager.manualCheck(sender)
            args[0].equals("cancel", true) -> bankManager.cancel(sender)
            else -> {
                val amount = args[0].replace(".", "").replace(",", "").toLongOrNull()
                if (amount == null) {
                    language.send(sender, "bank.usage")
                } else {
                    bankManager.create(sender, amount)
                }
            }
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<String>): List<String> =
        if (args.size == 1) {
            (listOf("check", "cancel") + config.amountsGui.map { it.toString() })
                .filter { it.startsWith(args[0].lowercase()) }
        } else emptyList()
}
