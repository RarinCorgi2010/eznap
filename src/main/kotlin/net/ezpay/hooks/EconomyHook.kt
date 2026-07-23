package net.ezpay.hooks

import net.milkbowl.vault.economy.Economy
import org.black_ixx.playerpoints.PlayerPoints
import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

/**
 * Cổng cộng point. Hỗ trợ cộng cho player OFFLINE (resolve bằng UUID, không giữ Player object).
 */
interface EconomyHook {
    val name: String
    fun addPoints(uuid: UUID, amount: Int): Boolean
    fun balance(uuid: UUID): Double
    fun takePoints(uuid: UUID, amount: Int): Boolean

    companion object {
        /** Chọn impl theo config; throw nếu plugin kinh tế chưa cài. */
        fun create(plugin: JavaPlugin, type: String): EconomyHook = when (type.uppercase()) {
            "PLAYERPOINTS" -> {
                if (Bukkit.getPluginManager().getPlugin("PlayerPoints") == null)
                    throw IllegalStateException("economy.type=PLAYERPOINTS nhưng plugin PlayerPoints chưa cài!")
                PlayerPointsHook()
            }
            "VAULT" -> {
                if (Bukkit.getPluginManager().getPlugin("Vault") == null)
                    throw IllegalStateException("economy.type=VAULT nhưng plugin Vault chưa cài!")
                VaultHook()
            }
            else -> throw IllegalStateException("economy.type '$type' không hợp lệ (PLAYERPOINTS|VAULT)")
        }
    }
}

class PlayerPointsHook : EconomyHook {
    override val name = "PlayerPoints"
    private val api = PlayerPoints.getInstance().api

    override fun addPoints(uuid: UUID, amount: Int): Boolean = api.give(uuid, amount)
    override fun balance(uuid: UUID): Double = api.look(uuid).toDouble()
    override fun takePoints(uuid: UUID, amount: Int): Boolean = api.take(uuid, amount)
}

class VaultHook : EconomyHook {
    override val name = "Vault"
    private val economy: Economy =
        Bukkit.getServicesManager().getRegistration(Economy::class.java)?.provider
            ?: throw IllegalStateException("Vault được cài nhưng không có economy provider nào đăng ký!")

    override fun addPoints(uuid: UUID, amount: Int): Boolean {
        val offline = Bukkit.getOfflinePlayer(uuid)
        return economy.depositPlayer(offline, amount.toDouble()).transactionSuccess()
    }

    override fun balance(uuid: UUID): Double = economy.getBalance(Bukkit.getOfflinePlayer(uuid))

    override fun takePoints(uuid: UUID, amount: Int): Boolean =
        economy.withdrawPlayer(Bukkit.getOfflinePlayer(uuid), amount.toDouble()).transactionSuccess()
}
