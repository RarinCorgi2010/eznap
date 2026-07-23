package net.ezpay.providers.card

import net.ezpay.config.ProviderConfig

/** Card2K dùng chung chuẩn chargingws/v2 với TheSieuRe, chỉ khác endpoint. */
class Card2KCP(cfg: ProviderConfig) : TheSieuReCP(cfg) {
    override val defaultUrl = "https://card2k.com/chargingws/v2"
}
