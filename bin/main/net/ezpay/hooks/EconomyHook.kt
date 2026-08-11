package net.ezpay.hooks

import org.black_ixx.playerpoints.PlayerPoints
import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

interface EconomyHook {
    val name: String
    fun addPoints(uuid: UUID, amount: Int): Boolean
    fun balance(uuid: UUID): Double
    fun takePoints(uuid: UUID, amount: Int): Boolean

    companion object {
        fun create(plugin: JavaPlugin, type: String, currencyId: String = "coins"): EconomyHook =
            when (type.uppercase()) {
                "PLAYERPOINTS" -> {
                    if (Bukkit.getPluginManager().getPlugin("PlayerPoints") == null)
                        throw IllegalStateException("economy.type=PLAYERPOINTS nhưng plugin PlayerPoints chưa cài!")
                    PlayerPointsHook()
                }
                "COINSENGINE" -> {
                    if (Bukkit.getPluginManager().getPlugin("CoinsEngine") == null &&
                        Bukkit.getPluginManager().getPlugin("ExcellentEconomy") == null
                    ) throw IllegalStateException("economy.type=COINSENGINE nhưng CoinsEngine/ExcellentEconomy chưa cài!")
                    CoinsEngineHook(currencyId)
                }
                else -> throw IllegalStateException("economy.type '$type' không hợp lệ (PLAYERPOINTS|COINSENGINE)")
            }
    }
}

class PlayerPointsHook : EconomyHook {
    override val name = "PlayerPoints"
    private val api = PlayerPoints.getInstance().api
    override fun addPoints(uuid: UUID, amount: Int) = api.give(uuid, amount)
    override fun balance(uuid: UUID) = api.look(uuid).toDouble()
    override fun takePoints(uuid: UUID, amount: Int) = api.take(uuid, amount)
}

/**
 * Hook CoinsEngine qua API sẵn có (reflection — không cần JAR compile).
 * Config: economy.currency = id trong currencies/<id>.yml
 */
class CoinsEngineHook(currencyId: String) : EconomyHook {
    override val name = "CoinsEngine:$currencyId"

    private val api = sequenceOf(
        "su.nightexpress.coinsengine.api.CoinsEngineAPI",
        "su.nightexpress.excellenteconomy.api.ExcellentEconomyAPI"
    ).mapNotNull { runCatching { Class.forName(it) }.getOrNull() }.firstOrNull()
        ?: throw IllegalStateException("Không tìm thấy CoinsEngine/ExcellentEconomy API!")

    private val currency: Any = api.getMethod("getCurrency", String::class.java).invoke(null, currencyId)
        ?: throw IllegalStateException("Không có currency '$currencyId' (xem plugins/CoinsEngine/currencies/)")

    private fun user(uuid: UUID): Any? =
        api.getMethod("getUserData", UUID::class.java).invoke(null, uuid)

    private fun Any.invokeBalance(method: String, amount: Double? = null): Any? {
        val m = javaClass.methods.first {
            it.name == method && it.parameterCount == if (amount == null) 1 else 2
        }
        return if (amount == null) m.invoke(this, currency) else m.invoke(this, currency, amount)
    }

    override fun addPoints(uuid: UUID, amount: Int): Boolean {
        val u = user(uuid) ?: return false
        u.invokeBalance("addBalance", amount.toDouble())
        return true
    }

    override fun balance(uuid: UUID): Double =
        (user(uuid)?.invokeBalance("getBalance") as? Number)?.toDouble() ?: 0.0

    override fun takePoints(uuid: UUID, amount: Int): Boolean {
        val u = user(uuid) ?: return false
        if (balance(uuid) < amount) return false
        u.invokeBalance("removeBalance", amount.toDouble())
        return true
    }
}
