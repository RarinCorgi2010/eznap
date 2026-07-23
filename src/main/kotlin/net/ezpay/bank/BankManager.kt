package net.ezpay.bank

import net.ezpay.card.PointCalculator
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.BankLogDAO
import net.ezpay.database.DatabaseManager
import net.ezpay.database.PlayerDataDAO
import net.ezpay.hooks.EconomyHook
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.milestone.MilestoneManager
import net.ezpay.providers.bank.BankProvider
import net.ezpay.providers.bank.IncomingPayment
import net.ezpay.providers.bank.PayOSBP
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Luồng nạp bank: tạo giao dịch (main thread) + polling đối soát (async) + webhook.
 */
class BankManager(
    private val plugin: JavaPlugin,
    private val config: MainConfig,
    private val language: Language,
    private val db: DatabaseManager,
    private val bankLogDAO: BankLogDAO,
    private val playerDataDAO: PlayerDataDAO,
    private val economy: EconomyHook,
    private val milestones: MilestoneManager,
    private val leaderBoard: LeaderBoard,
    private val provider: BankProvider,
    private val notifyOffline: (UUID, String) -> Unit
) {

    data class CreationResult(
        val success: Boolean,
        val code: String,
        val transaction: BankTransaction? = null,
        val qrUrl: String? = null
    )

    /** Cooldown /bank check per player (millis). */
    private val checkCooldowns = ConcurrentHashMap<UUID, Long>()

    fun start() {
        // Restart recovery cho PayOS: đăng ký lại các order đang chờ
        if (provider is PayOSBP) {
            SchedulerUtils.runAsync {
                bankLogDAO.getPendingAll(includeExpiredLate = false).forEach { provider.watch(it.content) }
            }
        }
        if (config.bankMode == "polling") {
            val ticks = config.pollingInterval * 20L
            SchedulerUtils.runAsyncRepeat(ticks, ticks) { poll() }
        } else {
            // webhook mode: vẫn poll thưa (5 phút) làm lưới an toàn nếu webhook rớt
            SchedulerUtils.runAsyncRepeat(6000L, 6000L) { poll() }
        }
    }

    /**
     * Tạo giao dịch mới — gọi từ main thread (command/GUI), phần DB chạy async.
     */
    fun create(player: Player, amountRaw: Long) {
        if (!config.bankEnabled) {
            language.send(player, "bank.disabled")
            return
        }
        // Làm tròn xuống nghìn
        val amount = (amountRaw / 1000) * 1000
        if (amount < config.minAmount || amount > config.maxAmount) {
            language.send(player, "bank.invalid-amount",
                "min" to FormatUtils.formatVnd(config.minAmount),
                "max" to FormatUtils.formatVnd(config.maxAmount))
            return
        }
        val uuid = player.uniqueId
        val playerName = player.name

        SchedulerUtils.runAsync {
            try {
                if (bankLogDAO.getPendingByPlayer(uuid) != null) {
                    SchedulerUtils.runSync {
                        Bukkit.getPlayer(uuid)?.let { language.send(it, "bank.already-pending") }
                    }
                    return@runAsync
                }
                val content = ContentGenerator.generateUnique(config.contentPrefix) { bankLogDAO.contentExists(it) }
                val expiredAt = System.currentTimeMillis() + config.timeoutMinutes * 60_000L
                bankLogDAO.insertPending(uuid, playerName, amount, content, provider.name, expiredAt)
                provider.createTransaction(content, amount)

                SchedulerUtils.runSync {
                    val p = Bukkit.getPlayer(uuid) ?: return@runSync
                    sendInstructions(p, amount, content)
                    val boardText = language.list("bank.qr-board",
                        "amount" to FormatUtils.formatVnd(amount),
                        "content" to content,
                        "minutes" to config.timeoutMinutes
                    ).joinToString("\n")
                    QRCodeUtil.deliver(config, uuid, amount, content,
                        fullMessage = language.msg("bank.inventory-full"),
                        holoMessage = language.msg("bank.qr-holo", "minutes" to config.timeoutMinutes),
                        boardText = boardText)
                }
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi tạo giao dịch bank cho $playerName: ${e.message}")
                SchedulerUtils.runSync {
                    Bukkit.getPlayer(uuid)?.let { language.send(it, "bank.error") }
                }
            }
        }
    }

    /** Tạo QR nạp tặng: payer giữ QR, beneficiary nhận toàn bộ quyền lợi. */
    fun createGift(payer: Player, beneficiaryUuid: UUID, beneficiaryName: String, amountRaw: Long) {
        if (!config.bankEnabled) {
            language.send(payer, "bank.disabled")
            return
        }
        val amount = (amountRaw / 1000) * 1000
        if (amount < config.minAmount || amount > config.maxAmount) {
            language.send(payer, "bank.invalid-amount",
                "min" to FormatUtils.formatVnd(config.minAmount), "max" to FormatUtils.formatVnd(config.maxAmount))
            return
        }
        val payerUuid = payer.uniqueId
        val payerName = payer.name
        SchedulerUtils.runAsync {
            try {
                if (bankLogDAO.getPendingByPayer(payerUuid) != null ||
                    bankLogDAO.getPendingByPlayer(beneficiaryUuid) != null) {
                    SchedulerUtils.runSync {
                        Bukkit.getPlayer(payerUuid)?.let { language.send(it, "bank.already-pending") }
                    }
                    return@runAsync
                }
                val content = ContentGenerator.generateUnique(config.contentPrefix) { bankLogDAO.contentExists(it) }
                val expiredAt = System.currentTimeMillis() + config.timeoutMinutes * 60_000L
                bankLogDAO.insertPending(
                    beneficiaryUuid, beneficiaryName, amount, content, provider.name, expiredAt,
                    source = "MINECRAFT_GIFT", payerName = payerName, payerUuid = payerUuid
                )
                provider.createTransaction(content, amount)
                SchedulerUtils.runSync {
                    val currentPayer = Bukkit.getPlayer(payerUuid) ?: return@runSync
                    language.send(currentPayer, "bank.gift-created",
                        "player" to beneficiaryName, "amount" to FormatUtils.formatVnd(amount))
                    sendInstructions(currentPayer, amount, content)
                    val boardText = language.list("bank.qr-board",
                        "amount" to FormatUtils.formatVnd(amount), "content" to content,
                        "minutes" to config.timeoutMinutes).joinToString("\n")
                    QRCodeUtil.deliver(config, payerUuid, amount, content,
                        fullMessage = language.msg("bank.inventory-full"),
                        holoMessage = language.msg("bank.qr-holo", "minutes" to config.timeoutMinutes),
                        boardText = boardText)
                }
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi tạo giao dịch nạp tặng từ $payerName cho $beneficiaryName: ${e.message}")
                SchedulerUtils.runSync { Bukkit.getPlayer(payerUuid)?.let { language.send(it, "bank.error") } }
            }
        }
    }

    /** Tạo giao dịch từ Discord API. Blocking; chỉ gọi trên HTTP/async thread. */
    fun createFromDiscord(
        beneficiaryUuid: UUID,
        beneficiaryName: String,
        payerDiscordId: String,
        payerUuid: UUID?,
        payerName: String,
        amountRaw: Long,
        externalRequestId: String,
        discordMessageId: String? = null
    ): CreationResult {
        if (!config.bankEnabled) return CreationResult(false, "BANK_DISABLED")
        if (!payerDiscordId.matches(Regex("[0-9]{5,32}"))) return CreationResult(false, "INVALID_DISCORD_ID")
        if (!externalRequestId.matches(Regex("[A-Za-z0-9_-]{8,64}"))) return CreationResult(false, "INVALID_REQUEST_ID")
        bankLogDAO.findByExternalRequestId(externalRequestId)?.let {
            if (it.payerDiscordId != payerDiscordId) return CreationResult(false, "REQUEST_ID_CONFLICT")
            return CreationResult(true, "IDEMPOTENT_REPLAY", it, QRCodeUtil.buildUrl(config, it.amount, it.content))
        }
        val amount = (amountRaw / 1000) * 1000
        if (amount != amountRaw || amount !in config.minAmount..config.maxAmount) {
            return CreationResult(false, "INVALID_AMOUNT")
        }
        if (bankLogDAO.getPendingByDiscord(payerDiscordId) != null ||
            (payerUuid != null && bankLogDAO.getPendingByPayer(payerUuid) != null) ||
            bankLogDAO.getPendingByPlayer(beneficiaryUuid) != null) {
            return CreationResult(false, "PENDING_TRANSACTION_EXISTS")
        }
        return try {
            val content = ContentGenerator.generateUnique(config.contentPrefix) { bankLogDAO.contentExists(it) }
            val expiredAt = System.currentTimeMillis() + config.timeoutMinutes * 60_000L
            val id = bankLogDAO.insertPending(
                beneficiaryUuid, beneficiaryName, amount, content, provider.name, expiredAt,
                source = "DISCORD", payerDiscordId = payerDiscordId, payerName = payerName,
                externalRequestId = externalRequestId, discordMessageId = discordMessageId,
                payerUuid = payerUuid
            )
            provider.createTransaction(content, amount)
            val tx = bankLogDAO.findById(id) ?: return CreationResult(false, "DATABASE_ERROR")
            CreationResult(true, "OK", tx, QRCodeUtil.buildUrl(config, amount, content))
        } catch (e: Exception) {
            plugin.logger.warning("Không tạo được giao dịch Discord $externalRequestId: ${e.message}")
            CreationResult(false, "PROVIDER_UNAVAILABLE")
        }
    }

    fun cancelFromDiscord(transactionId: Long, payerDiscordId: String): String {
        val tx = bankLogDAO.findById(transactionId) ?: return "TRANSACTION_NOT_FOUND"
        if (tx.payerDiscordId != payerDiscordId) return "FORBIDDEN"
        if (tx.status != "PENDING") return "TRANSACTION_ALREADY_FINISHED"
        bankLogDAO.markStatus(tx.id, "CANCELLED")
        (provider as? PayOSBP)?.unwatch(tx.content)
        QRCodeUtil.removeQrMaps(tx.payerUuid ?: tx.uuid, tx.content)
        return "OK"
    }

    /** PHẢI gọi trên main thread. */
    private fun sendInstructions(player: Player, amount: Long, content: String) {
        language.sendList(player, "bank.instructions",
            "bank" to config.bankCode,
            "account" to config.accountNumber,
            "name" to config.accountName,
            "amount" to FormatUtils.formatVnd(amount),
            "content" to content,
            "minutes" to config.timeoutMinutes)
        // Deserialize legacy để mã màu & trong messages.yml được render đúng trong Component
        val legacy = LegacyComponentSerializer.legacySection()
        val copyLine = legacy.deserialize(language.raw("bank.copy-content", "content" to content))
            .clickEvent(ClickEvent.copyToClipboard(content))
            .hoverEvent(HoverEvent.showText(legacy.deserialize(language.raw("bank.copy-hover"))))
        player.sendMessage(copyLine)
    }

    /** Player tự trigger check — cooldown 10s. */
    fun manualCheck(player: Player) {
        val now = System.currentTimeMillis()
        val last = checkCooldowns[player.uniqueId] ?: 0L
        if (now - last < 10_000) {
            language.send(player, "bank.check-cooldown", "seconds" to ((10_000 - (now - last)) / 1000 + 1))
            return
        }
        checkCooldowns[player.uniqueId] = now
        language.send(player, "bank.checking")
        SchedulerUtils.runAsync { poll() }
    }

    fun cancel(player: Player) {
        val uuid = player.uniqueId
        SchedulerUtils.runAsync {
            val tx = bankLogDAO.getPendingByPayer(uuid)
                ?: bankLogDAO.getPendingByPlayer(uuid)?.takeIf { it.payerUuid == null || it.payerUuid == uuid }
            if (tx == null) {
                SchedulerUtils.runSync {
                    Bukkit.getPlayer(uuid)?.let { language.send(it, "bank.no-pending") }
                }
                return@runAsync
            }
            bankLogDAO.markStatus(tx.id, "FAILED")
            (provider as? PayOSBP)?.unwatch(tx.content)
            // Thu hồi map QR — giao dịch đã hủy, QR còn trong túi có thể bị lợi dụng lừa người khác quét
            QRCodeUtil.removeQrMaps(tx.payerUuid ?: uuid, tx.content)
            SchedulerUtils.runSync {
                Bukkit.getPlayer(uuid)?.let { language.send(it, "bank.cancelled") }
            }
        }
    }

    fun getPending(uuid: UUID): BankTransaction? = bankLogDAO.getPendingByPlayer(uuid)

    /**
     * Player vào lại server mà còn giao dịch chờ chưa hết hạn → phát lại QR
     * (map lúc thoát đã bị thu để chống lợi dụng).
     */
    fun redeliverOnJoin(uuid: UUID) {
        if (!config.bankEnabled) return
        SchedulerUtils.runAsync {
            try {
                val tx = bankLogDAO.getPendingByPayer(uuid)
                    ?: bankLogDAO.getPendingByPlayer(uuid)?.takeIf { it.payerUuid == null || it.payerUuid == uuid }
                    ?: return@runAsync
                if (tx.isExpired()) return@runAsync
                val remainingMinutes = ((tx.expiredAtMillis - System.currentTimeMillis()) / 60_000L)
                    .coerceAtLeast(1L)
                val boardText = language.list("bank.qr-board",
                    "amount" to FormatUtils.formatVnd(tx.amount),
                    "content" to tx.content,
                    "minutes" to remainingMinutes
                ).joinToString("\n")
                QRCodeUtil.deliver(config, uuid, tx.amount, tx.content,
                    fullMessage = language.msg("bank.inventory-full"),
                    holoMessage = language.msg("bank.qr-holo", "minutes" to remainingMinutes),
                    boardText = boardText)
            } catch (e: Exception) {
                plugin.logger.warning("Lỗi phát lại QR khi join: ${e.message}")
            }
        }
    }

    /**
     * Vòng đối soát — chạy trên ASYNC thread.
     * accept-late: giao dịch EXPIRED vẫn được khớp nếu tiền về muộn.
     */
    fun poll() {
        try {
            val pending = bankLogDAO.getPendingAll(includeExpiredLate = config.acceptLate)
            if (pending.isEmpty()) return
            val incoming = provider.fetchIncoming()
            val now = System.currentTimeMillis()

            for (tx in pending) {
                val match = incoming.firstOrNull { pay ->
                    FormatUtils.normalize(pay.content).contains(FormatUtils.normalize(tx.content))
                }
                if (match != null && match.amount == tx.amount) {
                    settle(tx, match)
                } else if (match != null) {
                    bankLogDAO.recordAmountMismatch(tx.id, match.amount)
                    bankLogDAO.markStatus(tx.id, "AMOUNT_MISMATCH")
                    plugin.logger.warning(
                        "Bank #${tx.id} sai số tiền: yêu cầu ${tx.amount}, nhận ${match.amount}; chờ admin đối soát"
                    )
                } else if (tx.status == "PENDING" && tx.isExpired(now)) {
                    bankLogDAO.markStatus(tx.id, "EXPIRED")
                    QRCodeUtil.removeQrMaps(tx.payerUuid ?: tx.uuid, tx.content)
                    val msg = language.msg("bank.expired", "content" to tx.content)
                    SchedulerUtils.runSync {
                        val notifyUuid = tx.payerUuid ?: tx.uuid
                        val p = Bukkit.getPlayer(notifyUuid)
                        if (p != null) p.sendMessage(msg) else notifyOffline(notifyUuid, msg)
                    }
                }
            }
        } catch (e: Exception) {
            plugin.logger.warning("Lỗi polling bank: ${e.message}")
        }
    }

    /**
     * /ezpay nap — giả lập giao dịch SUCCESS chạy ĐỦ luồng thưởng
     * (point → commands → milestone → broadcast → webhook → leaderboard). Dùng để test.
     */
    fun simulate(uuid: UUID, playerName: String, amount: Long) {
        SchedulerUtils.runAsync {
            try {
                val content = ContentGenerator.generateUnique("SIM") { bankLogDAO.contentExists(it) }
                val expiredAt = System.currentTimeMillis() + 60_000L
                val id = bankLogDAO.insertPending(uuid, playerName, amount, content, "admin", expiredAt)
                val tx = BankTransaction(
                    id, uuid, playerName, amount, content, "admin", null,
                    "PENDING", 0, expiredAt, System.currentTimeMillis()
                )
                settle(tx, IncomingPayment("admin-" + UUID.randomUUID(), content, amount))
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi giả lập nạp cho $playerName: ${e.message}")
            }
        }
    }

    /** Webhook đẩy giao dịch vào — cùng logic chống dupe như polling. */
    fun handleIncoming(payment: IncomingPayment) {
        try {
            val pending = bankLogDAO.getPendingAll(includeExpiredLate = config.acceptLate)
            val tx = pending.firstOrNull {
                FormatUtils.normalize(payment.content).contains(FormatUtils.normalize(it.content))
            } ?: return
            if (payment.amount != tx.amount) {
                bankLogDAO.recordAmountMismatch(tx.id, payment.amount)
                bankLogDAO.markStatus(tx.id, "AMOUNT_MISMATCH")
                plugin.logger.warning(
                    "Webhook bank #${tx.id} sai số tiền: yêu cầu ${tx.amount}, nhận ${payment.amount}; không tự cộng"
                )
                return
            }
            settle(tx, payment)
        } catch (e: Exception) {
            plugin.logger.warning("Lỗi xử lý webhook bank: ${e.message}")
        }
    }

    /**
     * Chốt giao dịch — ASYNC thread. bank_tx_id UNIQUE đảm bảo mỗi giao dịch
     * ngân hàng chỉ cộng point đúng 1 lần dù polling/webhook chạy song song.
     */
    private fun settle(tx: BankTransaction, payment: IncomingPayment) {
        if (bankLogDAO.bankTxExists(payment.txId)) return

        val point = PointCalculator.bankPoint(tx.amount, config.bankRate, config.currentExtraRate())
        if (!bankLogDAO.claimForCredit(tx.id, payment.txId, payment.amount)) return
        val credited = try {
            SchedulerUtils.callSync { economy.addPoints(tx.uuid, point) }
        } catch (e: Exception) {
            plugin.logger.severe("Economy error for bank #${tx.id}: ${e.message}")
            false
        }
        if (!credited) {
            bankLogDAO.releaseCreditClaim(tx.id)
            plugin.logger.severe("Could not credit $point points to ${tx.playerName} (bank #${tx.id}); will retry.")
            return
        }

        val committed: Boolean = try {
            db.getConnection().use { conn ->
                conn.autoCommit = false
                try {
                    val ok = bankLogDAO.markSuccess(conn, tx.id, payment.txId, point, payment.amount)
                    if (ok) {
                        playerDataDAO.addTotal(conn, tx.uuid, tx.playerName, 0L, tx.amount, point.toLong())
                        conn.commit()
                    } else {
                        conn.rollback()
                    }
                    ok
                } catch (e: SQLException) {
                    conn.rollback()
                    plugin.logger.severe("DB transaction failed: ${e.message}")
                    false
                } finally {
                    conn.autoCommit = true
                }
            }
        } catch (e: Exception) {
            plugin.logger.severe("Lỗi chốt giao dịch bank #${tx.id}: ${e.message}")
            false
        }
        if (!committed) return

        if (false && !economy.addPoints(tx.uuid, point)) {
            plugin.logger.severe("Không cộng được $point point cho ${tx.playerName} (bank #${tx.id})!")
        }
        // Thu hồi map QR đã dùng — quét lại lần 2 tiền vào nhưng không được cộng point
        QRCodeUtil.removeQrMaps(tx.payerUuid ?: tx.uuid, tx.content)
        val newTotal = playerDataDAO.getTotals(tx.uuid).total
        val successMsg = language.msg("bank.success",
            "amount" to FormatUtils.formatVnd(tx.amount),
            "point" to point, "unit" to config.pointUnit)

        SchedulerUtils.runSync {
            val p = Bukkit.getPlayer(tx.uuid)
            if (p != null) p.sendMessage(successMsg) else notifyOffline(tx.uuid, successMsg)
            tx.payerUuid?.takeIf { it != tx.uuid }?.let { payerUuid ->
                val payerMsg = language.msg("bank.gift-success-payer",
                    "player" to tx.playerName, "amount" to FormatUtils.formatVnd(tx.amount))
                val payer = Bukkit.getPlayer(payerUuid)
                if (payer != null) payer.sendMessage(payerMsg) else notifyOffline(payerUuid, payerMsg)
            }

            val commands = config.bankCommands[tx.amount] ?: emptyList()
            commands.forEach { cmd ->
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%PLAYER%", tx.playerName))
            }
            if (config.announceCharge) {
                Bukkit.broadcastMessage(
                    language.msg("bank.broadcast",
                        "player" to tx.playerName,
                        "amount" to FormatUtils.formatVnd(tx.amount))
                )
            }
        }

        milestones.check(tx.uuid, tx.playerName, newTotal)
        leaderBoard.refreshAsync()
    }
    fun clearRuntimeState(uuid: UUID? = null) {
        if (uuid == null) checkCooldowns.clear() else checkCooldowns.remove(uuid)
    }
}
