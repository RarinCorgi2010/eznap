package net.ezpay.utils

import org.bukkit.event.inventory.InventoryInteractEvent
import org.bukkit.inventory.Inventory

/**
 * Tương thích InventoryView giữa Minecraft 1.20.4 (InventoryView là abstract class)
 * và Minecraft 1.21 - 26.2 (InventoryView là interface).
 */
object InventoryCompat {
    private val getTopInventoryMethod = runCatching {
        val clazz = Class.forName("org.bukkit.inventory.InventoryView")
        clazz.getMethod("getTopInventory").also { it.isAccessible = true }
    }.getOrNull()

    fun getTopInventory(event: InventoryInteractEvent): Inventory? {
        val view = try { event.view } catch (e: Throwable) { return null }
        return try {
            getTopInventoryMethod?.invoke(view) as? Inventory
        } catch (e: Throwable) {
            null
        }
    }
}

