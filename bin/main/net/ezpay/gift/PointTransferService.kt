package net.ezpay.gift

import net.ezpay.config.Language
import net.ezpay.hooks.EconomyHook
import net.ezpay.database.PlayerDataDAO
import org.bukkit.Bukkit
import org.bukkit.entity.Player

class PointTransferService(
    private val economy: EconomyHook,
    private val language: Language,
    private val pointUnit: String,
    private val playerDataDAO: PlayerDataDAO
) {
    fun transfer(sender: Player, targetInput: String, amount: Int) {
        val stored = playerDataDAO.findByName(targetInput)
        if (stored == null) {
            language.send(sender, "general.player-not-found", "player" to targetInput)
            return
        }
        if (stored.uuid == sender.uniqueId) {
            language.send(sender, "gift.point-self")
            return
        }
        if (amount <= 0) {
            language.send(sender, "gift.point-invalid")
            return
        }
        if (economy.balance(sender.uniqueId) < amount) {
            language.send(sender, "gift.point-insufficient", "balance" to economy.balance(sender.uniqueId).toLong())
            return
        }
        if (!economy.takePoints(sender.uniqueId, amount)) {
            language.send(sender, "gift.point-failed")
            return
        }
        if (!economy.addPoints(stored.uuid, amount)) {
            economy.addPoints(sender.uniqueId, amount)
            language.send(sender, "gift.point-failed")
            return
        }
        val targetName = stored.name
        language.send(sender, "gift.point-sent", "point" to amount, "unit" to pointUnit, "player" to targetName)
        Bukkit.getPlayer(stored.uuid)?.let {
            language.send(it, "gift.point-received", "point" to amount, "unit" to pointUnit, "player" to sender.name)
        }
    }
}
