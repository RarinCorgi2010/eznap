package net.ezpay.config

import net.ezpay.card.CardType
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.FileConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Đọc + validate config.yml. Gọi [load] lại khi /ezpay reload.
 */
class MainConfig(private val plugin: JavaPlugin) {

    lateinit var prefix: String; private set
    lateinit var server: String; private set
    lateinit var pointUnit: String; private set
    lateinit var economyType: String; private set
    /** ID currency CoinsEngine (economy.currency). */
    lateinit var economyCurrency: String; private set

    // Card
    var cardEnabled = true; private set
    lateinit var cardProvider: String; private set
    var useAnvilGui = true; private set
    var maxPendingPerPlayer = 3; private set
    lateinit var wrongPriceMode: String; private set
    var wrongPricePenalty = 0.5; private set
    lateinit var enabledCardTypes: Set<CardType>; private set
    lateinit var donateAmounts: Map<Int, Int>; private set
    lateinit var donateCommands: Map<Int, List<String>>; private set

    // Bank
    var bankEnabled = true; private set
    lateinit var bankProvider: String; private set
    lateinit var bankMode: String; private set
    var pollingInterval = 20; private set
    var webhookPort = 8765; private set
    lateinit var webhookPath: String; private set
    lateinit var bankCode: String; private set
    lateinit var accountNumber: String; private set
    lateinit var accountName: String; private set
    lateinit var contentPrefix: String; private set
    var minAmount = 10_000L; private set
    var maxAmount = 10_000_000L; private set
    var timeoutMinutes = 30; private set
    var acceptLate = true; private set
    var bankRate = 1.0; private set
    var qrMap = true; private set

    /** Cách hiển thị QR: map | hologram | both | none. */
    var qrMode = "map"; private set
    val qrGiveMap: Boolean get() = qrMode == "map" || qrMode == "both"
    val qrHologram: Boolean get() = qrMode == "hologram" || qrMode == "both"

    /** Cách vẽ QR trên bảng nổi: text (pixel ký tự — luôn hiển thị) | map (map display). */
    var qrBoardStyle = "text"; private set
    lateinit var amountsGui: List<Long>; private set
    lateinit var bankCommands: Map<Long, List<String>>; private set

    /**
     * Gift (/napgift + nút gift trong donate).
     * enabled=false → người chơi thường không dùng; OP / ezpay.admin vẫn được.
     */
    var giftEnabled = true; private set
    var giftPointTransfer = true; private set
    var giftCard = true; private set
    var giftBank = true; private set

    // Promo
    var extraRate = 0.0
    var extraUntilMillis = 0L

    var announceCharge = true; private set
    var checkUpdate = true; private set

    /** Dùng Dialog (MC 1.21.6+) cho menu chọn + nhập liệu; tự fallback GUI/chat nếu server cũ. */
    var useDialog = true; private set

    /** Lệnh menu tổng hợp (chọn nạp thẻ / bank) — tên lệnh đổi được trong config. */
    var donateMenuEnabled = true; private set
    var donateMenuCommands: List<String> = listOf("donate", "quyengop"); private set

    // Database — type: sqlite | mysql (sqlite = file local)
    lateinit var dbEngine: String; private set
    lateinit var h2File: String; private set
    lateinit var mysqlHost: String; private set
    var mysqlPort = 3306; private set
    lateinit var mysqlUser: String; private set
    lateinit var mysqlPassword: String; private set
    lateinit var mysqlDatabase: String; private set
    var mysqlPoolSize = 15; private set
    var mysqlUseSsl = false; private set

