package net.ezpay.gui

import org.bukkit.Bukkit
import org.bukkit.entity.Player

class GiftGUI(
    private val guiManager: GuiManager,
    private val menu: MenuConfig,
    private val openPoint: (Player) -> Unit,
    private val openCardGift: (Player) -> Unit,
    private val openBankGift: (Player) -> Unit,
    private val back: (Player) -> Unit
) {
    fun open(player: Player) {
        val def = menu.def
        val inv = Bukkit.createInventory(null, def.rows * 9, def.title)
        val actions = mutableMapOf<Int, String>()
        for (item in def.items) {
            inv.setItem(item.slot, item.buildItem(item.name, item.lore))
            actions[item.slot] = item.action
        }
        def.applyFiller(inv)
        guiManager.open(player, inv, actions) { p, action ->
            p.closeInventory()
            when (action) {
                "open_point_gift" -> openPoint(p)
                "open_card_gift" -> openCardGift(p)
                "open_bank_gift" -> openBankGift(p)
                "back" -> back(p)
            }
        }
    }
}
