package net.ezpay.bank

import io.papermc.paper.event.player.PlayerItemFrameChangeEvent
import net.ezpay.config.Language
import net.ezpay.utils.InventoryCompat
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerQuitEvent

/**
 * Khóa map QR trong túi đồ của chủ giao dịch: không cho vứt, cất vào rương/hopper,
 * gắn khung tranh hay rơi ra khi chết — chặn việc tuồn QR cho người khác quét
 * (tiền vào tài khoản nhưng không ai được cộng point).
 */
class QrMapListener(private val language: Language) : Listener {

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDrop(event: PlayerDropItemEvent) {
        if (QRCodeUtil.isQrMap(event.itemDrop.itemStack)) {
            event.isCancelled = true
            language.send(event.player, "bank.qr-locked")
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        // Đang mở inventory ngoài (rương, hopper, ...) — CRAFTING = chỉ mở túi đồ của mình
        if (InventoryCompat.getTopInventory(event)?.type == InventoryType.CRAFTING) return
        val involved = QRCodeUtil.isQrMap(event.currentItem) ||
            QRCodeUtil.isQrMap(event.cursor) ||
            (event.hotbarButton >= 0 && QRCodeUtil.isQrMap(player.inventory.getItem(event.hotbarButton)))
        if (involved) {
            event.isCancelled = true
            language.send(player, "bank.qr-locked")
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDrag(event: InventoryDragEvent) {
        if (InventoryCompat.getTopInventory(event)?.type == InventoryType.CRAFTING) return
        if (QRCodeUtil.isQrMap(event.oldCursor)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onItemFrame(event: PlayerItemFrameChangeEvent) {
        if (event.action == PlayerItemFrameChangeEvent.ItemFrameChangeAction.PLACE &&
            QRCodeUtil.isQrMap(event.itemStack)
        ) {
            event.isCancelled = true
            language.send(event.player, "bank.qr-locked")
        }
    }

    /** Chết không rơi map QR — xóa luôn khỏi drops. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDeath(event: PlayerDeathEvent) {
        event.drops.removeIf { QRCodeUtil.isQrMap(it) }
    }

    /**
     * Chủ giao dịch thoát server — dọn bảng QR VÀ thu map trong túi đồ.
     * Quit event chạy trước khi server lưu inventory nên map bị xóa vĩnh viễn;
     * nếu giao dịch còn hạn, QR sẽ được phát lại khi player vào lại.
     */
    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        QRCodeUtil.removeHolograms(event.player.uniqueId)
        QRCodeUtil.removeQrMapsNow(event.player)
    }
}
