package net.ezpay.gui

import net.ezpay.card.CardType
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.utils.FormatUtils
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * GUI chọn loại thẻ (menu/loaithe.yml). Loại đang tắt hiện BARRIER "Đang bảo trì".
 */
class CardTypeGUI(
    private val config: MainConfig,
    private val language: Language,
    private val menu: MenuConfig,
    private val guiManager: GuiManager,
    private val openPriceGui: (Player, CardType) -> Unit
) {

    fun open(player: Player, titleOverride: String? = null) {
        val def = menu.def
        val inv = Bukkit.createInventory(null, def.rows * 9, titleOverride ?: def.title)
        val actions = mutableMapOf<Int, String>()

        for (item in def.items) {
            val typeArg = item.action.removePrefix("open_price ").trim()
            val cardType = if (item.action.startsWith("open_price ")) CardType.fromString(typeArg) else null
            val maintenance = cardType != null && cardType !in config.enabledCardTypes

            val stack = if (maintenance) {
                ItemStack(Material.BARRIER).also { st ->
                    st.itemMeta = st.itemMeta?.also { meta ->
                        meta.setDisplayName(item.name)
                        meta.lore = listOf(language.raw("card.maintenance-lore"))
                    }
                }
            } else {
                item.buildItem(item.name, item.lore.map { FormatUtils.parseColor(applyPlaceholders(it)) })
            }
            inv.setItem(item.slot, stack)
            if (!maintenance) actions[item.slot] = item.action
        }
        def.applyFiller(inv)

        guiManager.open(player, inv, actions) { p, action ->
            when {
                action == "close" -> p.closeInventory()
                action.startsWith("open_price ") -> {
                    val type = CardType.fromString(action.removePrefix("open_price ").trim())
                    if (type != null) openPriceGui(p, type)
                }
            }
        }
    }

    private fun applyPlaceholders(line: String): String =
        line.replace("%khuyenmai%", (config.currentExtraRate() * 100).toInt().toString())
}
