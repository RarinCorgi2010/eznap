package net.ezpay.gui

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import net.ezpay.utils.InventoryCompat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Registry GUI đang mở: chặn lấy item (click/shift-click/drag), route action string
 * về handler của từng GUI.
 */
class GuiManager : Listener {

    private class Session(
        val inventory: Inventory,
        val actions: Map<Int, String>,
        val handler: (Player, String) -> Unit
    )

    private val sessions = ConcurrentHashMap<UUID, Session>()

    /** PHẢI gọi trên main thread. */
    fun open(player: Player, inventory: Inventory, actions: Map<Int, String>, handler: (Player, String) -> Unit) {
        sessions[player.uniqueId] = Session(inventory, actions, handler)
        player.openInventory(inventory)
    }

    fun close(player: Player) {
        sessions.remove(player.uniqueId)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        val session = sessions[player.uniqueId] ?: return
        val topInventory = InventoryCompat.getTopInventory(event)
        if (topInventory != session.inventory) return

        // Chặn mọi thao tác lấy/di chuyển item trong lúc GUI mở
        event.isCancelled = true

        if (event.clickedInventory != session.inventory) return
        val action = session.actions[event.slot] ?: return
        if (action.isBlank()) return
        session.handler(player, action)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onDrag(event: InventoryDragEvent) {
        val player = event.whoClicked as? Player ?: return
        val session = sessions[player.uniqueId] ?: return
        val topInventory = InventoryCompat.getTopInventory(event)
        if (topInventory == session.inventory) event.isCancelled = true
    }

    @EventHandler
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        val session = sessions[player.uniqueId] ?: return
        if (event.inventory == session.inventory) sessions.remove(player.uniqueId)
    }

    fun closeAll() {
        sessions.keys.toList().forEach { uuid ->
            Bukkit.getPlayer(uuid)?.let { p ->
                net.ezpay.utils.SchedulerUtils.runAtEntity(p) { p.closeInventory() }
            }
        }
        sessions.clear()
    }
}
