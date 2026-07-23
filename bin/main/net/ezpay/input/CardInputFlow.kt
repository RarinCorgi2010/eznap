package net.ezpay.input

import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import org.bukkit.entity.Player
import java.util.UUID

/**
 * Điều phối nhập seri → pin (Anvil hoặc Chat tùy config) rồi submit sang CardManager.
 */
class CardInputFlow(
    private val config: MainConfig,
    private val language: Language,
    private val chatInput: ChatInput,
    private val anvilInput: AnvilInput,
    private val cardManager: CardManager
) {

    fun start(player: Player, type: CardType, price: Int) {
        askSeri(player, type, price, null, null)
    }

    fun startGift(player: Player, beneficiaryUuid: UUID, beneficiaryName: String, type: CardType, price: Int) {
        askSeri(player, type, price, beneficiaryUuid, beneficiaryName)
    }

    private fun askSeri(
        player: Player, type: CardType, price: Int,
        beneficiaryUuid: UUID?, beneficiaryName: String?
    ) {
        val onSeri: (String) -> Unit = { seri ->
            if (!CardManager.VALID_INPUT.matches(seri)) {
                language.send(player, "card.invalid-format")
            } else {
                askPin(player, type, price, seri, beneficiaryUuid, beneficiaryName)
            }
        }
        if (config.useAnvilGui) {
            anvilInput.prompt(player, "input.anvil-seri", onSeri)
        } else {
            chatInput.prompt(player, "input.chat-seri", onSeri)
        }
    }

    private fun askPin(
        player: Player, type: CardType, price: Int, seri: String,
        beneficiaryUuid: UUID?, beneficiaryName: String?
    ) {
        val onPin: (String) -> Unit = { pin ->
            if (beneficiaryUuid != null && beneficiaryName != null) {
                cardManager.submitGift(player, beneficiaryUuid, beneficiaryName, type, price, seri, pin)
            } else {
                cardManager.submit(player.uniqueId, player.name, type, price, seri, pin)
            }
        }
        if (config.useAnvilGui) {
            anvilInput.prompt(player, "input.anvil-pin", onPin)
        } else {
            chatInput.prompt(player, "input.chat-pin", onPin)
        }
    }
}
