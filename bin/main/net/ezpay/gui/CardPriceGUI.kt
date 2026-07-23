package net.ezpay.gui

import net.ezpay.card.CardType
import net.ezpay.card.PointCalculator
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.utils.FormatUtils
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/**
 * GUI chọn mệnh giá (menu/menhgia.yml) — lore hiện point đã tính khuyến mãi.
 */
class CardPriceGUI(
    private val config: MainConfig,
    private val language: Language,
    private val menu: MenuConfig,
    private val guiManager: GuiManager,
    private val startInput: (Player, CardType, Int) -> Unit,
    private val backAction: ((Player) -> Unit)? = null
) {

    fun open(player: Player, type: CardType, titleOverride: String? = null) {
        val def = menu.def
        val inv = Bukkit.createInventory(null, def.rows * 9, titleOverride ?: def.title)
        val actions = mutableMapOf<Int, String>()
        val extraRate = config.currentExtraRate()

        for (item in def.items) {
            val price = if (item.action.startsWith("select_price "))
                item.action.removePrefix("select_price ").trim().toIntOrNull() else null

            // Mệnh giá không có trong config → bỏ qua
            if (price != null && price !in config.donateAmounts.keys) continue

            val point = price?.let {
                PointCalculator.applyPromo(PointCalculator.basePointFor(it, config.donateAmounts), extraRate)
            } ?: 0

            val stack = item.buildItem(
                FormatUtils.parseColor(applyPlaceholders(item.name, price, point)),
                item.lore.map { FormatUtils.parseColor(applyPlaceholders(it, price, point)) }
            )
            inv.setItem(item.slot, stack)
            actions[item.slot] = item.action
        }
        def.applyFiller(inv)

        guiManager.open(player, inv, actions) handler@{ p, action ->
            when {
                action == "close" -> p.closeInventory()
                action == "back" -> {
                    p.closeInventory()
                    backAction?.invoke(p) ?: Bukkit.dispatchCommand(p, "napthe")
                }
                action.startsWith("select_price ") -> {
                    val price = action.removePrefix("select_price ").trim().toIntOrNull() ?: return@handler
                    p.closeInventory()
                    startInput(p, type, price)
                }
            }
        }
    }

    private fun applyPlaceholders(line: String, price: Int?, point: Int): String = line
        .replace("%price%", price?.let { FormatUtils.formatVnd(it.toLong()) } ?: "")
        .replace("%point%", point.toString())
        .replace("%unit%", config.pointUnit)
        .replace("%khuyenmai%", (config.currentExtraRate() * 100).toInt().toString())
}