    fun load() {
        plugin.saveDefaultConfig()
        plugin.reloadConfig()
        val c: FileConfiguration = plugin.config

        prefix = c.getString("prefix", "&6&l[EzPay] &r")!!
        server = c.getString("server", "server")!!
        pointUnit = c.getString("point-unit", "point")!!
        economyType = c.getString("economy.type", "PLAYERPOINTS")!!.uppercase()
        economyCurrency = c.getString("economy.currency", "coins")!!.lowercase()

        cardEnabled = c.getBoolean("card.enabled", true)
        cardProvider = c.getString("card.provider", "thesieure")!!.lowercase()
        useAnvilGui = c.getBoolean("card.use-anvilgui", true)
        maxPendingPerPlayer = c.getInt("card.max-pending-per-player", 3).coerceAtLeast(1)
        wrongPriceMode = c.getString("card.wrong-price-mode", "accept-real")!!.lowercase()
        wrongPricePenalty = c.getDouble("card.wrong-price-penalty", 0.5)

        enabledCardTypes = c.getConfigurationSection("card.types")
            ?.getKeys(false)
            ?.filter { c.getBoolean("card.types.$it") }
            ?.mapNotNull { CardType.fromString(it) }
            ?.toSet() ?: emptySet()

        donateAmounts = c.getConfigurationSection("card.donate-amounts")
            ?.getKeys(false)
            ?.mapNotNull { k -> k.toIntOrNull()?.let { it to c.getInt("card.donate-amounts.$k") } }
            ?.toMap() ?: emptyMap()

        donateCommands = c.getConfigurationSection("card.donate-commands")
            ?.getKeys(false)
            ?.mapNotNull { k -> k.toIntOrNull()?.let { it to c.getStringList("card.donate-commands.$k") } }
            ?.toMap() ?: emptyMap()

        bankEnabled = c.getBoolean("bank.enabled", true)
        bankProvider = c.getString("bank.provider", "sepay")!!.lowercase()
        bankMode = c.getString("bank.mode", "polling")!!.lowercase()
        pollingInterval = c.getInt("bank.polling-interval", 20).coerceAtLeast(5)
        webhookPort = c.getInt("bank.webhook-port", 8765)
        webhookPath = c.getString("bank.webhook-path", "/ezpay/callback/CHANGE_ME_SECRET")!!
        bankCode = c.getString("bank.account.bank-code", "MB")!!
        accountNumber = c.getString("bank.account.account-number", "")!!
        accountName = c.getString("bank.account.account-name", "")!!
        contentPrefix = c.getString("bank.content-prefix", "NAP")!!.uppercase()
        minAmount = c.getLong("bank.min-amount", 10_000L)
        maxAmount = c.getLong("bank.max-amount", 10_000_000L)
        timeoutMinutes = c.getInt("bank.timeout-minutes", 30).coerceAtLeast(1)
        acceptLate = c.getBoolean("bank.accept-late", true)
        bankRate = c.getDouble("bank.rate", 1.0)
        qrMap = c.getBoolean("bank.qr-map", true)
        // qr-mode mới; nếu config cũ chưa có thì suy từ qr-map để không đổi hành vi
        qrMode = c.getString("bank.qr-mode", if (qrMap) "map" else "none")!!.lowercase()
        if (qrMode !in setOf("map", "hologram", "both", "none")) {
            plugin.logger.warning("bank.qr-mode '$qrMode' không hợp lệ (map|hologram|both|none) — dùng 'map'")
            qrMode = "map"
        }
        qrBoardStyle = c.getString("bank.qr-board-style", "text")!!.lowercase()
        if (qrBoardStyle !in setOf("text", "map")) {
            plugin.logger.warning("bank.qr-board-style '$qrBoardStyle' không hợp lệ (text|map) — dùng 'text'")
            qrBoardStyle = "text"
        }
        amountsGui = c.getLongList("bank.amounts-gui").ifEmpty {
            c.getIntegerList("bank.amounts-gui").map { it.toLong() }
        }
        bankCommands = c.getConfigurationSection("bank.commands")
            ?.getKeys(false)
            ?.mapNotNull { k -> k.toLongOrNull()?.let { it to c.getStringList("bank.commands.$k") } }
            ?.toMap() ?: emptyMap()

        giftEnabled = c.getBoolean("gift.enabled", true)
        giftPointTransfer = c.getBoolean("gift.point-transfer", true)
        giftCard = c.getBoolean("gift.card", true)
        giftBank = c.getBoolean("gift.bank", true)

        extraRate = c.getDouble("extra-rate", 0.0)
        extraUntilMillis = parseDate(c.getString("extra-until", "")!!)

        announceCharge = c.getBoolean("announce-charge", true)
        checkUpdate = c.getBoolean("check-update", true)
        useDialog = c.getBoolean("use-dialog", true)

        donateMenuEnabled = c.getBoolean("donate-menu.enabled", true)
        donateMenuCommands = c.getStringList("donate-menu.commands")
            .map { it.lowercase().trim() }
            .filter { it.matches(Regex("[a-z0-9_-]{1,32}")) }
            .ifEmpty { listOf("donate", "quyengop") }

        // type (moi) uu tien; engine (cu) van doc duoc
        val rawType = (c.getString("database.type") ?: c.getString("database.engine") ?: "sqlite").lowercase()
        dbEngine = when (rawType) {
            "sqlite", "h2", "file" -> "sqlite"
            "mysql", "mariadb" -> "mysql"
            else -> rawType
        }
        h2File = c.getString("database.file")
            ?: c.getString("database.h2.file", "ezpay")!!
        mysqlHost = c.getString("database.mysql.host", "localhost")!!
        mysqlPort = c.getInt("database.mysql.port", 3306)
        mysqlUser = resolveSecret(c.getString("database.mysql.user", "root")!!, "EZPAY_DB_USER")
        mysqlPassword = resolveSecret(c.getString("database.mysql.password", "")!!, "EZPAY_DB_PASSWORD")
        mysqlDatabase = c.getString("database.mysql.database", "ezpay")!!
        mysqlPoolSize = when {
            c.contains("database.mysql.max-pool") -> c.getInt("database.mysql.max-pool", 15)
            else -> c.getInt("database.mysql.pool-size", 15)
        }.coerceAtLeast(1)
        mysqlUseSsl = c.getBoolean("database.mysql.use-ssl", false)

        validate()
    }

