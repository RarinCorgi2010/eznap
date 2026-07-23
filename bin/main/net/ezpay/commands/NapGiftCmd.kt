package net.ezpay.commands

import net.ezpay.bank.BankManager
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.PlayerDataDAO
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import java.util.UUID

/** /napgift <player> <số tiền> — người gọi trả tiền, target nhận quyền lợi. */
class NapGiftCmd(
    private val config: MainConfig,
    private val language: Language,
    private val bankManager: BankManager,
    private val openGiftMenu: (Player, UUID, String) -> Unit,
    private val playerDataDAO: PlayerDataDAO
) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) {
            language.send(sender, "general.player-only")
            return true
        }
        if (!config.bankEnabled && !config.cardEnabled) {
            language.send(sender, "bank.disabled")
            return true
        }
        if (args.size !in 1..2) {
            language.send(sender, "bank.gift-usage")
            return true
        }
        val stored = playerDataDAO.findByName(args[0])
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to args[0])
            return true
        }
        if (stored.uuid == sender.uniqueId) {
            language.send(sender, "bank.gift-self")
            return true
        }
        val targetName = stored.name
        if (args.size == 1) {
            openGiftMenu(sender, stored.uuid, targetName)
        } else {
            if (!config.bankEnabled) {
                language.send(sender, "bank.disabled")
                return true
            }
            val amount = args[1].replace(".", "").replace(",", "").toLongOrNull()
            if (amount == null || amount <= 0) language.send(sender, "bank.gift-usage")
            else bankManager.createGift(sender, stored.uuid, targetName, amount)
        }
        return true
    }

    override fun onTabComplete(
        sender: CommandSender, command: Command, alias: String, args: Array<String>
    ): List<String> = when (args.size) {
        1 -> Bukkit.getOnlinePlayers().asSequence().map { it.name }
            .filter { it.startsWith(args[0], true) }.toList()
        2 -> config.amountsGui.map(Long::toString).filter { it.startsWith(args[1]) }
        else -> emptyList()
    }
}
