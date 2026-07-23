package net.ezpay.gui

import net.ezpay.card.PointCalculator
import net.ezpay.config.MainConfig
import net.ezpay.utils.FormatUtils
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/**
 * GUI chọn số tiền chuyển khoản (menu/bank.yml).
 */
class BankAmountGUI(
    private val config: MainConfig,
    private val menu: MenuConfig,
    private val guiManager: GuiManager,
    private val createTransaction: (Player, Long) -> Unit,
    private val customAmountInput: (Player) -> Unit
) {

    fun open(player: Player, titleOverride: String? = null) {
        val def = menu.def
        val inv = Bukkit.createInventory(null, def.rows * 9, titleOverride ?: def.title)
        val actions = mutableMapOf<Int, String>()

        for (item in def.items) {
            val amount = if (item.action.startsWith("select_amount "))
                item.action.removePrefix("select_amount ").trim().toLongOrNull() else null
            val point = amount?.let {
                PointCalculator.bankPoint(it, config.bankRate, config.currentExtraRate())
            } ?: 0

            val stack = item.buildItem(
                FormatUtils.parseColor(applyPlaceholders(item.name, amount, point)),
                item.lore.map { FormatUtils.parseColor(applyPlaceholders(it, amount, point)) }
            )
            inv.setItem(item.slot, stack)
            actions[item.slot] = item.action
        }
        def.applyFiller(inv)

        guiManager.open(player, inv, actions) handler@{ p, action ->
            when {
                action == "close" -> p.closeInventory()
                action == "custom_amount" -> {
                    p.closeInventory()
                    customAmountInput(p)
                }
                action.startsWith("select_amount ") -> {
                    val amount = action.removePrefix("select_amount ").trim().toLongOrNull() ?: return@handler
                    p.closeInventory()
                    createTransaction(p, amount)
                }
            }
        }
    }

    private fun applyPlaceholders(line: String, amount: Long?, point: Int): String = line
        .replace("%amount%", amount?.let { FormatUtils.formatVnd(it) } ?: "")
        .replace("%point%", point.toString())
        .replace("%unit%", config.pointUnit)
        .replace("%khuyenmai%", (config.currentExtraRate() * 100).toInt().toString())
}
