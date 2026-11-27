package net.ezpay.gui

import net.ezpay.card.CardType
import net.ezpay.card.PointCalculator
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.utils.FormatUtils
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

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
        val promo = (config.currentExtraRate() * 100).toInt().toString()
        for (item in def.items) {
            val type = item.action.removePrefix("open_price ").takeIf { item.action.startsWith("open_price ") }
                ?.let { CardType.fromString(it.trim()) }
            val maintenance = type != null && type !in config.enabledCardTypes
            inv.setItem(item.slot, if (maintenance) {
                ItemStack(Material.BARRIER).also { st ->
                    st.itemMeta = st.itemMeta?.also {
                        it.setDisplayName(item.name)
                        it.lore = listOf(language.raw("card.maintenance-lore"))
                    }
                }
            } else item.buildItem(item.name, item.lore.map {
                FormatUtils.parseColor(it.replace("%khuyenmai%", promo))
            }))
            if (!maintenance) actions[item.slot] = item.action
        }
        def.applyFiller(inv)
        guiManager.open(player, inv, actions) { p, action ->
            when {
                action == "close" -> p.closeInventory()
                action.startsWith("open_price ") ->
                    CardType.fromString(action.removePrefix("open_price ").trim())?.let { openPriceGui(p, it) }
            }
        }
    }
}

class CardPriceGUI(
    private val config: MainConfig,
    private val language: Language,
    private val menu: MenuConfig,
    private val guiManager: GuiManager,
    private val backAction: ((Player) -> Unit)? = null,
    private val startInput: (Player, CardType, Int) -> Unit
) {
    fun open(player: Player, type: CardType, titleOverride: String? = null) {
        val def = menu.def
        val inv = Bukkit.createInventory(null, def.rows * 9, titleOverride ?: def.title)
        val actions = mutableMapOf<Int, String>()
        val extra = config.currentExtraRate()
        for (item in def.items) {
            val price = item.action.removePrefix("select_price ").takeIf { item.action.startsWith("select_price ") }
                ?.trim()?.toIntOrNull()
            if (price != null && price !in config.donateAmounts.keys) continue
            val point = price?.let {
                PointCalculator.applyPromo(PointCalculator.basePointFor(it, config.donateAmounts), extra)
            } ?: 0
            fun ph(s: String) = FormatUtils.parseColor(s
                .replace("%price%", price?.let { FormatUtils.formatVnd(it.toLong()) } ?: "")
                .replace("%point%", point.toString())
                .replace("%unit%", config.pointUnit)
                .replace("%khuyenmai%", (extra * 100).toInt().toString()))
            inv.setItem(item.slot, item.buildItem(ph(item.name), item.lore.map(::ph)))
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
                    p.closeInventory(); startInput(p, type, price)
                }
            }
        }
    }
}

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
        val extra = config.currentExtraRate()
        for (item in def.items) {
            val amount = item.action.removePrefix("select_amount ").takeIf { item.action.startsWith("select_amount ") }
                ?.trim()?.toLongOrNull()
            val point = amount?.let { PointCalculator.bankPoint(it, config.bankRate, extra) } ?: 0
            fun ph(s: String) = FormatUtils.parseColor(s
                .replace("%amount%", amount?.let { FormatUtils.formatVnd(it) } ?: "")
                .replace("%point%", point.toString())
                .replace("%unit%", config.pointUnit)
                .replace("%khuyenmai%", (extra * 100).toInt().toString()))
            inv.setItem(item.slot, item.buildItem(ph(item.name), item.lore.map(::ph)))
            actions[item.slot] = item.action
        }
        def.applyFiller(inv)
        guiManager.open(player, inv, actions) handler@{ p, action ->
            when {
                action == "close" -> p.closeInventory()
                action == "custom_amount" -> { p.closeInventory(); customAmountInput(p) }
                action.startsWith("select_amount ") -> {
                    val amount = action.removePrefix("select_amount ").trim().toLongOrNull() ?: return@handler
                    p.closeInventory(); createTransaction(p, amount)
                }
            }
        }
    }
}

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
            if (item.action == "open_card" && !config.canUseCard(player)) continue
            if (item.action == "open_bank" && !config.canUseBank(player)) continue
            if (item.action == "open_gift" && !config.canUseGift(player)) continue
            inv.setItem(item.slot, item.buildItem(item.name, item.lore.map { FormatUtils.parseColor(it) }))
            actions[item.slot] = item.action
        }
        if (actions.values.none { it in setOf("open_card", "open_bank", "open_gift") }) {
            player.sendMessage(FormatUtils.parseColor("&cCác chức năng nạp đang tạm đóng."))
            return
        }
        def.applyFiller(inv)
        guiManager.open(player, inv, actions) { p, action ->
            p.closeInventory()
            when (action) {
                "open_card" -> openCard(p)
                "open_bank" -> openBank(p)
                "open_gift" -> openGift?.invoke(p)
                "close" -> {}
            }
        }
    }
}

class GiftGUI(
    private val config: MainConfig,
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
            when (item.action) {
                "open_point_gift" -> if (!config.canUseGiftPoint(player)) continue
                "open_card_gift" -> if (!config.canUseGiftCard(player)) continue
                "open_bank_gift" -> if (!config.canUseGiftBank(player)) continue
            }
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
