package net.ezpay.hooks

import org.black_ixx.playerpoints.PlayerPoints
import org.bukkit.Bukkit
import java.util.UUID
import java.util.concurrent.TimeUnit

interface EconomyHook {
    val name: String
    fun addPoints(uuid: UUID, amount: Int): Boolean
    fun balance(uuid: UUID): Double
    fun takePoints(uuid: UUID, amount: Int): Boolean

    companion object {
        fun create(type: String, currencyId: String = "coins"): EconomyHook =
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
 * Hook cho CoinsEngine / ExcellentEconomy.
 *
 * Ưu tiên phát hiện tự động lúc khởi động:
 *   1. ExcellentEconomy mới (>= 1.x) — lấy API qua Bukkit ServicesManager,
 *      deposit/withdraw dùng CompletableFuture async, block tối đa 5 giây.
 *   2. CoinsEngine cũ — fallback reflection (getUserData / addBalance / removeBalance).
 *
 * Config: economy.currency = id trong currencies/<id>.yml
 */
class CoinsEngineHook(private val currencyId: String) : EconomyHook {

    // ── Phát hiện backend ─────────────────────────────────────────────────────

    private enum class Backend { EXCELLENT_ECONOMY, COINS_ENGINE_LEGACY }

    private val backend: Backend
    private val excellentApi: Any?           // ExcellentEconomyAPI instance (mới)
    private val legacyApiClass: Class<*>?    // CoinsEngineAPI class (cũ, reflection)
    private val legacyCurrency: Any?         // Currency object (cũ)

    init {
        // 1) Thử ExcellentEconomy mới qua ServicesManager
        val excellentApiClass = runCatching {
            Class.forName("su.nightexpress.excellenteconomy.api.ExcellentEconomyAPI")
        }.getOrNull()

        val serviceApiInstance: Any? = if (excellentApiClass != null) {
            runCatching {
                val sm = Bukkit.getServer().servicesManager
                val reg = sm.getRegistration(excellentApiClass)
                reg?.provider
            }.getOrNull()
        } else null

        if (serviceApiInstance != null) {
            // Kiểm tra currency tồn tại
            val hasCurrency = runCatching {
                excellentApiClass!!.getMethod("hasCurrency", String::class.java)
                    .invoke(serviceApiInstance, currencyId) as? Boolean
            }.getOrElse { false } ?: false
            if (!hasCurrency)
                throw IllegalStateException("ExcellentEconomy: không có currency '$currencyId'")

            backend = Backend.EXCELLENT_ECONOMY
            excellentApi = serviceApiInstance
            legacyApiClass = null
            legacyCurrency = null
        } else {
            // 2) Fallback CoinsEngine cũ (static API, reflection)
            val oldApiClass = sequenceOf(
                "su.nightexpress.coinsengine.api.CoinsEngineAPI",
                "su.nightexpress.excellenteconomy.api.ExcellentEconomyAPI"
            ).mapNotNull { runCatching { Class.forName(it) }.getOrNull() }.firstOrNull()
                ?: throw IllegalStateException("Không tìm thấy CoinsEngine/ExcellentEconomy API!")

            val cur = runCatching {
                oldApiClass.getMethod("getCurrency", String::class.java).invoke(null, currencyId)
            }.getOrNull()
                ?: throw IllegalStateException("Không có currency '$currencyId' (xem plugins/CoinsEngine/currencies/)")

            backend = Backend.COINS_ENGINE_LEGACY
            excellentApi = null
            legacyApiClass = oldApiClass
            legacyCurrency = cur
        }
    }

    override val name: String get() = when (backend) {
        Backend.EXCELLENT_ECONOMY   -> "ExcellentEconomy:$currencyId"
        Backend.COINS_ENGINE_LEGACY -> "CoinsEngine(legacy):$currencyId"
    }

    // ── ExcellentEconomy mới ──────────────────────────────────────────────────

    /** depositAsync(UUID, String, Double) → CompletableFuture<OperationResult> */
    private fun excellentDeposit(uuid: UUID, amount: Double): Boolean {
        val api = excellentApi ?: return false
        return runCatching {
            val future = api.javaClass
                .getMethod("depositAsync", UUID::class.java, String::class.java, Double::class.java)
                .invoke(api, uuid, currencyId, amount)
            val result = (future as java.util.concurrent.CompletableFuture<*>)
                .get(5, TimeUnit.SECONDS)
            result?.javaClass?.getMethod("isSuccessful")?.invoke(result) as? Boolean ?: false
        }.getOrElse { false }
    }

    /** withdrawAsync(UUID, String, Double) → CompletableFuture<OperationResult> */
    private fun excellentWithdraw(uuid: UUID, amount: Double): Boolean {
        val api = excellentApi ?: return false
        return runCatching {
            val future = api.javaClass
                .getMethod("withdrawAsync", UUID::class.java, String::class.java, Double::class.java)
                .invoke(api, uuid, currencyId, amount)
            val result = (future as java.util.concurrent.CompletableFuture<*>)
                .get(5, TimeUnit.SECONDS)
            result?.javaClass?.getMethod("isSuccessful")?.invoke(result) as? Boolean ?: false
        }.getOrElse { false }
    }

    /** getBalanceAsync(UUID, String) → CompletableFuture<Double> */
    private fun excellentBalance(uuid: UUID): Double {
        val api = excellentApi ?: return 0.0
        return runCatching {
            val future = api.javaClass
                .getMethod("getBalanceAsync", UUID::class.java, String::class.java)
                .invoke(api, uuid, currencyId)
            (future as java.util.concurrent.CompletableFuture<*>)
                .get(5, TimeUnit.SECONDS) as? Double ?: 0.0
        }.getOrElse { 0.0 }
    }

    // ── CoinsEngine cũ (reflection) ───────────────────────────────────────────

    private fun legacyUser(uuid: UUID): Any? = runCatching {
        legacyApiClass?.getMethod("getUserData", UUID::class.java)?.invoke(null, uuid)
    }.getOrNull()

    private fun Any.invokeBalance(method: String, amount: Double? = null): Any? {
        val m = javaClass.methods.first {
            it.name == method && it.parameterCount == if (amount == null) 1 else 2
        }
        return if (amount == null) m.invoke(this, legacyCurrency)
        else m.invoke(this, legacyCurrency, amount)
    }

    // ── Interface ─────────────────────────────────────────────────────────────

    override fun addPoints(uuid: UUID, amount: Int): Boolean {
        return when (backend) {
            Backend.EXCELLENT_ECONOMY   -> excellentDeposit(uuid, amount.toDouble())
            Backend.COINS_ENGINE_LEGACY -> {
                val u = legacyUser(uuid) ?: return false
                runCatching { u.invokeBalance("addBalance", amount.toDouble()); true }.getOrElse { false }
            }
        }
    }

    override fun balance(uuid: UUID): Double = when (backend) {
        Backend.EXCELLENT_ECONOMY   -> excellentBalance(uuid)
        Backend.COINS_ENGINE_LEGACY ->
            (legacyUser(uuid)?.invokeBalance("getBalance") as? Number)?.toDouble() ?: 0.0
    }

    override fun takePoints(uuid: UUID, amount: Int): Boolean {
        return when (backend) {
            Backend.EXCELLENT_ECONOMY   -> excellentWithdraw(uuid, amount.toDouble())
            Backend.COINS_ENGINE_LEGACY -> {
                val u = legacyUser(uuid) ?: return false
                if (balance(uuid) < amount) return false
                runCatching { u.invokeBalance("removeBalance", amount.toDouble()); true }.getOrElse { false }
            }
        }
    }
}
