package net.ezpay.input

import net.ezpay.config.Language
import net.ezpay.utils.SchedulerUtils
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.AsyncPlayerChatEvent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Nhập liệu qua chat: timeout 60s, gõ "huy" để hủy.
 * Chat event là ASYNC — callback được đưa về main thread.
 */
class ChatInput(private val language: Language) : Listener {

    private class Session(
        val prompt: String,
        val timeoutTask: SchedulerUtils.CancellableTask,
        val onInput: (String) -> Unit,
        val onCancel: () -> Unit
    )

    private val sessions = ConcurrentHashMap<UUID, Session>()

    companion object {
        const val TIMEOUT_TICKS = 60L * 20L
    }

    /** PHẢI gọi trên main thread. */
    fun prompt(player: Player, promptKey: String, onInput: (String) -> Unit, onCancel: () -> Unit = {}) {
        cancel(player.uniqueId)
        val uuid = player.uniqueId
        val timeoutTask = SchedulerUtils.runSyncLater(TIMEOUT_TICKS) {
            sessions.remove(uuid)?.let {
                org.bukkit.Bukkit.getPlayer(uuid)?.sendMessage(language.msg("input.timeout"))
                it.onCancel()
            }
        }
        sessions[uuid] = Session(promptKey, timeoutTask, onInput, onCancel)
        language.send(player, promptKey)
        language.send(player, "input.cancel-hint")
    }

    fun isWaiting(uuid: UUID): Boolean = sessions.containsKey(uuid)

    fun cancel(uuid: UUID) {
        sessions.remove(uuid)?.timeoutTask?.cancel()
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onLegacyChat(event: AsyncPlayerChatEvent) {
        handleChat(event.player, event.message.trim()) { event.isCancelled = true }
    }

    private fun handleChat(player: Player, raw: String, cancel: () -> Unit) {
        val uuid = player.uniqueId
        val session = sessions[uuid] ?: return
        cancel()
        sessions.remove(uuid)
        session.timeoutTask.cancel()

        SchedulerUtils.runSync {
            if (raw.equals("huy", true) || raw.equals("hủy", true) || raw.equals("cancel", true)) {
                player.sendMessage(language.msg("input.cancelled"))
                session.onCancel()
            } else {
                session.onInput(raw)
            }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        cancel(event.player.uniqueId)
    }
}
