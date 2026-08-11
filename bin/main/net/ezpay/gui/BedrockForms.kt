package net.ezpay.gui

import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.card.PointCalculator
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.gift.PointTransferService
import net.ezpay.utils.FormatUtils
import org.bukkit.entity.Player
import org.geysermc.cumulus.form.CustomForm
import org.geysermc.cumulus.form.SimpleForm
import org.geysermc.floodgate.api.FloodgateApi
import java.util.UUID

/** Floodgate forms cho Bedrock/PE — chỉ khởi tạo khi BedrockSupport.available. */
class BedrockForms(
    private val config: MainConfig,
    private val language: Language,
    private val cardManager: CardManager,
    private val bankManager: BankManager,
    private val pointTransfer: PointTransferService
) {
    private fun api() = FloodgateApi.getInstance()
    private fun t(key: String, vararg p: Pair<String, Any?>) = language.raw(key, *p)
    private fun priceLabel(amount: Long, point: Int) =
        UiFont.apply("§e${FormatUtils.formatVnd(amount)} §f(§a+$point ${config.pointUnit}§f)")

    private fun simple(
        player: Player, title: String, content: String?,
        options: List<Pair<String, () -> Unit>>
    ) {
        if (options.isEmpty()) return
        val b = SimpleForm.builder().title(title)
        if (content != null) b.content(content)
        options.forEach { b.button(it.first) }
        b.validResultHandler { r -> options.getOrNull(r.clickedButtonId())?.second?.invoke() }
        api().sendForm(player.uniqueId, b)
    }

    fun openDonate(player: Player) {
        simple(player, t("dialog.donate-title"), t("dialog.donate-hint"), buildList {
            if (config.cardEnabled) add(t("dialog.donate-card") to { openCardType(player) })
            if (config.bankEnabled) add(t("dialog.donate-bank") to { openBankAmount(player) })
            add(t("dialog.donate-gift") to { openGiftHub(player) })
        })
    }

    fun openGiftHub(player: Player) {
        simple(player, t("dialog.gift-menu-title"), t("dialog.gift-menu-hint"), buildList {
            add(t("dialog.gift-point") to { openPointTransfer(player) })
            if (config.cardEnabled) add(t("dialog.gift-card") to { openGiftTarget(player, true) })
            if (config.bankEnabled) add(t("dialog.gift-bank") to { openGiftTarget(player, false) })
            add(t("dialog.back") to { openDonate(player) })
        })
    }

    fun openGiftDonate(player: Player, uuid: UUID, name: String) {
        simple(
            player, t("dialog.gift-title", "player" to name),
            t("dialog.gift-recipient-hint", "player" to name),
            buildList {
                if (config.cardEnabled) add(t("dialog.donate-card") to { openCardType(player, uuid, name) })
                if (config.bankEnabled) add(t("dialog.donate-bank") to { openBankAmount(player, uuid, name) })
                add(t("dialog.back") to { openGiftHub(player) })
            }
        )
    }

    fun openCardType(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val types = CardType.entries.filter { it in config.enabledCardTypes }
        if (types.isEmpty()) return
        val gift = giftUuid != null && giftName != null
        val options = types.map { type ->
            UiFont.apply(type.display) to {
                openCardForm(player, type, giftUuid, giftName)
            }
        } + (t("dialog.back") to {
            if (gift) openGiftDonate(player, giftUuid!!, giftName!!) else openDonate(player)
        })
        simple(player,
            if (gift) t("dialog.gift-type-title", "player" to giftName!!) else t("dialog.type-title"),
            if (gift) null else t("dialog.card-type-hint"),
            options)
    }

    private fun openCardForm(player: Player, type: CardType, giftUuid: UUID? = null, giftName: String? = null) {
        val prices = config.donateAmounts.keys.sorted()
        val extra = config.currentExtraRate()
        val labels = prices.map {
            priceLabel(it.toLong(), PointCalculator.applyPromo(PointCalculator.basePointFor(it, config.donateAmounts), extra))
        }
        val gift = giftUuid != null && giftName != null
        val form = CustomForm.builder()
            .title(if (gift) t("dialog.gift-card-title", "player" to giftName!!)
            else t("dialog.price-title", "type" to type.display))
            .dropdown(
                if (gift) t("dialog.gift-price-title", "player" to giftName!!)
                else t("dialog.price-title", "type" to type.display),
                labels
            )
            .input(t("dialog.seri-label"), t("dialog.seri-label"))
            .input(t("dialog.pin-label"), t("dialog.pin-label"))
            .validResultHandler { r ->
                val price = prices.getOrNull(r.asDropdown(0)) ?: return@validResultHandler
                val seri = r.asInput(1)?.trim().orEmpty()
                val pin = r.asInput(2)?.trim().orEmpty()
                if (gift) cardManager.submitGift(player, giftUuid!!, giftName!!, type, price, seri, pin)
                else cardManager.submit(player.uniqueId, player.name, type, price, seri, pin)
            }
        api().sendForm(player.uniqueId, form)
    }

    fun openBankAmount(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val amounts = config.amountsGui
        val extra = config.currentExtraRate()
        val gift = giftUuid != null && giftName != null
        val options = amounts.map { amount ->
            priceLabel(amount, PointCalculator.bankPoint(amount, config.bankRate, extra)) to {
                if (gift) bankManager.createGift(player, giftUuid!!, giftName!!, amount)
                else bankManager.create(player, amount)
            }
        } + listOf(
            t("dialog.custom-amount") to { openBankCustom(player, giftUuid, giftName) },
            t("dialog.back") to {
                if (gift) openGiftDonate(player, giftUuid!!, giftName!!) else openDonate(player)
            }
        )
        simple(player,
            if (gift) t("dialog.gift-bank-title", "player" to giftName!!) else t("dialog.bank-title"),
            if (gift) null else t("dialog.bank-hint"),
            options)
    }

    private fun openBankCustom(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val gift = giftUuid != null && giftName != null
        val form = CustomForm.builder()
            .title(if (gift) t("dialog.gift-bank-title", "player" to giftName!!) else t("dialog.bank-custom-title"))
            .input(t("dialog.amount-label"), "50000")
            .validResultHandler { r ->
                val amount = r.asInput(0)?.replace(".", "")?.replace(",", "")?.toLongOrNull()
                if (amount == null) language.send(player, if (gift) "bank.gift-usage" else "bank.usage")
                else if (gift) bankManager.createGift(player, giftUuid!!, giftName!!, amount)
                else bankManager.create(player, amount)
            }
        api().sendForm(player.uniqueId, form)
    }

    private fun openPointTransfer(player: Player) {
        val form = CustomForm.builder().title(t("dialog.gift-point-title"))
            .input(t("dialog.player-label"), "Player")
            .input(t("dialog.point-label"), "100")
            .validResultHandler { r ->
                val amount = r.asInput(1)?.trim()?.toIntOrNull()
                if (amount == null) language.send(player, "gift.point-invalid")
                else pointTransfer.transfer(player, r.asInput(0)?.trim().orEmpty(), amount)
            }
        api().sendForm(player.uniqueId, form)
    }

    private fun openGiftTarget(player: Player, card: Boolean) {
        val form = CustomForm.builder()
            .title(t(if (card) "dialog.gift-card-target-title" else "dialog.gift-bank-target-title"))
            .input(t("dialog.player-label"), "Player")
            .validResultHandler { r ->
                val input = r.asInput(0)?.trim().orEmpty()
                val target = net.ezpay.database.PlayerDataDAO.onlineByName(input)
                when {
                    target == null || target.uniqueId == player.uniqueId ->
                        language.send(player, if (target?.uniqueId == player.uniqueId) "bank.gift-self" else "general.player-not-found", "player" to input)
                    card -> openCardType(player, target.uniqueId, target.name)
                    else -> openBankAmount(player, target.uniqueId, target.name)
                }
            }
        api().sendForm(player.uniqueId, form)
    }
}
