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
import net.ezpay.card.PointCalculator
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.gift.PointTransferService
import net.ezpay.utils.FormatUtils
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.Bukkit
import java.util.UUID

/**
 * Giao diện Dialog (MC 1.21.6+): menu chọn loại thẻ/mệnh giá bằng nút bấm,
 * nhập seri + pin / số tiền bằng ô text trong dialog.
 *
 * CHÚ Ý: class này chỉ được khởi tạo khi DialogSupport.available == true.
 */
class DialogUi(
    private val config: MainConfig,
    private val language: Language,
    private val cardManager: CardManager,
    private val bankManager: BankManager,
    private val pointTransfer: PointTransferService
) {

    private val legacy = LegacyComponentSerializer.legacySection()

    private fun comp(key: String, vararg pairs: Pair<String, Any?>): Component =
        legacy.deserialize(language.raw(key, *pairs))

    /** Dòng trống đệm để nhãn ô nhập không bị sát mép trên và bị cắt chữ. */
    private fun spacer(): Component = Component.text(" ")

    private fun inputSpacing(): List<DialogBody> = listOf(
        DialogBody.plainMessage(spacer()),
        DialogBody.plainMessage(spacer())
    )

    private fun button(label: Component, action: DialogAction?, width: Int = 200): ActionButton =
        ActionButton.create(label, null, width, action)

    private fun click(handler: (DialogResponseView, Player) -> Unit): DialogAction =
        DialogAction.customClick(
            DialogActionCallback { response, audience ->
                val player = audience as? Player ?: return@DialogActionCallback
                handler(response, player)
            },
            ClickCallback.Options.builder().uses(1).build()
        )

    private fun multiActionDialog(
        title: Component,
        buttons: List<ActionButton>,
        columns: Int = 1,
        body: Component? = null,
        back: ((Player) -> Unit)? = null
    ): Dialog = Dialog.create { factory ->
        factory.empty()
            .base(DialogBase.builder(title).canCloseWithEscape(true)
                .body(body?.let { listOf(DialogBody.plainMessage(it), DialogBody.plainMessage(spacer())) } ?: emptyList())
                .build())
            .type(
                DialogType.multiAction(buttons)
                    .exitAction(button(comp(if (back == null) "dialog.cancel" else "dialog.back"),
                        back?.let { callback -> click { _, p -> callback(p) } }, 150))
                    .columns(columns)
                    .build()
            )
    }

    // ---------- Menu tổng hợp ----------

    /** Menu chọn hình thức nạp: thẻ cào hoặc chuyển khoản (ẩn mục đang tắt). */
    fun openDonate(player: Player) {
        val buttons = mutableListOf<ActionButton>()
        if (config.cardEnabled) {
            buttons += button(comp("dialog.donate-card"), click { _, p -> openCardType(p) })
        }
        if (config.bankEnabled) {
            buttons += button(comp("dialog.donate-bank"), click { _, p -> openBankAmount(p) })
        }
        buttons += button(comp("dialog.donate-gift"), click { _, p -> openGiftHub(p) })
        player.showDialog(multiActionDialog(comp("dialog.donate-title"), buttons, columns = 1,
            body = comp("dialog.donate-hint")))
    }

    fun openGiftHub(player: Player) {
        val buttons = mutableListOf(
            button(comp("dialog.gift-point"), click { _, p -> openPointTransfer(p) })
        )
        if (config.cardEnabled) buttons += button(comp("dialog.gift-card"), click { _, p -> openGiftTarget(p, true) })
        if (config.bankEnabled) buttons += button(comp("dialog.gift-bank"), click { _, p -> openGiftTarget(p, false) })
        player.showDialog(multiActionDialog(comp("dialog.gift-menu-title"), buttons,
            body = comp("dialog.gift-menu-hint"), back = ::openDonate))
    }

    private fun openPointTransfer(player: Player) {
        val dialog = Dialog.create { factory -> factory.empty()
            .base(DialogBase.builder(comp("dialog.gift-point-title"))
                .canCloseWithEscape(true).body(inputSpacing()).inputs(listOf(
                    DialogInput.text("player", comp("dialog.player-label")).width(300).maxLength(16).build(),
                    DialogInput.text("amount", comp("dialog.point-label")).width(300).maxLength(10).build()
                )).build())
            .type(DialogType.confirmation(button(comp("dialog.confirm"), click { response, p ->
                val name = response.getText("player")?.trim().orEmpty()
                val amount = response.getText("amount")?.trim()?.toIntOrNull()
                if (amount == null) language.send(p, "gift.point-invalid") else pointTransfer.transfer(p, name, amount)
            }, 150), button(comp("dialog.cancel"), null, 150))) }
        player.showDialog(dialog)
    }

    private fun openGiftTarget(player: Player, card: Boolean) {
        val dialog = Dialog.create { factory -> factory.empty()
            .base(DialogBase.builder(comp(if (card) "dialog.gift-card-target-title" else "dialog.gift-bank-target-title"))
                .canCloseWithEscape(true).body(inputSpacing()).inputs(listOf(
                    DialogInput.text("player", comp("dialog.player-label")).width(300).maxLength(16).build()
                )).build())
            .type(DialogType.confirmation(button(comp("dialog.confirm"), click { response, p ->
                val input = response.getText("player")?.trim().orEmpty()
                val target = Bukkit.getPlayerExact(input)
                if (target == null || target.uniqueId == p.uniqueId) {
                    language.send(p, if (target?.uniqueId == p.uniqueId) "bank.gift-self" else "general.player-not-found", "player" to input)
                } else if (card) openGiftCardType(p, target.uniqueId, target.name)
                else openGiftBankAmount(p, target.uniqueId, target.name)
            }, 150), button(comp("dialog.cancel"), null, 150))) }
        player.showDialog(dialog)
    }

    fun openGiftDonate(player: Player, beneficiaryUuid: UUID, beneficiaryName: String) {
        val buttons = mutableListOf<ActionButton>()
        if (config.cardEnabled) buttons += button(comp("dialog.donate-card"), click { _, p ->
            openGiftCardType(p, beneficiaryUuid, beneficiaryName)
        })
        if (config.bankEnabled) buttons += button(comp("dialog.donate-bank"), click { _, p ->
            openGiftBankAmount(p, beneficiaryUuid, beneficiaryName)
        })
        player.showDialog(multiActionDialog(comp("dialog.gift-title", "player" to beneficiaryName), buttons,
            body = comp("dialog.gift-recipient-hint", "player" to beneficiaryName), back = ::openGiftHub))
    }

    private fun openGiftCardType(player: Player, uuid: UUID, name: String) {
        val buttons = CardType.entries.filter { it in config.enabledCardTypes }.map { type ->
            button(legacy.deserialize(UiFont.apply("§e${type.display}")), click { _, p -> openGiftCardPrice(p, uuid, name, type) })
        }
        player.showDialog(multiActionDialog(comp("dialog.gift-type-title", "player" to name), buttons, 2,
            body = comp("dialog.gift-recipient-hint", "player" to name),
            back = { p -> openGiftDonate(p, uuid, name) }))
    }

    private fun openGiftCardPrice(player: Player, uuid: UUID, name: String, type: CardType) {
        val buttons = config.donateAmounts.keys.sorted().map { price ->
            val point = PointCalculator.applyPromo(
                PointCalculator.basePointFor(price, config.donateAmounts), config.currentExtraRate())
            button(legacy.deserialize(UiFont.apply("§e${FormatUtils.formatVnd(price.toLong())} §f(§a+$point ${config.pointUnit}§f)")),
                click { _, p -> openGiftCardInput(p, uuid, name, type, price) })
        }
        player.showDialog(multiActionDialog(comp("dialog.gift-price-title", "player" to name), buttons, 2,
            body = comp("dialog.gift-card-summary", "player" to name, "type" to type.display),
            back = { p -> openGiftCardType(p, uuid, name) }))
    }

    private fun openGiftCardInput(player: Player, uuid: UUID, name: String, type: CardType, price: Int) {
        val dialog = Dialog.create { factory -> factory.empty()
            .base(DialogBase.builder(comp("dialog.gift-card-title", "player" to name))
                .canCloseWithEscape(true).body(listOf(DialogBody.plainMessage(comp("dialog.card-hint")),
                    DialogBody.plainMessage(spacer()), DialogBody.plainMessage(spacer())))
                .inputs(listOf(
                    DialogInput.text("seri", comp("dialog.seri-label")).width(300).maxLength(20).build(),
                    DialogInput.text("pin", comp("dialog.pin-label")).width(300).maxLength(20).build()
                )).build())
            .type(DialogType.confirmation(
                button(comp("dialog.confirm"), click { response, p ->
                    cardManager.submitGift(p, uuid, name, type, price,
                        response.getText("seri")?.trim() ?: "", response.getText("pin")?.trim() ?: "")
                }, 150), button(comp("dialog.cancel"), null, 150))) }
        player.showDialog(dialog)
    }

    private fun openGiftBankAmount(player: Player, uuid: UUID, name: String) {
        val buttons = config.amountsGui.map { amount ->
            val point = PointCalculator.bankPoint(amount, config.bankRate, config.currentExtraRate())
            button(legacy.deserialize(UiFont.apply("§e${FormatUtils.formatVnd(amount)} §f(§a+$point ${config.pointUnit}§f)")),
                click { _, p -> bankManager.createGift(p, uuid, name, amount) })
        } + button(comp("dialog.custom-amount"), click { _, p -> openGiftBankCustom(p, uuid, name) })
        player.showDialog(multiActionDialog(comp("dialog.gift-bank-title", "player" to name), buttons, 2,
            body = comp("dialog.gift-recipient-hint", "player" to name),
            back = { p -> openGiftDonate(p, uuid, name) }))
    }

    private fun openGiftBankCustom(player: Player, uuid: UUID, name: String) {
        val dialog = Dialog.create { factory -> factory.empty()
            .base(DialogBase.builder(comp("dialog.gift-bank-title", "player" to name))
                .canCloseWithEscape(true).body(listOf(DialogBody.plainMessage(comp("dialog.bank-custom-hint")),
                    DialogBody.plainMessage(spacer()), DialogBody.plainMessage(spacer())))
                .inputs(listOf(DialogInput.text("amount", comp("dialog.amount-label"))
                    .width(300).maxLength(9).build())).build())
            .type(DialogType.confirmation(
                button(comp("dialog.confirm"), click { response, p ->
                    val amount = response.getText("amount")?.replace(".", "")?.replace(",", "")?.toLongOrNull()
                    if (amount == null) language.send(p, "bank.gift-usage")
                    else bankManager.createGift(p, uuid, name, amount)
                }, 150), button(comp("dialog.cancel"), null, 150))) }
        player.showDialog(dialog)
    }

    // ---------- Luồng nạp thẻ ----------

    fun openCardType(player: Player) {
        val types = CardType.entries.filter { it in config.enabledCardTypes }
        val buttons = types.map { type ->
            button(legacy.deserialize(UiFont.apply("§e${type.display}")), click { _, p -> openCardPrice(p, type) })
        }
        player.showDialog(multiActionDialog(comp("dialog.type-title"), buttons, columns = 2,
            body = comp("dialog.card-type-hint"), back = ::openDonate))
    }

    fun openCardPrice(player: Player, type: CardType) {
        val extraRate = config.currentExtraRate()
        val buttons = config.donateAmounts.keys.sorted().map { price ->
            val point = PointCalculator.applyPromo(
                PointCalculator.basePointFor(price, config.donateAmounts), extraRate
            )
            val label = legacy.deserialize(UiFont.apply(
                "§e${FormatUtils.formatVnd(price.toLong())} §f(§a+$point ${config.pointUnit}§f)"
            ))
            button(label, click { _, p -> openCardInput(p, type, price) })
        }
        player.showDialog(
            multiActionDialog(comp("dialog.price-title", "type" to type.display), buttons, columns = 2,
                body = comp("dialog.card-price-hint"), back = ::openCardType)
        )
    }

    fun openCardInput(player: Player, type: CardType, price: Int) {
        val dialog = Dialog.create { factory ->
            factory.empty()
                .base(
                    DialogBase.builder(
                        comp("dialog.card-title",
                            "type" to type.display,
                            "price" to FormatUtils.formatVnd(price.toLong()))
                    )
                        .canCloseWithEscape(true)
                        .body(
                            listOf(
                                DialogBody.plainMessage(comp("dialog.card-hint")),
                                DialogBody.plainMessage(spacer()),
                                DialogBody.plainMessage(spacer())
                            )
                        )
                        .inputs(
                            listOf(
                                DialogInput.text("seri", comp("dialog.seri-label"))
                                    .width(300).maxLength(20).build(),
                                DialogInput.text("pin", comp("dialog.pin-label"))
                                    .width(300).maxLength(20).build()
                            )
                        )
                        .build()
                )
                .type(
                    DialogType.confirmation(
                        button(comp("dialog.confirm"), click { response, p ->
                            val seri = response.getText("seri")?.trim() ?: ""
                            val pin = response.getText("pin")?.trim() ?: ""
                            cardManager.submit(p.uniqueId, p.name, type, price, seri, pin)
                        }, 150),
                        button(comp("dialog.cancel"), null, 150)
                    )
                )
        }
        player.showDialog(dialog)
    }

    // ---------- Luồng nạp bank ----------

    fun openBankAmount(player: Player) {
        val extraRate = config.currentExtraRate()
        val buttons = config.amountsGui.map { amount ->
            val point = PointCalculator.bankPoint(amount, config.bankRate, extraRate)
            val label = legacy.deserialize(UiFont.apply(
                "§e${FormatUtils.formatVnd(amount)} §f(§a+$point ${config.pointUnit}§f)"
            ))
            button(label, click { _, p -> bankManager.create(p, amount) })
        } + button(comp("dialog.custom-amount"), click { _, p -> openBankCustom(p) })
        player.showDialog(multiActionDialog(comp("dialog.bank-title"), buttons, columns = 2,
            body = comp("dialog.bank-hint"), back = ::openDonate))
    }

    fun openBankCustom(player: Player) {
        val dialog = Dialog.create { factory ->
            factory.empty()
                .base(
                    DialogBase.builder(comp("dialog.bank-custom-title"))
                        .canCloseWithEscape(true)
                        .body(
                            listOf(
                                DialogBody.plainMessage(comp("dialog.bank-custom-hint")),
                                DialogBody.plainMessage(spacer()),
                                DialogBody.plainMessage(spacer())
                            )
                        )
                        .inputs(
                            listOf(
                                DialogInput.text("amount", comp("dialog.amount-label"))
                                    .width(300).maxLength(9).build()
                            )
                        )
                        .build()
                )
                .type(
                    DialogType.confirmation(
                        button(comp("dialog.confirm"), click { response, p ->
                            val raw = response.getText("amount")?.trim() ?: ""
                            val amount = raw.replace(".", "").replace(",", "").toLongOrNull()
                            if (amount == null) {
                                language.send(p, "bank.usage")
                            } else {
                                bankManager.create(p, amount)
                            }
                        }, 150),
                        button(comp("dialog.cancel"), null, 150)
                    )
                )
        }
        player.showDialog(dialog)
    }
}
