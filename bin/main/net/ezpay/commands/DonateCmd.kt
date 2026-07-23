package net.ezpay.commands

import net.ezpay.config.Language
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

class DonateCmd(
    private val language: Language,
    private val openMenu: (Player) -> Unit
) : CommandExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        val player = sender as? Player
        if (player == null) language.send(sender, "general.player-only") else openMenu(player)
        return true
    }
}
