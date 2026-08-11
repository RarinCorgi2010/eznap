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
import java.util.concurrent.atomic.AtomicBoolean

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
        val success: Boolean, val code: String,
        val transaction: BankTransaction? = null, val qrUrl: String? = null
    )

    private val checkCooldowns = ConcurrentHashMap<UUID, Long>()
    private val polling = AtomicBoolean()

    /** Gọi khi bank settle thành công (Discord channel notify, v.v.). */
    var onSuccessNotify: ((playerName: String, amountVnd: Long, point: Int, source: String, payerDiscordId: String?) -> Unit)? = null

    fun start() {
        if (provider is PayOSBP) {
            SchedulerUtils.runAsync {
                bankLogDAO.getPendingAll(includeExpiredLate = false).forEach { provider.watch(it.content) }
            }
        }
        val ticks = if (config.bankMode == "polling") config.pollingInterval * 20L else 6000L
        SchedulerUtils.runAsyncRepeat(ticks, ticks) { poll() }
    }

    fun create(player: Player, amountRaw: Long) =
        createInternal(player.uniqueId, player.name, amountRaw, source = "MINECRAFT")

    fun createGift(payer: Player, beneficiaryUuid: UUID, beneficiaryName: String, amountRaw: Long) =
        createInternal(
            beneficiaryUuid, beneficiaryName, amountRaw,
            source = "MINECRAFT_GIFT",
            payerUuid = payer.uniqueId, payerName = payer.name,
            deliverTo = payer.uniqueId,
            giftNotice = beneficiaryName
        )

    fun createFromDiscord(
        beneficiaryUuid: UUID, beneficiaryName: String, payerDiscordId: String,
        payerUuid: UUID?, payerName: String, amountRaw: Long,
        externalRequestId: String, discordMessageId: String? = null
    ): CreationResult {
        if (!config.bankEnabled) return CreationResult(false, "BANK_DISABLED")
        if (!payerDiscordId.matches(Regex("[0-9]{5,32}"))) return CreationResult(false, "INVALID_DISCORD_ID")
        if (!externalRequestId.matches(Regex("[A-Za-z0-9_-]{8,64}"))) return CreationResult(false, "INVALID_REQUEST_ID")
        bankLogDAO.findByExternalRequestId(externalRequestId)?.let {
            if (it.payerDiscordId != payerDiscordId) return CreationResult(false, "REQUEST_ID_CONFLICT")
            return CreationResult(true, "IDEMPOTENT_REPLAY", it, QRCodeUtil.buildUrl(config, it.amount, it.content))
        }
        val amount = (amountRaw / 1000) * 1000
        if (amount != amountRaw || amount !in config.minAmount..config.maxAmount) return CreationResult(false, "INVALID_AMOUNT")
        if (bankLogDAO.getPendingByDiscord(payerDiscordId) != null ||
            (payerUuid != null && bankLogDAO.getPendingByPayer(payerUuid) != null) ||
            bankLogDAO.getPendingByPlayer(beneficiaryUuid) != null
        ) return CreationResult(false, "PENDING_TRANSACTION_EXISTS")
        return try {
            val content = ContentGenerator.generateUnique(config.contentPrefix) { bankLogDAO.contentExists(it) }
            val expiredAt = System.currentTimeMillis() + config.timeoutMinutes * 60_000L
            val id = bankLogDAO.insertPending(
                beneficiaryUuid, beneficiaryName, amount, content, provider.name, expiredAt,
                source = "DISCORD", payerDiscordId = payerDiscordId, payerName = payerName,
                externalRequestId = externalRequestId, discordMessageId = discordMessageId, payerUuid = payerUuid
            )
            provider.createTransaction(content, amount)
            val tx = bankLogDAO.findById(id) ?: return CreationResult(false, "DATABASE_ERROR")
            CreationResult(true, "OK", tx, QRCodeUtil.buildUrl(config, amount, content))
        } catch (e: Exception) {
            plugin.logger.warning("Không tạo được giao dịch Discord $externalRequestId: ${e.message}")
            CreationResult(false, "PROVIDER_UNAVAILABLE")
        }
    }

    private fun createInternal(
        uuid: UUID, playerName: String, amountRaw: Long, source: String,
        payerUuid: UUID? = null, payerName: String? = null,
        deliverTo: UUID = uuid, giftNotice: String? = null
    ) {
        val online = Bukkit.getPlayer(deliverTo)
        if (!config.bankEnabled) {
            online?.let { language.send(it, "bank.disabled") }; return
        }
        val amount = (amountRaw / 1000) * 1000
        if (amount != amountRaw || amount !in config.minAmount..config.maxAmount) {
            online?.let {
                language.send(it, "bank.invalid-amount",
                    "min" to FormatUtils.formatVnd(config.minAmount),
                    "max" to FormatUtils.formatVnd(config.maxAmount))
            }
            return
        }
        SchedulerUtils.runAsync {
            try {
                val blocked = bankLogDAO.getPendingByPlayer(uuid) != null ||
                    (payerUuid != null && bankLogDAO.getPendingByPayer(payerUuid) != null)
                if (blocked) {
                    SchedulerUtils.runSync { Bukkit.getPlayer(deliverTo)?.let { language.send(it, "bank.already-pending") } }
                    return@runAsync
                }
                val content = ContentGenerator.generateUnique(config.contentPrefix) { bankLogDAO.contentExists(it) }
                val expiredAt = System.currentTimeMillis() + config.timeoutMinutes * 60_000L
                bankLogDAO.insertPending(
                    uuid, playerName, amount, content, provider.name, expiredAt,
                    source = source, payerName = payerName, payerUuid = payerUuid
                )
                provider.createTransaction(content, amount)
                SchedulerUtils.runSync {
                    val p = Bukkit.getPlayer(deliverTo) ?: return@runSync
                    if (giftNotice != null) {
                        language.send(p, "bank.gift-created",
                            "player" to giftNotice, "amount" to FormatUtils.formatVnd(amount))
                    }
                    deliverQr(p, amount, content)
                }
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi tạo giao dịch bank cho $playerName: ${e.message}")
                SchedulerUtils.runSync { Bukkit.getPlayer(deliverTo)?.let { language.send(it, "bank.error") } }
            }
        }
    }

    private fun deliverQr(player: Player, amount: Long, content: String, minutes: Long = config.timeoutMinutes.toLong()) {
        sendInstructions(player, amount, content)
        val boardText = language.list("bank.qr-board",
            "amount" to FormatUtils.formatVnd(amount), "content" to content, "minutes" to minutes
        ).joinToString("\n")
        QRCodeUtil.deliver(config, player.uniqueId, amount, content,
            fullMessage = language.msg("bank.inventory-full"),
            holoMessage = language.msg("bank.qr-holo", "minutes" to minutes),
            boardText = boardText)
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

    private fun sendInstructions(player: Player, amount: Long, content: String) {
        language.sendList(player, "bank.instructions",
            "bank" to config.bankCode, "account" to config.accountNumber, "name" to config.accountName,
            "amount" to FormatUtils.formatVnd(amount), "content" to content, "minutes" to config.timeoutMinutes)
        val legacy = LegacyComponentSerializer.legacySection()
        player.sendMessage(
            legacy.deserialize(language.raw("bank.copy-content", "content" to content))
                .clickEvent(ClickEvent.copyToClipboard(content))
                .hoverEvent(HoverEvent.showText(legacy.deserialize(language.raw("bank.copy-hover"))))
        )
    }

    fun manualCheck(player: Player) {
        val now = System.currentTimeMillis()
        var allowed = false
        var remainingMillis = 0L
        checkCooldowns.compute(player.uniqueId) { _, previous ->
            if (previous == null || now - previous >= 10_000L) {
                allowed = true
                now
            } else {
                remainingMillis = 10_000L - (now - previous)
                previous
            }
        }
        if (!allowed) {
            language.send(player, "bank.check-cooldown", "seconds" to (remainingMillis / 1000 + 1))
            return
        }
        language.send(player, "bank.checking")
        SchedulerUtils.runAsync { poll() }
    }

    fun cancel(player: Player) {
        val uuid = player.uniqueId
        SchedulerUtils.runAsync {
            val tx = pendingFor(uuid)
            if (tx == null) {
                SchedulerUtils.runSync { Bukkit.getPlayer(uuid)?.let { language.send(it, "bank.no-pending") } }
                return@runAsync
            }
            bankLogDAO.markStatus(tx.id, "FAILED")
            (provider as? PayOSBP)?.unwatch(tx.content)
            QRCodeUtil.removeQrMaps(tx.payerUuid ?: uuid, tx.content)
            SchedulerUtils.runSync { Bukkit.getPlayer(uuid)?.let { language.send(it, "bank.cancelled") } }
        }
    }

    fun getPending(uuid: UUID): BankTransaction? = bankLogDAO.getPendingByPlayer(uuid)

    private fun pendingFor(uuid: UUID): BankTransaction? =
        bankLogDAO.getPendingByPayer(uuid)
            ?: bankLogDAO.getPendingByPlayer(uuid)?.takeIf { it.payerUuid == null || it.payerUuid == uuid }

    fun redeliverOnJoin(uuid: UUID) {
        if (!config.bankEnabled) return
        SchedulerUtils.runAsync {
            try {
                val tx = pendingFor(uuid) ?: return@runAsync
                if (tx.isExpired()) return@runAsync
                val remaining = ((tx.expiredAtMillis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L)
                SchedulerUtils.runSync {
                    Bukkit.getPlayer(uuid)?.let { deliverQr(it, tx.amount, tx.content, remaining) }
                }
            } catch (e: Exception) {
                plugin.logger.warning("Lỗi phát lại QR khi join: ${e.message}")
            }
        }
    }

    fun poll() {
        if (!polling.compareAndSet(false, true)) return
        try {
            val pending = bankLogDAO.getPendingAll(includeExpiredLate = config.acceptLate)
            if (pending.isEmpty()) return
            val incoming = provider.fetchIncoming()
            val now = System.currentTimeMillis()
            for (tx in pending) {
                val match = incoming.firstOrNull { matchesContent(it.content, tx.content) }
                when {
                    match != null && match.amount == tx.amount -> settle(tx, match)
                    match != null -> {
                        bankLogDAO.recordAmountMismatch(tx.id, match.amount)
                        bankLogDAO.markStatus(tx.id, "AMOUNT_MISMATCH")
                        plugin.logger.warning("Bank #${tx.id} sai số tiền: yêu cầu ${tx.amount}, nhận ${match.amount}")
                    }
                    tx.status == "PENDING" && tx.isExpired(now) -> {
                        bankLogDAO.markStatus(tx.id, "EXPIRED")
                        QRCodeUtil.removeQrMaps(tx.payerUuid ?: tx.uuid, tx.content)
                        val msg = language.msg("bank.expired", "content" to tx.content)
                        SchedulerUtils.runSync {
                            val notifyUuid = tx.payerUuid ?: tx.uuid
                            Bukkit.getPlayer(notifyUuid)?.sendMessage(msg) ?: notifyOffline(notifyUuid, msg)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            plugin.logger.warning("Lỗi polling bank: ${e.message}")
        } finally {
            polling.set(false)
        }
    }

    fun simulate(uuid: UUID, playerName: String, amount: Long) {
        SchedulerUtils.runAsync {
            try {
                val content = ContentGenerator.generateUnique("SIM") { bankLogDAO.contentExists(it) }
                val id = bankLogDAO.insertPending(uuid, playerName, amount, content, "admin", System.currentTimeMillis() + 60_000L)
                settle(
                    BankTransaction(id, uuid, playerName, amount, content, "admin", null, "PENDING", 0,
                        System.currentTimeMillis() + 60_000L, System.currentTimeMillis()),
                    IncomingPayment("admin-" + UUID.randomUUID(), content, amount)
                )
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi giả lập nạp cho $playerName: ${e.message}")
            }
        }
    }

    fun handleIncoming(payment: IncomingPayment) {
        try {
            val tx = bankLogDAO.getPendingAll(includeExpiredLate = config.acceptLate)
                .firstOrNull { matchesContent(payment.content, it.content) } ?: return
            if (payment.amount != tx.amount) {
                bankLogDAO.recordAmountMismatch(tx.id, payment.amount)
                bankLogDAO.markStatus(tx.id, "AMOUNT_MISMATCH")
                plugin.logger.warning("Webhook bank #${tx.id} sai số tiền: yêu cầu ${tx.amount}, nhận ${payment.amount}")
                return
            }
            settle(tx, payment)
        } catch (e: Exception) {
            plugin.logger.warning("Lỗi xử lý webhook bank: ${e.message}")
        }
    }

    private fun settle(tx: BankTransaction, payment: IncomingPayment) {
        if (bankLogDAO.bankTxExists(payment.txId)) return
        val point = PointCalculator.bankPoint(tx.amount, config.bankRate, config.currentExtraRate())
        if (!bankLogDAO.claimForCredit(tx.id, payment.txId, payment.amount)) return
        val credited = try {
            SchedulerUtils.callSync { economy.addPoints(tx.uuid, point) }
        } catch (e: Exception) {
            plugin.logger.severe("Economy error for bank #${tx.id}: ${e.message}"); false
        }
        if (!credited) {
            bankLogDAO.releaseCreditClaim(tx.id)
            plugin.logger.severe("Could not credit $point points to ${tx.playerName} (bank #${tx.id}); will retry.")
            return
        }
        val committed = try {
            db.getConnection().use { conn ->
                conn.autoCommit = false
                try {
                    val ok = bankLogDAO.markSuccess(conn, tx.id, payment.txId, point, payment.amount)
                    if (ok) {
                        playerDataDAO.addTotal(conn, tx.uuid, tx.playerName, 0L, tx.amount, point.toLong())
                        conn.commit()
                    } else conn.rollback()
                    ok
                } catch (e: SQLException) {
                    conn.rollback(); plugin.logger.severe("DB transaction failed: ${e.message}"); false
                } finally { conn.autoCommit = true }
            }
        } catch (e: Exception) {
            plugin.logger.severe("Lỗi chốt giao dịch bank #${tx.id}: ${e.message}"); false
        }
        if (!committed) return

        QRCodeUtil.removeQrMaps(tx.payerUuid ?: tx.uuid, tx.content)
        val newTotal = playerDataDAO.getTotals(tx.uuid).total
        val successMsg = language.msg("bank.success",
            "amount" to FormatUtils.formatVnd(tx.amount), "point" to point, "unit" to config.pointUnit)
        SchedulerUtils.runSync {
            Bukkit.getPlayer(tx.uuid)?.sendMessage(successMsg) ?: notifyOffline(tx.uuid, successMsg)
            tx.payerUuid?.takeIf { it != tx.uuid }?.let { payerUuid ->
                val payerMsg = language.msg("bank.gift-success-payer",
                    "player" to tx.playerName, "amount" to FormatUtils.formatVnd(tx.amount))
                Bukkit.getPlayer(payerUuid)?.sendMessage(payerMsg) ?: notifyOffline(payerUuid, payerMsg)
            }
            (config.bankCommands[tx.amount] ?: emptyList()).forEach {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), it.replace("%PLAYER%", tx.playerName))
            }
            if (config.announceCharge) {
                Bukkit.broadcastMessage(language.msg("bank.broadcast",
                    "player" to tx.playerName, "amount" to FormatUtils.formatVnd(tx.amount)))
            }
        }
        milestones.check(tx.uuid, tx.playerName, newTotal)
        leaderBoard.refreshAsync()
        try {
            onSuccessNotify?.invoke(
                tx.playerName, tx.amount, point,
                tx.source, tx.payerDiscordId
            )
        } catch (e: Exception) {
            plugin.logger.warning("Discord bank notify lỗi: ${e.message}")
        }
    }

    fun clearRuntimeState(uuid: UUID? = null) {
        if (uuid == null) {
            checkCooldowns.clear()
            polling.set(false)
        } else checkCooldowns.remove(uuid)
    }

    private fun matchesContent(incoming: String, expected: String) =
        FormatUtils.normalize(incoming).equals(FormatUtils.normalize(expected), ignoreCase = true)
}
