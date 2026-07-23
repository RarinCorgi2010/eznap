package net.ezpay.providers.card

import net.ezpay.card.Card
import net.ezpay.card.CardResult
import net.ezpay.card.CardWaiting
import net.ezpay.config.ProviderConfig
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils

/**
 * TheSieuRe — POST https://thesieure.com/chargingws/v2
 * sign = MD5(partner_key + code + serial)
 */
open class TheSieuReCP(private val cfg: ProviderConfig) : CardProvider {

    override val name: String get() = cfg.name

    protected open val defaultUrl = "https://thesieure.com/chargingws/v2"

    private val url get() = cfg.string("api-url", defaultUrl)
    private val partnerId get() = cfg.string("partner-id")
    private val partnerKey get() = cfg.string("partner-key")

    override fun charge(card: Card): CardResult {
        val sign = FormatUtils.md5(partnerKey + card.pin + card.seri)
        val response = HttpUtils.postForm(
            url,
            mapOf(
                "telco" to card.type.name,
                "code" to card.pin,
                "serial" to card.seri,
                "amount" to card.price.toString(),
                "request_id" to card.requestId,
                "partner_id" to partnerId,
                "sign" to sign,
                "command" to "charging"
            )
        )
        return ChargingWsParser.parse(response, card.requestId)
    }

    override fun recheck(waiting: CardWaiting): CardResult {
        val sign = FormatUtils.md5(partnerKey + waiting.requestId)
        val response = HttpUtils.postForm(
            url,
            mapOf(
                "request_id" to waiting.requestId,
                "partner_id" to partnerId,
                "sign" to sign,
                "command" to "check"
            )
        )
        return ChargingWsParser.parseRecheck(response, waiting.requestId)
    }
}
