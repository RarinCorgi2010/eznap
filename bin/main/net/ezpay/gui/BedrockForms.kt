package net.ezpay.gui

import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.card.CardType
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
    private val actions = DonationUiActions(config, language, cardManager, bankManager)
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
        val options = buildList {
            if (config.canUseCard(player)) add(t("dialog.donate-card") to { openCardType(player) })
            if (config.canUseBank(player)) add(t("dialog.donate-bank") to { openBankAmount(player) })
            if (config.canUseGift(player)) add(t("dialog.donate-gift") to { openGiftHub(player) })
        }
        if (options.isEmpty()) {
            language.send(player, "general.features-disabled")
            return
        }
        simple(player, t("dialog.donate-title"), t("dialog.donate-hint"), options)
    }

    fun openGiftHub(player: Player) {
        if (!config.canUseGift(player)) { language.send(player, "gift.disabled"); return }
        val options = buildList {
            if (config.canUseGiftPoint(player)) add(t("dialog.gift-point") to { openPointTransfer(player) })
            if (config.canUseGiftCard(player)) add(t("dialog.gift-card") to { openGiftTarget(player, true) })
            if (config.canUseGiftBank(player)) add(t("dialog.gift-bank") to { openGiftTarget(player, false) })
            add(t("dialog.back") to { openDonate(player) })
        }
        if (options.size <= 1) {
            language.send(player, "gift.disabled")
            return
        }
        simple(player, t("dialog.gift-menu-title"), t("dialog.gift-menu-hint"), options)
    }

    fun openGiftDonate(player: Player, uuid: UUID, name: String) {
        val options = buildList {
            if (config.canUseGiftCard(player)) add(t("dialog.donate-card") to { openCardType(player, uuid, name) })
            if (config.canUseGiftBank(player)) add(t("dialog.donate-bank") to { openBankAmount(player, uuid, name) })
            add(t("dialog.back") to { openGiftHub(player) })
        }
        if (options.size <= 1) {
            language.send(player, "gift.disabled")
            return
        }
        simple(
            player, t("dialog.gift-title", "player" to name),
            t("dialog.gift-recipient-hint", "player" to name),
            options
        )
    }

    fun openCardType(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val types = actions.cardTypes()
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
        val prices = actions.cardPrices()
        val labels = prices.map { (price, point) -> priceLabel(price.toLong(), point) }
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
                val price = prices.getOrNull(r.asDropdown(0))?.first ?: return@validResultHandler
                val seri = r.asInput(1)?.trim().orEmpty()
                val pin = r.asInput(2)?.trim().orEmpty()
                actions.submitCard(player, actions.recipient(giftUuid, giftName), type, price, seri, pin)
            }
        api().sendForm(player.uniqueId, form)
    }

    fun openBankAmount(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val amounts = actions.bankAmounts()
        val gift = giftUuid != null && giftName != null
        val options = amounts.map { (amount, point) ->
            priceLabel(amount, point) to { actions.createBank(player, actions.recipient(giftUuid, giftName), amount) }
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
                val amount = actions.parseAmount(r.asInput(0))
                if (amount == null) language.send(player, if (gift) "bank.gift-usage" else "bank.usage")
                else actions.createBank(player, actions.recipient(giftUuid, giftName), amount)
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
                val target = actions.resolveGift(player, input) ?: return@validResultHandler
                if (card) openCardType(player, target.uuid, target.name)
                else openBankAmount(player, target.uuid, target.name)
            }
        api().sendForm(player.uniqueId, form)
    }
}
