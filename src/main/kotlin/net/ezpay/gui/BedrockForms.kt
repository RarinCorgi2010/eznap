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
import org.bukkit.Bukkit
import org.geysermc.cumulus.form.CustomForm
import org.geysermc.cumulus.form.SimpleForm
import org.geysermc.floodgate.api.FloodgateApi
import java.util.UUID

/**
 * Giao diện Bedrock/PE qua Floodgate Forms (UI native của Bedrock):
 * SimpleForm cho menu chọn, CustomForm cho nhập seri/pin/số tiền.
 * Bedrock render được mã màu § trong form nên dùng chung messages.yml.
 *
 * CHÚ Ý: chỉ khởi tạo khi BedrockSupport.available == true.
 * Callback của form chạy trên thread Geyser — chỉ gọi các API đã an toàn thread
 * (cardManager.submit / bankManager.create tự lo chuyển thread bên trong).
 */
class BedrockForms(
    private val config: MainConfig,
    private val language: Language,
    private val cardManager: CardManager,
    private val bankManager: BankManager,
    private val pointTransfer: PointTransferService
) {

    private fun api(): FloodgateApi = FloodgateApi.getInstance()

    private fun text(key: String, vararg pairs: Pair<String, Any?>): String =
        language.raw(key, *pairs)

    // ---------- Menu tổng hợp ----------

    fun openDonate(player: Player) {
        val options = mutableListOf<Pair<String, (Player) -> Unit>>()
        if (config.cardEnabled) options += text("dialog.donate-card") to { p: Player -> openCardType(p) }
        if (config.bankEnabled) options += text("dialog.donate-bank") to { p: Player -> openBankAmount(p) }
        options += text("dialog.donate-gift") to { p: Player -> openGiftHub(p) }
        if (options.isEmpty()) return

        val builder = SimpleForm.builder().title(text("dialog.donate-title")).content(text("dialog.donate-hint"))
        options.forEach { builder.button(it.first) }
        builder.validResultHandler { response ->
            options.getOrNull(response.clickedButtonId())?.second?.invoke(player)
        }
        api().sendForm(player.uniqueId, builder)
    }

    fun openGiftHub(player: Player) {
        val options = mutableListOf<Pair<String, (Player) -> Unit>>()
        options += text("dialog.gift-point") to { p -> openPointTransfer(p) }
        if (config.cardEnabled) options += text("dialog.gift-card") to { p -> openGiftTarget(p, true) }
        if (config.bankEnabled) options += text("dialog.gift-bank") to { p -> openGiftTarget(p, false) }
        options += text("dialog.back") to { p -> openDonate(p) }
        val builder = SimpleForm.builder().title(text("dialog.gift-menu-title")).content(text("dialog.gift-menu-hint"))
        options.forEach { builder.button(it.first) }
        builder.validResultHandler { response -> options.getOrNull(response.clickedButtonId())?.second?.invoke(player) }
        api().sendForm(player.uniqueId, builder)
    }

    private fun openPointTransfer(player: Player) {
        val form = CustomForm.builder().title(text("dialog.gift-point-title"))
            .input(text("dialog.player-label"), "Player")
            .input(text("dialog.point-label"), "100")
            .validResultHandler { response ->
                val amount = response.asInput(1)?.trim()?.toIntOrNull()
                if (amount == null) language.send(player, "gift.point-invalid")
                else pointTransfer.transfer(player, response.asInput(0)?.trim().orEmpty(), amount)
            }
        api().sendForm(player.uniqueId, form)
    }

    private fun openGiftTarget(player: Player, card: Boolean) {
        val form = CustomForm.builder()
            .title(text(if (card) "dialog.gift-card-target-title" else "dialog.gift-bank-target-title"))
            .input(text("dialog.player-label"), "Player")
            .validResultHandler { response ->
                val input = response.asInput(0)?.trim().orEmpty()
                val target = Bukkit.getPlayerExact(input)
                if (target == null || target.uniqueId == player.uniqueId) {
                    language.send(player, if (target?.uniqueId == player.uniqueId) "bank.gift-self" else "general.player-not-found", "player" to input)
                } else if (card) openGiftCardType(player, target.uniqueId, target.name)
                else openGiftBankAmount(player, target.uniqueId, target.name)
            }
        api().sendForm(player.uniqueId, form)
    }

    fun openGiftDonate(player: Player, beneficiaryUuid: UUID, beneficiaryName: String) {
        val options = mutableListOf<Pair<String, (Player) -> Unit>>()
        if (config.cardEnabled) options += text("dialog.donate-card") to { p ->
            openGiftCardType(p, beneficiaryUuid, beneficiaryName)
        }
        if (config.bankEnabled) options += text("dialog.donate-bank") to { p ->
            openGiftBankAmount(p, beneficiaryUuid, beneficiaryName)
        }
        if (options.isEmpty()) return
        options += text("dialog.back") to { p -> openGiftHub(p) }
        val builder = SimpleForm.builder().title(text("dialog.gift-title", "player" to beneficiaryName))
            .content(text("dialog.gift-recipient-hint", "player" to beneficiaryName))
        options.forEach { builder.button(it.first) }
        builder.validResultHandler { response ->
            options.getOrNull(response.clickedButtonId())?.second?.invoke(player)
        }
        api().sendForm(player.uniqueId, builder)
    }

    private fun openGiftCardType(player: Player, uuid: UUID, name: String) {
        val types = CardType.entries.filter { it in config.enabledCardTypes }
        val builder = SimpleForm.builder().title(text("dialog.gift-type-title", "player" to name))
        types.forEach { builder.button(UiFont.apply(it.display)) }
        builder.button(text("dialog.back"))
        builder.validResultHandler { response ->
            val id = response.clickedButtonId()
            if (id == types.size) openGiftDonate(player, uuid, name)
            else types.getOrNull(id)?.let { openGiftCardForm(player, uuid, name, it) }
        }
        api().sendForm(player.uniqueId, builder)
    }

    private fun openGiftCardForm(player: Player, uuid: UUID, name: String, type: CardType) {
        val prices = config.donateAmounts.keys.sorted()
        val labels = prices.map { price ->
            val point = PointCalculator.applyPromo(
                PointCalculator.basePointFor(price, config.donateAmounts), config.currentExtraRate())
            UiFont.apply("§e${FormatUtils.formatVnd(price.toLong())} §f(§a+$point ${config.pointUnit}§f)")
        }
        val form = CustomForm.builder().title(text("dialog.gift-card-title", "player" to name))
            .dropdown(text("dialog.gift-price-title", "player" to name), labels)
            .input(text("dialog.seri-label"), text("dialog.seri-label"))
            .input(text("dialog.pin-label"), text("dialog.pin-label"))
            .validResultHandler { response ->
                val price = prices.getOrNull(response.asDropdown(0)) ?: return@validResultHandler
                cardManager.submitGift(player, uuid, name, type, price,
                    response.asInput(1)?.trim() ?: "", response.asInput(2)?.trim() ?: "")
            }
        api().sendForm(player.uniqueId, form)
    }

    private fun openGiftBankAmount(player: Player, uuid: UUID, name: String) {
        val amounts = config.amountsGui
        val builder = SimpleForm.builder().title(text("dialog.gift-bank-title", "player" to name))
        amounts.forEach { amount ->
            val point = PointCalculator.bankPoint(amount, config.bankRate, config.currentExtraRate())
            builder.button(UiFont.apply("§e${FormatUtils.formatVnd(amount)} §f(§a+$point ${config.pointUnit}§f)"))
        }
        builder.button(text("dialog.custom-amount"))
        builder.button(text("dialog.back"))
        builder.validResultHandler { response ->
            val id = response.clickedButtonId()
            if (id < amounts.size) bankManager.createGift(player, uuid, name, amounts[id])
            else if (id == amounts.size) openGiftBankCustom(player, uuid, name)
            else openGiftDonate(player, uuid, name)
        }
        api().sendForm(player.uniqueId, builder)
    }

    private fun openGiftBankCustom(player: Player, uuid: UUID, name: String) {
        val form = CustomForm.builder().title(text("dialog.gift-bank-title", "player" to name))
            .input(text("dialog.amount-label"), "50000")
            .validResultHandler { response ->
                val amount = response.asInput(0)?.replace(".", "")?.replace(",", "")?.toLongOrNull()
                if (amount == null) language.send(player, "bank.gift-usage")
                else bankManager.createGift(player, uuid, name, amount)
            }
        api().sendForm(player.uniqueId, form)
    }

    // ---------- Luồng nạp thẻ ----------

    fun openCardType(player: Player) {
        val types = CardType.entries.filter { it in config.enabledCardTypes }
        if (types.isEmpty()) return

        val builder = SimpleForm.builder().title(text("dialog.type-title")).content(text("dialog.card-type-hint"))
        types.forEach { builder.button(UiFont.apply(it.display)) }
        builder.button(text("dialog.back"))
        builder.validResultHandler { response ->
            val id = response.clickedButtonId()
            if (id == types.size) openDonate(player) else types.getOrNull(id)?.let { openCardForm(player, it) }
        }
        api().sendForm(player.uniqueId, builder)
    }

    /** Một form duy nhất: chọn mệnh giá (dropdown) + nhập seri + pin. */
    private fun openCardForm(player: Player, type: CardType) {
        val prices = config.donateAmounts.keys.sorted()
        val extraRate = config.currentExtraRate()
        val priceLabels = prices.map { price ->
            val point = PointCalculator.applyPromo(
                PointCalculator.basePointFor(price, config.donateAmounts), extraRate
            )
            UiFont.apply("§e${FormatUtils.formatVnd(price.toLong())} §f(§a+$point ${config.pointUnit}§f)")
        }

        val form = CustomForm.builder()
            .title(text("dialog.price-title", "type" to type.display))
            .dropdown(text("dialog.price-title", "type" to type.display), priceLabels)
            .input(text("dialog.seri-label"), text("dialog.seri-label"))
            .input(text("dialog.pin-label"), text("dialog.pin-label"))
            .validResultHandler { response ->
                val price = prices.getOrNull(response.asDropdown(0)) ?: return@validResultHandler
                val seri = response.asInput(1)?.trim() ?: ""
                val pin = response.asInput(2)?.trim() ?: ""
                cardManager.submit(player.uniqueId, player.name, type, price, seri, pin)
            }
        api().sendForm(player.uniqueId, form)
    }

    // ---------- Luồng nạp bank ----------

    fun openBankAmount(player: Player) {
        val amounts = config.amountsGui
        val extraRate = config.currentExtraRate()

        val builder = SimpleForm.builder().title(text("dialog.bank-title")).content(text("dialog.bank-hint"))
        amounts.forEach { amount ->
            val point = PointCalculator.bankPoint(amount, config.bankRate, extraRate)
            builder.button(UiFont.apply("§e${FormatUtils.formatVnd(amount)} §f(§a+$point ${config.pointUnit}§f)"))
        }
        builder.button(text("dialog.custom-amount"))
        builder.button(text("dialog.back"))
        builder.validResultHandler { response ->
            val id = response.clickedButtonId()
            if (id < amounts.size) {
                bankManager.create(player, amounts[id])
            } else if (id == amounts.size) {
                openBankCustom(player)
            } else {
                openDonate(player)
            }
        }
        api().sendForm(player.uniqueId, builder)
    }

    private fun openBankCustom(player: Player) {
        val form = CustomForm.builder()
            .title(text("dialog.bank-custom-title"))
            .input(text("dialog.amount-label"), "50000")
            .validResultHandler { response ->
                val raw = response.asInput(0)?.trim() ?: ""
                val amount = raw.replace(".", "").replace(",", "").toLongOrNull()
                if (amount == null) {
                    language.send(player, "bank.usage")
                } else {
                    bankManager.create(player, amount)
                }
            }
        api().sendForm(player.uniqueId, form)
    }
}