    private fun validate() {
        if (dbEngine !in setOf("sqlite", "mysql"))
            throw IllegalArgumentException("database.type phải là sqlite hoặc mysql")
        if (dbEngine == "mysql" && mysqlUser.equals("root", ignoreCase = true))
            plugin.logger.warning("Không nên dùng tài khoản MySQL root cho EzPay; hãy tạo user riêng.")
        if (dbEngine == "mysql" && mysqlPassword.isBlank())
            throw IllegalArgumentException("Thiếu mật khẩu MySQL; điền database.mysql.password hoặc env EZPAY_DB_PASSWORD")
        if (cardProvider !in setOf("thesieure", "card2k", "gamebank"))
            plugin.logger.warning("card.provider '$cardProvider' không hợp lệ (thesieure|card2k|gamebank)")
        if (bankProvider !in setOf("sepay", "payos", "web2m"))
            plugin.logger.warning("bank.provider '$bankProvider' không hợp lệ (sepay|payos|web2m)")
        if (bankMode !in setOf("polling", "webhook"))
            plugin.logger.warning("bank.mode '$bankMode' không hợp lệ (polling|webhook)")
        if (wrongPriceMode !in setOf("accept-real", "reject"))
            plugin.logger.warning("card.wrong-price-mode '$wrongPriceMode' không hợp lệ (accept-real|reject)")
        if (bankEnabled && accountNumber.isBlank())
            plugin.logger.warning("bank.account.account-number đang trống — bank sẽ không hoạt động đúng")
    }

    /** /ezpay khuyenmai — cập nhật khuyến mãi và lưu xuống config.yml. */
    fun setPromo(rate: Double, untilMillis: Long) {
        extraRate = rate
        extraUntilMillis = untilMillis
        plugin.config.set("extra-rate", rate)
        plugin.config.set("extra-until", formatDate(untilMillis))
        plugin.saveConfig()
    }

    /** % khuyến mãi hiện tại (0.0 nếu hết hạn). */
    fun currentExtraRate(): Double =
        if (extraRate > 0 && System.currentTimeMillis() < extraUntilMillis) extraRate else 0.0

    /**
     * Feature tắt (enabled=false) vẫn cho OP / ezpay.admin dùng để test hoặc bảo trì.
     * Người chơi thường bị chặn.
     */
    fun isFeatureStaff(sender: CommandSender): Boolean =
        sender.isOp || sender.hasPermission("ezpay.admin")

    fun canUseCard(sender: CommandSender): Boolean = cardEnabled || isFeatureStaff(sender)
    fun canUseBank(sender: CommandSender): Boolean = bankEnabled || isFeatureStaff(sender)
    fun canUseGift(sender: CommandSender): Boolean = giftEnabled || isFeatureStaff(sender)

    fun canUseGiftCard(sender: CommandSender): Boolean =
        canUseGift(sender) && giftCard && canUseCard(sender)

    fun canUseGiftBank(sender: CommandSender): Boolean =
        canUseGift(sender) && giftBank && canUseBank(sender)

    fun canUseGiftPoint(sender: CommandSender): Boolean =
        canUseGift(sender) && giftPointTransfer

    companion object {
        private val DATE_FMT = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)

        fun parseDate(s: String): Long = try {
            if (s.isBlank()) 0L else DATE_FMT.parse(s).time
        } catch (e: Exception) {
            0L
        }

        fun formatDate(millis: Long): String = DATE_FMT.format(Date(millis))
    }

    private fun resolveSecret(value: String, envName: String): String {
        val trimmed = value.trim()
        if (trimmed.startsWith("\${") && trimmed.endsWith("}")) {
            return System.getenv(trimmed.substring(2, trimmed.length - 1)) ?: ""
        }
        return System.getenv(envName)?.takeIf { it.isNotBlank() } ?: trimmed
    }
}
