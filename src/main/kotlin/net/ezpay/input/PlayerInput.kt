package net.ezpay.input

import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.utils.SchedulerUtils
import net.wesjd.anvilgui.AnvilGUI
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.AsyncPlayerChatEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ChatInput(private val language: Language) : Listener {
    private class Session(
        val timeoutTask: SchedulerUtils.CancellableTask,
        val onInput: (String) -> Unit,
        val onCancel: () -> Unit
    )

    private val sessions = ConcurrentHashMap<UUID, Session>()

    fun prompt(player: Player, promptKey: String, onCancel: () -> Unit = {}, onInput: (String) -> Unit) {
        cancel(player.uniqueId)
        val uuid = player.uniqueId
        val timeoutTask = SchedulerUtils.runSyncLater(60L * 20L) {
            sessions.remove(uuid)?.let {
                org.bukkit.Bukkit.getPlayer(uuid)?.sendMessage(language.msg("input.timeout"))
                it.onCancel()
            }
        }
        sessions[uuid] = Session(timeoutTask, onInput, onCancel)
        language.send(player, promptKey)
        language.send(player, "input.cancel-hint")
    }

    fun cancel(uuid: UUID) {
        sessions.remove(uuid)?.timeoutTask?.cancel()
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onLegacyChat(event: AsyncPlayerChatEvent) {
        val uuid = event.player.uniqueId
        val session = sessions[uuid] ?: return
        event.isCancelled = true
        sessions.remove(uuid)
        session.timeoutTask.cancel()
        val raw = event.message.trim()
        SchedulerUtils.runSync {
            if (raw.equals("huy", true) || raw.equals("hủy", true) || raw.equals("cancel", true)) {
                event.player.sendMessage(language.msg("input.cancelled"))
                session.onCancel()
            } else session.onInput(raw)
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) = cancel(event.player.uniqueId)
}

class AnvilInput(private val plugin: JavaPlugin, private val language: Language) {
    fun prompt(player: Player, titleKey: String, onCancel: () -> Unit = {}, onInput: (String) -> Unit): Boolean {
        return try {
            var completed = false
            AnvilGUI.Builder()
                .plugin(plugin)
                .title(language.raw(titleKey))
                .itemLeft(ItemStack(Material.PAPER).also { st ->
                    st.itemMeta = st.itemMeta?.also { it.setDisplayName(" ") }
                })
                .onClick { slot, stateSnapshot ->
                    if (slot != AnvilGUI.Slot.OUTPUT) return@onClick emptyList()
                    val text = stateSnapshot.text.trim()
                    if (text.isEmpty()) return@onClick listOf(AnvilGUI.ResponseAction.replaceInputText(""))
                    completed = true
                    listOf(AnvilGUI.ResponseAction.close(), AnvilGUI.ResponseAction.run { onInput(text) })
                }
                .onClose { if (!completed) onCancel() }
                .open(player)
            true
        } catch (t: Throwable) {
            plugin.logger.warning("AnvilGUI không tương thích với phiên bản này (${t.message}), tự động chuyển sang chat input.")
            false
        }
    }
}

class CardInputFlow(
    private val config: MainConfig,
    private val language: Language,
    private val chatInput: ChatInput,
    private val anvilInput: AnvilInput,
    private val cardManager: CardManager
) {
    fun start(player: Player, type: CardType, price: Int) =
        askSeri(player, type, price, null, null)

    fun startGift(player: Player, beneficiaryUuid: UUID, beneficiaryName: String, type: CardType, price: Int) =
        askSeri(player, type, price, beneficiaryUuid, beneficiaryName)

    private fun ask(player: Player, key: String, onInput: (String) -> Unit) {
        val anvilSuccess = if (config.useAnvilGui) {
            anvilInput.prompt(player, key, onInput = onInput)
        } else false

        if (!anvilSuccess) {
            chatInput.prompt(player, key, onInput = onInput)
        }
    }

    private fun askSeri(
        player: Player, type: CardType, price: Int,
        beneficiaryUuid: UUID?, beneficiaryName: String?
    ) = ask(player, if (config.useAnvilGui) "input.anvil-seri" else "input.chat-seri") { seri ->
        if (!CardManager.VALID_INPUT.matches(seri)) language.send(player, "card.invalid-format")
        else ask(player, if (config.useAnvilGui) "input.anvil-pin" else "input.chat-pin") { pin ->
            if (beneficiaryUuid != null && beneficiaryName != null)
                cardManager.submitGift(player, beneficiaryUuid, beneficiaryName, type, price, seri, pin)
            else cardManager.submit(player.uniqueId, player.name, type, price, seri, pin)
        }
    }
}
