package net.ezpay.hooks

import org.black_ixx.playerpoints.PlayerPoints
import org.bukkit.Bukkit
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class CreditOutcome { SUCCESS, FAILED, UNKNOWN_TIMEOUT }

interface EconomyHook {
    val name: String
    val requiresMainThread: Boolean get() = true
    fun addPoints(uuid: UUID, amount: Int): Boolean
    fun addPointsOutcome(uuid: UUID, amount: Int): CreditOutcome =
        if (addPoints(uuid, amount)) CreditOutcome.SUCCESS else CreditOutcome.FAILED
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
                "INTERNAL", "MOCK", "STANDALONE", "TEST" -> InternalEconomyHook()
                else -> throw IllegalStateException("economy.type '$type' không hợp lệ (PLAYERPOINTS|COINSENGINE|INTERNAL)")
            }
    }
}

class PlayerPointsHook : EconomyHook {
    override val name = "PlayerPoints"
    private val api get() = try { PlayerPoints.getInstance()?.api } catch (e: Throwable) { null }
    override fun addPoints(uuid: UUID, amount: Int) = api?.give(uuid, amount) ?: false
    override fun balance(uuid: UUID) = api?.look(uuid)?.toDouble() ?: 0.0
    override fun takePoints(uuid: UUID, amount: Int) = api?.take(uuid, amount) ?: false
}

class InternalEconomyHook : EconomyHook {
    override val name = "Internal"
    override val requiresMainThread = false
    private val balances = java.util.concurrent.ConcurrentHashMap<UUID, Double>()
    override fun addPoints(uuid: UUID, amount: Int): Boolean {
        balances.merge(uuid, amount.toDouble()) { a, b -> a + b }
        return true
    }
    override fun balance(uuid: UUID) = balances.getOrDefault(uuid, 0.0)
    override fun takePoints(uuid: UUID, amount: Int): Boolean {
        val cur = balances.getOrDefault(uuid, 0.0)
        if (cur < amount) return false
        balances[uuid] = cur - amount
        return true
    }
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

    override val requiresMainThread: Boolean
        get() = backend == Backend.COINS_ENGINE_LEGACY

    // ── ExcellentEconomy mới ──────────────────────────────────────────────────

    private fun isOperationSuccess(result: Any?): Boolean {
        if (result == null) return false
        for (methodName in arrayOf("success", "bool", "isSuccessful")) {
            val ok = runCatching { result.javaClass.getMethod(methodName).invoke(result) as? Boolean }.getOrNull()
            if (ok != null) return ok
        }
        return result.toString().equals("SUCCESS", ignoreCase = true)
    }

    /** depositAsync(UUID, String, Double) → CompletableFuture<OperationResult> */
    private fun excellentDepositOutcome(uuid: UUID, amount: Double): CreditOutcome {
        val api = excellentApi ?: return CreditOutcome.FAILED
        return try {
            val future = api.javaClass
                .getMethod("depositAsync", UUID::class.java, String::class.java, Double::class.java)
                .invoke(api, uuid, currencyId, amount)
            val result = (future as java.util.concurrent.CompletableFuture<*>)
                .get(5, TimeUnit.SECONDS)
            if (isOperationSuccess(result)) CreditOutcome.SUCCESS else CreditOutcome.FAILED
        } catch (e: java.util.concurrent.TimeoutException) {
            Bukkit.getLogger().severe("[EzPay] ExcellentEconomy deposit timeout sau 5s cho $uuid: ${e.message}")
            CreditOutcome.UNKNOWN_TIMEOUT
        } catch (e: Exception) {
            Bukkit.getLogger().warning("[EzPay] ExcellentEconomy deposit lỗi cho $uuid: ${e.message}")
            CreditOutcome.FAILED
        }
    }

    private fun excellentDeposit(uuid: UUID, amount: Double): Boolean =
        excellentDepositOutcome(uuid, amount) == CreditOutcome.SUCCESS

    /** withdrawAsync(UUID, String, Double) → CompletableFuture<OperationResult> */
    private fun excellentWithdraw(uuid: UUID, amount: Double): Boolean {
        val api = excellentApi ?: return false
        return runCatching {
            val future = api.javaClass
                .getMethod("withdrawAsync", UUID::class.java, String::class.java, Double::class.java)
                .invoke(api, uuid, currencyId, amount)
            val result = (future as java.util.concurrent.CompletableFuture<*>)
                .get(5, TimeUnit.SECONDS)
            isOperationSuccess(result)
        }.onFailure {
            Bukkit.getLogger().warning("[EzPay] ExcellentEconomy withdraw lỗi cho $uuid: ${it.message}")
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
        }.onFailure {
            Bukkit.getLogger().warning("[EzPay] ExcellentEconomy balance lỗi cho $uuid: ${it.message}")
        }.getOrElse { 0.0 }
    }

    // ── CoinsEngine cũ (reflection) ───────────────────────────────────────────

    private fun legacyUser(uuid: UUID): Any? = runCatching {
        legacyApiClass?.getMethod("getUserData", UUID::class.java)?.invoke(null, uuid)
            ?: run {
                val asyncMethod = legacyApiClass?.methods?.firstOrNull {
                    it.name == "getUserDataAsync" && it.parameterCount == 1 && it.parameterTypes[0] == UUID::class.java
                }
                val future = asyncMethod?.invoke(null, uuid) as? java.util.concurrent.CompletableFuture<*>
                future?.get(5, TimeUnit.SECONDS)
            }
    }.onFailure {
        Bukkit.getLogger().warning("[EzPay] CoinsEngine legacy getUserData lỗi cho $uuid: ${it.message}")
    }.getOrNull()

    private fun Any.invokeBalance(method: String, amount: Double? = null): Any? {
        val m = javaClass.methods.first {
            it.name == method && it.parameterCount == if (amount == null) 1 else 2
        }
        return if (amount == null) m.invoke(this, legacyCurrency)
        else m.invoke(this, legacyCurrency, amount)
    }

    // ── Interface ─────────────────────────────────────────────────────────────

    override fun addPoints(uuid: UUID, amount: Int): Boolean =
        addPointsOutcome(uuid, amount) == CreditOutcome.SUCCESS

    override fun addPointsOutcome(uuid: UUID, amount: Int): CreditOutcome {
        return when (backend) {
            Backend.EXCELLENT_ECONOMY   -> excellentDepositOutcome(uuid, amount.toDouble())
            Backend.COINS_ENGINE_LEGACY -> {
                val u = legacyUser(uuid) ?: return CreditOutcome.FAILED
                val ok = runCatching { u.invokeBalance("addBalance", amount.toDouble()); true }.getOrElse { false }
                if (ok) CreditOutcome.SUCCESS else CreditOutcome.FAILED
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
