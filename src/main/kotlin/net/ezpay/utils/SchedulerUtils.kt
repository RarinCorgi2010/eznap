package net.ezpay.utils

import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Wrapper scheduler Folia-aware:
 * - Paper thường: dùng BukkitScheduler như bình thường.
 * - Folia: "sync" = GlobalRegionScheduler, async = AsyncScheduler,
 *   thao tác entity (inventory/give item) = EntityScheduler của entity đó.
 */
object SchedulerUtils {

    lateinit var plugin: Plugin

    /** Folia không có BukkitScheduler — detect qua class chỉ tồn tại trên Folia. */
    val isFolia: Boolean by lazy {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer")
            true
        } catch (e: ClassNotFoundException) {
            false
        }
    }

    fun interface CancellableTask {
        fun cancel()
    }

    fun init(pl: Plugin) {
        plugin = pl
    }

    /** Chạy trên "main thread": Folia = global region thread, Paper = primary thread. */
    fun runSync(block: () -> Unit) {
        if (isFolia) {
            Bukkit.getGlobalRegionScheduler().execute(plugin) { block() }
        } else if (Bukkit.isPrimaryThread()) {
            block()
        } else {
            Bukkit.getScheduler().runTask(plugin, Runnable { block() })
        }
    }

    fun <T> callSync(timeoutSeconds: Long = 10, block: () -> T): T {
        if (!isFolia && Bukkit.isPrimaryThread()) return block()
        val future = CompletableFuture<T>()
        runSync {
            try {
                future.complete(block())
            } catch (e: Throwable) {
                future.completeExceptionally(e)
            }
        }
        return future.get(timeoutSeconds, TimeUnit.SECONDS)
    }

    fun runSyncLater(delayTicks: Long, block: () -> Unit): CancellableTask =
        if (isFolia) {
            val task = Bukkit.getGlobalRegionScheduler().runDelayed(plugin, { _ -> block() }, delayTicks)
            CancellableTask { task.cancel() }
        } else {
            val task = Bukkit.getScheduler().runTaskLater(plugin, Runnable { block() }, delayTicks)
            CancellableTask { task.cancel() }
        }

    fun runAsync(block: () -> Unit) {
        if (isFolia) {
            Bukkit.getAsyncScheduler().runNow(plugin) { _ -> block() }
        } else {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, Runnable { block() })
        }
    }

    fun runAsyncRepeat(delayTicks: Long, periodTicks: Long, block: () -> Unit): CancellableTask =
        if (isFolia) {
            val task = Bukkit.getAsyncScheduler().runAtFixedRate(
                plugin, { _ -> block() }, delayTicks * 50, periodTicks * 50, TimeUnit.MILLISECONDS
            )
            CancellableTask { task.cancel() }
        } else {
            val task = Bukkit.getScheduler()
                .runTaskTimerAsynchronously(plugin, Runnable { block() }, delayTicks, periodTicks)
            CancellableTask { task.cancel() }
        }

    /**
     * Thao tác trên entity (inventory, give item, openInventory) —
     * Folia bắt buộc chạy trên region thread sở hữu entity đó.
     */
    fun runAtEntity(entity: Entity, block: () -> Unit) {
        if (isFolia) {
            entity.scheduler.run(plugin, { _ -> block() }, null)
        } else {
            runSync(block)
        }
    }

    /** Task lặp trên region thread của entity — tự dừng khi entity biến mất (Folia). */
    fun runAtEntityRepeat(entity: Entity, delayTicks: Long, periodTicks: Long, block: () -> Unit): CancellableTask =
        if (isFolia) {
            val task = entity.scheduler.runAtFixedRate(
                plugin, { _ -> block() }, null, delayTicks.coerceAtLeast(1), periodTicks
            )
            CancellableTask { task?.cancel() }
        } else {
            val task = Bukkit.getScheduler().runTaskTimer(plugin, Runnable { block() }, delayTicks, periodTicks)
            CancellableTask { task.cancel() }
        }

    /** Resolve player theo UUID rồi chạy trên thread hợp lệ với player đó. Bỏ qua nếu offline. */
    fun runAtPlayer(uuid: UUID, block: (Player) -> Unit) {
        runSync {
            val p = Bukkit.getPlayer(uuid) ?: return@runSync
            runAtEntity(p) {
                if (p.isOnline) block(p)
            }
        }
    }

    /** Hủy mọi task của plugin — gọi trong onDisable. */
    fun cancelAll() {
        if (isFolia) {
            Bukkit.getGlobalRegionScheduler().cancelTasks(plugin)
            Bukkit.getAsyncScheduler().cancelTasks(plugin)
        } else {
            Bukkit.getScheduler().cancelTasks(plugin)
        }
    }
}
