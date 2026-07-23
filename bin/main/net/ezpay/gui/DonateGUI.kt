package net.ezpay.gui

import net.ezpay.config.MainConfig
import net.ezpay.utils.FormatUtils
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/**
 * Menu tổng hợp (menu/donate.yml): chọn nạp thẻ hoặc chuyển khoản.
 * Item của tính năng đang tắt trong config sẽ bị ẩn.
 */
class DonateGUI(
    private val config: MainConfig,
    private val menu: MenuConfig,
    private val guiManager: GuiManager,
    private val openCard: (Player) -> Unit,
    private val openBank: (Player) -> Unit,
    private val openGift: ((Player) -> Unit)? = null
) {

    fun open(player: Player, titleOverride: String? = null) {
        val def = menu.def
        val inv = Bukkit.createInventory(null, def.rows * 9, titleOverride ?: def.title)
        val actions = mutableMapOf<Int, String>()

        for (item in def.items) {
            if (item.action == "open_card" && !config.cardEnabled) continue
            if (item.action == "open_bank" && !config.bankEnabled) continue
            inv.setItem(item.slot, item.buildItem(item.name, item.lore.map { FormatUtils.parseColor(it) }))
            actions[item.slot] = item.action
        }
        def.applyFiller(inv)

        guiManager.open(player, inv, actions) { p, action ->
            when (action) {
                "close" -> p.closeInventory()
                "open_card" -> {
                    p.closeInventory()
                    openCard(p)
                }
                "open_bank" -> {
                    p.closeInventory()
                    openBank(p)
                }
                "open_gift" -> {
                    p.closeInventory()
                    openGift?.invoke(p)
                }
            }
        }
    }
}
