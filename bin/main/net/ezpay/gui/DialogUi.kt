package net.ezpay.gui

import io.papermc.paper.dialog.Dialog
import io.papermc.paper.dialog.DialogResponseView
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.gift.PointTransferService
import net.ezpay.utils.FormatUtils
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player
import java.util.UUID

/** Dialog UI (MC 1.21.6+) — chỉ khởi tạo khi DialogSupport.available. */
class DialogUi(
    private val config: MainConfig,
    private val language: Language,
    private val cardManager: CardManager,
    private val bankManager: BankManager,
    private val pointTransfer: PointTransferService
) {
    private val actions = DonationUiActions(config, language, cardManager, bankManager)
    private val legacy = LegacyComponentSerializer.legacySection()
    private fun c(key: String, vararg p: Pair<String, Any?>) = legacy.deserialize(language.raw(key, *p))
    private fun spacer() = Component.text(" ")
    private fun btn(label: Component, action: DialogAction?, width: Int = 200) =
        ActionButton.create(label, null, width, action)
    private fun click(handler: (DialogResponseView, Player) -> Unit) = DialogAction.customClick(
        DialogActionCallback { response, audience ->
            (audience as? Player)?.let { handler(response, it) }
        },
        ClickCallback.Options.builder().uses(1).build()
    )
    private fun labelVnd(amount: Long, point: Int) =
        legacy.deserialize(UiFont.apply("§e${FormatUtils.formatVnd(amount)} §f(§a+$point ${config.pointUnit}§f)"))

    private fun menu(
        title: Component, buttons: List<ActionButton>, columns: Int = 1,
        body: Component? = null, back: ((Player) -> Unit)? = null
    ): Dialog = Dialog.create { f ->
        f.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true)
                .body(body?.let { listOf(DialogBody.plainMessage(it), DialogBody.plainMessage(spacer())) } ?: emptyList())
                .build())
            .type(DialogType.multiAction(buttons)
                .exitAction(btn(c(if (back == null) "dialog.cancel" else "dialog.back"),
                    back?.let { cb -> click { _, p -> cb(p) } }, 150))
                .columns(columns).build())
    }

    private fun confirmInput(
        title: Component, hint: Component?, inputs: List<DialogInput>,
        onOk: (DialogResponseView, Player) -> Unit
    ): Dialog = Dialog.create { f ->
        val body = buildList {
            if (hint != null) add(DialogBody.plainMessage(hint))
            add(DialogBody.plainMessage(spacer())); add(DialogBody.plainMessage(spacer()))
        }
        f.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true).body(body).inputs(inputs).build())
            .type(DialogType.confirmation(
                btn(c("dialog.confirm"), click(onOk), 150),
                btn(c("dialog.cancel"), null, 150)
            ))
    }

    private fun textIn(key: String, id: String, max: Int = 20) =
        DialogInput.text(id, c(key)).width(300).maxLength(max).build()

    // --- public entry ---

    fun openDonate(player: Player) {
        val buttons = buildList {
            if (config.canUseCard(player)) add(btn(c("dialog.donate-card"), click { _, p -> openCardType(p) }))
            if (config.canUseBank(player)) add(btn(c("dialog.donate-bank"), click { _, p -> openBankAmount(p) }))
            if (config.canUseGift(player)) add(btn(c("dialog.donate-gift"), click { _, p -> openGiftHub(p) }))
        }
        if (buttons.isEmpty()) {
            language.send(player, "general.features-disabled")
            return
        }
        player.showDialog(menu(c("dialog.donate-title"), buttons, body = c("dialog.donate-hint")))
    }

    fun openGiftHub(player: Player) {
        if (!config.canUseGift(player)) { language.send(player, "gift.disabled"); return }
        val buttons = buildList {
            if (config.canUseGiftPoint(player)) add(btn(c("dialog.gift-point"), click { _, p -> openPointTransfer(p) }))
            if (config.canUseGiftCard(player)) add(btn(c("dialog.gift-card"), click { _, p -> openGiftTarget(p, true) }))
            if (config.canUseGiftBank(player)) add(btn(c("dialog.gift-bank"), click { _, p -> openGiftTarget(p, false) }))
        }
        if (buttons.isEmpty()) {
            language.send(player, "gift.disabled")
            return
        }
        player.showDialog(menu(c("dialog.gift-menu-title"), buttons, body = c("dialog.gift-menu-hint"), back = ::openDonate))
    }

    fun openGiftDonate(player: Player, uuid: UUID, name: String) {
        val buttons = buildList {
            if (config.canUseGiftCard(player)) add(btn(c("dialog.donate-card"), click { _, p -> openCardType(p, uuid, name) }))
            if (config.canUseGiftBank(player)) add(btn(c("dialog.donate-bank"), click { _, p -> openBankAmount(p, uuid, name) }))
        }
        if (buttons.isEmpty()) {
            language.send(player, "gift.disabled")
            return
        }
        player.showDialog(menu(c("dialog.gift-title", "player" to name), buttons,
            body = c("dialog.gift-recipient-hint", "player" to name), back = ::openGiftHub))
    }

    fun openCardType(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val gift = giftUuid != null && giftName != null
        val buttons = actions.cardTypes().map { type ->
            btn(legacy.deserialize(UiFont.apply("§e${type.display}")),
                click { _, p -> openCardPrice(p, type, giftUuid, giftName) })
        }
        val title = if (gift) c("dialog.gift-type-title", "player" to giftName!!) else c("dialog.type-title")
        val body = if (gift) c("dialog.gift-recipient-hint", "player" to giftName!!) else c("dialog.card-type-hint")
        val back: (Player) -> Unit = if (gift) ({ p -> openGiftDonate(p, giftUuid!!, giftName!!) }) else ::openDonate
        player.showDialog(menu(title, buttons, 2, body, back))
    }

    fun openCardPrice(player: Player, type: CardType, giftUuid: UUID? = null, giftName: String? = null) {
        val gift = giftUuid != null && giftName != null
        val buttons = actions.cardPrices().map { (price, point) ->
            btn(labelVnd(price.toLong(), point), click { _, p -> openCardInput(p, type, price, giftUuid, giftName) })
        }
        val title = if (gift) c("dialog.gift-price-title", "player" to giftName!!)
        else c("dialog.price-title", "type" to type.display)
        val body = if (gift) c("dialog.gift-card-summary", "player" to giftName!!, "type" to type.display)
        else c("dialog.card-price-hint")
        player.showDialog(menu(title, buttons, 2, body) { p -> openCardType(p, giftUuid, giftName) })
    }

    fun openCardInput(player: Player, type: CardType, price: Int, giftUuid: UUID? = null, giftName: String? = null) {
        val gift = giftUuid != null && giftName != null
        val title = if (gift) c("dialog.gift-card-title", "player" to giftName!!)
        else c("dialog.card-title", "type" to type.display, "price" to FormatUtils.formatVnd(price.toLong()))
        player.showDialog(confirmInput(title, c("dialog.card-hint"),
            listOf(textIn("dialog.seri-label", "seri"), textIn("dialog.pin-label", "pin"))
        ) { response, p ->
            val seri = response.getText("seri")?.trim().orEmpty()
            val pin = response.getText("pin")?.trim().orEmpty()
            actions.submitCard(p, actions.recipient(giftUuid, giftName), type, price, seri, pin)
        })
    }

    fun openBankAmount(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val gift = giftUuid != null && giftName != null
        val buttons = actions.bankAmounts().map { (amount, point) ->
            btn(labelVnd(amount, point), click { _, p ->
                actions.createBank(p, actions.recipient(giftUuid, giftName), amount)
            })
        } + btn(c("dialog.custom-amount"), click { _, p -> openBankCustom(p, giftUuid, giftName) })
        val title = if (gift) c("dialog.gift-bank-title", "player" to giftName!!) else c("dialog.bank-title")
        val body = if (gift) c("dialog.gift-recipient-hint", "player" to giftName!!) else c("dialog.bank-hint")
        val back: (Player) -> Unit = if (gift) ({ p -> openGiftDonate(p, giftUuid!!, giftName!!) }) else ::openDonate
        player.showDialog(menu(title, buttons, 2, body, back))
    }

    fun openBankCustom(player: Player, giftUuid: UUID? = null, giftName: String? = null) {
        val gift = giftUuid != null && giftName != null
        val title = if (gift) c("dialog.gift-bank-title", "player" to giftName!!) else c("dialog.bank-custom-title")
        player.showDialog(confirmInput(title, c("dialog.bank-custom-hint"),
            listOf(textIn("dialog.amount-label", "amount", 9))
        ) { response, p ->
            val amount = actions.parseAmount(response.getText("amount"))
            if (amount == null) language.send(p, if (gift) "bank.gift-usage" else "bank.usage")
            else actions.createBank(p, actions.recipient(giftUuid, giftName), amount)
        })
    }

    private fun openPointTransfer(player: Player) {
        player.showDialog(confirmInput(c("dialog.gift-point-title"), null,
            listOf(textIn("dialog.player-label", "player", 16), textIn("dialog.point-label", "amount", 10))
        ) { response, p ->
            val amount = response.getText("amount")?.trim()?.toIntOrNull()
            if (amount == null) language.send(p, "gift.point-invalid")
            else pointTransfer.transfer(p, response.getText("player")?.trim().orEmpty(), amount)
        })
    }

    private fun openGiftTarget(player: Player, card: Boolean) {
        player.showDialog(confirmInput(
            c(if (card) "dialog.gift-card-target-title" else "dialog.gift-bank-target-title"),
            null, listOf(textIn("dialog.player-label", "player", 16))
        ) { response, p ->
            val input = response.getText("player")?.trim().orEmpty()
            actions.resolveGift(p, input)?.let { target ->
                if (card) openCardType(p, target.uuid, target.name)
                else openBankAmount(p, target.uuid, target.name)
            }
        })
    }
}
