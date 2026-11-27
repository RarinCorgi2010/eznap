package net.ezpay.gui

import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.card.PointCalculator
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.PlayerDataDAO
import org.bukkit.entity.Player
import java.util.UUID

internal data class GiftRecipient(val uuid: UUID, val name: String)

/** Shared business actions for the Bedrock and Paper dialog frontends. */
internal class DonationUiActions(
    private val config: MainConfig,
    private val language: Language,
    private val cardManager: CardManager,
    private val bankManager: BankManager
) {
    fun recipient(uuid: UUID?, name: String?): GiftRecipient? =
        if (uuid != null && name != null) GiftRecipient(uuid, name) else null

    fun cardTypes(): List<CardType> = CardType.entries.filter(config.enabledCardTypes::contains)

    fun cardPrices(): List<Pair<Int, Int>> {
        val extra = config.currentExtraRate()
        return config.donateAmounts.keys.sorted().map { price ->
            price to PointCalculator.applyPromo(PointCalculator.basePointFor(price, config.donateAmounts), extra)
        }
    }

    fun bankAmounts(): List<Pair<Long, Int>> {
        val extra = config.currentExtraRate()
        return config.amountsGui.map { it to PointCalculator.bankPoint(it, config.bankRate, extra) }
    }

    fun submitCard(player: Player, gift: GiftRecipient?, type: CardType, price: Int, seri: String, pin: String) {
        if (gift == null) cardManager.submit(player.uniqueId, player.name, type, price, seri, pin)
        else cardManager.submitGift(player, gift.uuid, gift.name, type, price, seri, pin)
    }

    fun createBank(player: Player, gift: GiftRecipient?, amount: Long) {
        if (gift == null) bankManager.create(player, amount)
        else bankManager.createGift(player, gift.uuid, gift.name, amount)
    }

    fun resolveGift(player: Player, input: String): GiftRecipient? {
        val target = PlayerDataDAO.onlineByName(input)
        if (target != null && target.uniqueId != player.uniqueId) return GiftRecipient(target.uniqueId, target.name)
        language.send(
            player,
            if (target == null) "general.player-not-found" else "bank.gift-self",
            "player" to input
        )
        return null
    }

    fun parseAmount(raw: String?): Long? = raw?.replace(".", "")?.replace(",", "")?.toLongOrNull()
}
