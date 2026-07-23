package net.ezpay.card

enum class CardType(val display: String) {
    VIETTEL("Viettel"),
    MOBIFONE("Mobifone"),
    VINAPHONE("Vinaphone"),
    VIETNAMOBILE("Vietnamobile"),
    ZING("Zing"),
    GARENA("Garena"),
    VCOIN("Vcoin"),
    GATE("Gate");

    companion object {
        fun fromString(s: String): CardType? = entries.firstOrNull { it.name.equals(s, true) }
    }
}
