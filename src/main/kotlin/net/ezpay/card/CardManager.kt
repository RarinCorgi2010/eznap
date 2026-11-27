package net.ezpay.card

import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.database.CardLogDAO
import net.ezpay.database.DatabaseManager
import net.ezpay.database.PlayerDataDAO
import net.ezpay.hooks.EconomyHook
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.milestone.MilestoneManager
import net.ezpay.providers.card.CardProvider
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class CardManager(
    private val plugin: JavaPlugin,
    private val config: MainConfig,
    private val language: Language,
    private val db: DatabaseManager,
    private val cardLogDAO: CardLogDAO,
    private val playerDataDAO: PlayerDataDAO,
    private val economy: EconomyHook,
    private val milestones: MilestoneManager,
    private val leaderBoard: LeaderBoard,
    private val provider: CardProvider
) {
    data class SubmissionResult(val success: Boolean, val code: String, val logId: Long? = null)

    companion object {
        val VALID_INPUT = Regex("^[A-Za-z0-9]{1,20}$")
        private const val RECHECK_INTERVAL_TICKS = 30L * 20L
        private const val MAX_WAIT_MILLIS = 30L * 60L * 1000L
        private const val COOLDOWN_MS = 3_000L
    }

    private val waitingList = ConcurrentHashMap<Long, CardWaiting>()
    private val pendingNotifications = ConcurrentHashMap<UUID, MutableList<String>>()
    private val submitCooldowns = ConcurrentHashMap<UUID, Long>()

    /** Gọi khi nạp thẻ thành công (Discord channel notify, v.v.). */
    var onSuccessNotify: ((playerName: String, amountVnd: Long, point: Int, source: String, payerDiscordId: String?) -> Unit)? = null

    fun checkSubmitCooldown(uuid: UUID): Boolean {
        val now = System.currentTimeMillis()
        var allowed = false
        submitCooldowns.compute(uuid) { _, previous ->
            if (previous == null || now - previous >= COOLDOWN_MS) {
                allowed = true
                now
            } else {
                previous
            }
        }
        return allowed
    }

    fun start() {
        SchedulerUtils.runAsync {
            cardLogDAO.getPendingAll().forEach { waitingList[it.logId] = it }
            if (waitingList.isNotEmpty()) plugin.logger.info("Khôi phục ${waitingList.size} thẻ PENDING.")
        }
        SchedulerUtils.runAsyncRepeat(RECHECK_INTERVAL_TICKS, RECHECK_INTERVAL_TICKS) { recheckAll() }
    }

    fun pendingCount(): Int = waitingList.size

    fun submit(uuid: UUID, playerName: String, type: CardType, price: Int, seri: String, pin: String) {
        if (!validateLocal(type, price, seri, pin) { sendTo(uuid, it) }) return
        SchedulerUtils.runAsync {
            try {
                chargeAfterInsert(
                    uuid, playerName, type, price, seri, pin,
                    source = "MINECRAFT", notifyUuid = uuid,
                    processingMsg = language.msg("card.processing")
                )
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi xử lý thẻ của $playerName: ${e.message}")
                sendTo(uuid, language.msg("card.error"))
            }
        }
    }

    fun submitGift(
        payer: Player, beneficiaryUuid: UUID, beneficiaryName: String,
        type: CardType, price: Int, seri: String, pin: String
    ) {
        if (!validateLocal(type, price, seri, pin) { payer.sendMessage(it) }) return
        val payerUuid = payer.uniqueId
        val payerName = payer.name
        SchedulerUtils.runAsync {
            try {
                chargeAfterInsert(
                    beneficiaryUuid, beneficiaryName, type, price, seri, pin,
                    source = "MINECRAFT_GIFT", notifyUuid = payerUuid,
                    payerName = payerName, payerUuid = payerUuid,
                    processingMsg = language.msg("card.gift-processing", "player" to beneficiaryName),
                    pendingCheckExtra = { cardLogDAO.countPendingByPayer(payerUuid) >= config.maxPendingPerPlayer }
                )
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi nạp thẻ tặng từ $payerName cho $beneficiaryName: ${e.message}")
                sendTo(payerUuid, language.msg("card.error"))
            }
        }
    }

    fun submitFromDiscord(
        beneficiaryUuid: UUID, beneficiaryName: String, payerDiscordId: String,
        payerUuid: UUID?, payerName: String, type: CardType, price: Int,
        seri: String, pin: String, externalRequestId: String, discordMessageId: String? = null
    ): SubmissionResult {
        if (!config.cardEnabled) return SubmissionResult(false, "CARD_DISABLED")
        if (type !in config.enabledCardTypes) return SubmissionResult(false, "CARD_TYPE_DISABLED")
        if (price !in config.donateAmounts.keys) return SubmissionResult(false, "INVALID_PRICE")
        if (!VALID_INPUT.matches(seri) || !VALID_INPUT.matches(pin)) return SubmissionResult(false, "INVALID_CARD_FORMAT")
        if (!payerDiscordId.matches(Regex("[0-9]{5,32}"))) return SubmissionResult(false, "INVALID_DISCORD_ID")
        if (!externalRequestId.matches(Regex("[A-Za-z0-9_-]{8,64}"))) return SubmissionResult(false, "INVALID_REQUEST_ID")
        cardLogDAO.findByExternalRequestId(externalRequestId)?.let {
            if (it.payerDiscordId != payerDiscordId) return SubmissionResult(false, "REQUEST_ID_CONFLICT")
            return SubmissionResult(true, "IDEMPOTENT_REPLAY", it.id)
        }
        if (cardLogDAO.countPending(beneficiaryUuid) >= config.maxPendingPerPlayer ||
            (payerUuid != null && cardLogDAO.countPendingByPayer(payerUuid) >= config.maxPendingPerPlayer)
        ) return SubmissionResult(false, "PENDING_TRANSACTION_EXISTS")

        return try {
            val requestId = UUID.randomUUID().toString()
            val logId = cardLogDAO.insertPending(
                beneficiaryUuid, beneficiaryName, config.server, type, price, seri, pin, requestId,
                source = "DISCORD", payerDiscordId = payerDiscordId, payerName = payerName,
                externalRequestId = externalRequestId, discordMessageId = discordMessageId, payerUuid = payerUuid
            )
            SchedulerUtils.runAsync {
                try { applyChargeResult(logId, beneficiaryUuid, beneficiaryName, type, price, seri, pin, requestId) }
                catch (e: Exception) {
                    handleFailed(logId, beneficiaryUuid, beneficiaryName, "Lỗi provider: ${e.message}")
                }
            }
            SubmissionResult(true, "OK", logId)
        } catch (e: Exception) {
            plugin.logger.warning("Không nhận được thẻ Discord $externalRequestId: ${e.message}")
            SubmissionResult(false, "DATABASE_ERROR")
        }
    }

    private fun validateLocal(type: CardType, price: Int, seri: String, pin: String, fail: (String) -> Unit): Boolean {
        when {
            !config.cardEnabled -> fail(language.msg("card.disabled"))
            type !in config.enabledCardTypes -> fail(language.msg("card.type-disabled"))
            price !in config.donateAmounts.keys -> fail(language.msg("card.invalid-price"))
            !VALID_INPUT.matches(seri) || !VALID_INPUT.matches(pin) -> fail(language.msg("card.invalid-format"))
            else -> return true
        }
        return false
    }

    private fun chargeAfterInsert(
        uuid: UUID, playerName: String, type: CardType, price: Int, seri: String, pin: String,
        source: String, notifyUuid: UUID, processingMsg: String,
        payerName: String? = null, payerUuid: UUID? = null,
        pendingCheckExtra: () -> Boolean = { false }
    ) {
        if (cardLogDAO.countPending(uuid) >= config.maxPendingPerPlayer || pendingCheckExtra()) {
            sendTo(notifyUuid, language.msg("card.rate-limit", "max" to config.maxPendingPerPlayer))
            return
        }
        val requestId = UUID.randomUUID().toString()
        val logId = cardLogDAO.insertPending(
            uuid, playerName, config.server, type, price, seri, pin, requestId,
            source = source, payerName = payerName, payerUuid = payerUuid
        )
        sendTo(notifyUuid, processingMsg)
        applyChargeResult(logId, uuid, playerName, type, price, seri, pin, requestId, notifyUuid)
    }

    private fun applyChargeResult(
        logId: Long, uuid: UUID, playerName: String, type: CardType, price: Int,
        seri: String, pin: String, requestId: String, notifyUuid: UUID = uuid
    ) {
        when (val result = provider.charge(Card(type, price, seri, pin, requestId, logId))) {
            is CardResult.Success -> handleSuccess(logId, uuid, playerName, type, price, result.realPrice)
            is CardResult.Pending -> {
                waitingList[logId] = CardWaiting(logId, uuid, playerName, type, price, seri, pin, result.requestId, System.currentTimeMillis())
                sendTo(notifyUuid, language.msg("card.pending"))
            }
            is CardResult.Failed -> handleFailed(logId, uuid, playerName, result.message)
        }
    }

    private fun recheckAll() {
        val now = System.currentTimeMillis()
        for (w in waitingList.values.toList()) {
            try {
                when (val result = provider.recheck(w)) {
                    is CardResult.Success -> {
                        waitingList.remove(w.logId)
                        handleSuccess(w.logId, w.uuid, w.playerName, w.type, w.price, result.realPrice)
                    }
                    is CardResult.Failed -> {
                        waitingList.remove(w.logId)
                        handleFailed(w.logId, w.uuid, w.playerName, result.message)
                    }
                    is CardResult.Pending -> if (now - w.createdAtMillis > MAX_WAIT_MILLIS) {
                        waitingList.remove(w.logId)
                        handleFailed(w.logId, w.uuid, w.playerName, "Quá thời gian chờ xử lý (30 phút)")
                    }
                }
            } catch (e: Exception) {
                plugin.logger.warning("Lỗi recheck thẻ #${w.logId}: ${e.message}")
            }
        }
    }

    private fun handleSuccess(
        logId: Long, uuid: UUID, playerName: String,
        type: CardType, declaredPrice: Int, realPriceFromApi: Int
    ) {
        val realPrice = if (realPriceFromApi > 0) realPriceFromApi else declaredPrice
        val wrongPrice = realPrice != declaredPrice
        if (wrongPrice && config.wrongPriceMode == "reject") {
            handleFailed(logId, uuid, playerName,
                "Sai mệnh giá (thẻ ${FormatUtils.formatVnd(realPrice.toLong())})")
            return
        }
        val point = if (wrongPrice) {
            PointCalculator.wrongPricePoint(realPrice, config.donateAmounts, config.wrongPricePenalty)
        } else {
            PointCalculator.applyPromo(PointCalculator.basePointFor(declaredPrice, config.donateAmounts), config.currentExtraRate())
        }
        val creditedPrice = if (wrongPrice) realPrice else declaredPrice
        if (!cardLogDAO.claimForCredit(logId)) return
        val credited = try {
            if (economy.requiresMainThread) SchedulerUtils.callSync { economy.addPoints(uuid, point) }
            else economy.addPoints(uuid, point)
        } catch (e: Exception) {
            plugin.logger.severe("Economy error for card #$logId: ${e.message}"); false
        }
        if (!credited) {
            cardLogDAO.releaseCreditClaim(logId)
            cardLogDAO.findById(logId)?.let { row ->
                waitingList[logId] = CardWaiting(
                    logId, uuid, playerName, type, declaredPrice,
                    row.seri, row.pin, row.requestId ?: "", row.createdAt?.time ?: System.currentTimeMillis()
                )
            }
            plugin.logger.severe("Could not credit $point points to $playerName (card #$logId); will retry.")
            return
        }
        val newTotal: Long
        try {
            db.getConnection().use { conn ->
                conn.autoCommit = false
                try {
                    if (!cardLogDAO.finalizeCredit(conn, logId, if (wrongPrice) "WRONG_PRICE" else "SUCCESS", realPrice, point))
                        throw SQLException("Card #$logId is not in CREDITING state")
                    playerDataDAO.addTotal(conn, uuid, playerName, creditedPrice.toLong(), 0L, point.toLong())
                    conn.commit()
                } catch (e: SQLException) {
                    conn.rollback(); plugin.logger.severe("DB transaction failed: ${e.message}"); throw e
                } finally { conn.autoCommit = true }
            }
            newTotal = playerDataDAO.getTotals(uuid).total
        } catch (e: Exception) {
            plugin.logger.severe("Lỗi chốt giao dịch thẻ #$logId: ${e.message}")
            try {
                if (economy.requiresMainThread) SchedulerUtils.callSync { economy.takePoints(uuid, point) }
                else economy.takePoints(uuid, point)
                cardLogDAO.releaseCreditClaim(logId)
                plugin.logger.warning("Đã thu hồi $point point của $playerName do lỗi chốt DB thẻ #$logId.")
            } catch (revertEx: Exception) {
                plugin.logger.severe("NGUY CƠ: Không thể thu hồi $point point của $playerName: ${revertEx.message}")
            }
            return
        }

        val successMsg = if (wrongPrice) {
            language.msg("card.success-wrong-price", "real" to FormatUtils.formatVnd(realPrice.toLong()),
                "point" to point, "unit" to config.pointUnit)
        } else {
            language.msg("card.success", "price" to FormatUtils.formatVnd(declaredPrice.toLong()),
                "point" to point, "unit" to config.pointUnit)
        }
        SchedulerUtils.runSync {
            deliverOrQueue(uuid, successMsg)
            (config.donateCommands[creditedPrice] ?: emptyList()).forEach {
                val safePlayerName = if (playerName.contains(" ") && !playerName.startsWith("\"")) "\"$playerName\"" else playerName
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), it.replace("%PLAYER%", safePlayerName))
            }
            if (config.announceCharge) {
                Bukkit.broadcastMessage(language.msg("card.broadcast",
                    "player" to playerName, "price" to FormatUtils.formatVnd(creditedPrice.toLong())))
            }
        }
        milestones.check(uuid, playerName, newTotal)
        leaderBoard.refreshAsync()
        val row = cardLogDAO.findById(logId)
        row?.payerUuid?.takeIf { it != uuid }?.let { payerUuid ->
            sendTo(payerUuid, language.msg("card.gift-success-payer",
                "player" to playerName, "price" to FormatUtils.formatVnd(creditedPrice.toLong())))
        }
        try {
            onSuccessNotify?.invoke(
                playerName, creditedPrice.toLong(), point,
                row?.source ?: "MINECRAFT", row?.payerDiscordId
            )
        } catch (e: Exception) {
            plugin.logger.warning("Discord card notify lỗi: ${e.message}")
        }
    }

    private fun handleFailed(logId: Long, uuid: UUID, playerName: String, message: String) {
        try { cardLogDAO.updateResultStandalone(logId, "FAILED", 0, 0, message) }
        catch (e: Exception) { plugin.logger.severe("Không update được log thẻ #$logId: ${e.message}") }
        sendTo(uuid, language.msg("card.failed", "reason" to message))
        cardLogDAO.findById(logId)?.payerUuid?.takeIf { it != uuid }?.let { payerUuid ->
            sendTo(payerUuid, language.msg("card.gift-failed-payer", "player" to playerName, "reason" to message))
        }
    }

    fun adminCheck(requestId: String, reply: (String) -> Unit) {
        SchedulerUtils.runAsync {
            val row = cardLogDAO.findByRequestId(requestId)
            if (row == null) {
                SchedulerUtils.runSync { reply(language.msg("admin.check-not-found", "id" to requestId)) }
                return@runAsync
            }
            val waiting = CardWaiting(
                row.id, row.uuid, row.playerName,
                CardType.fromString(row.cardType) ?: CardType.VIETTEL,
                row.cardPrice, row.seri, row.pin, requestId,
                row.createdAt?.time ?: System.currentTimeMillis()
            )
            val result = provider.recheck(waiting)
            val statusText = when (result) {
                is CardResult.Success -> "SUCCESS (mệnh giá thật: ${result.realPrice})"
                is CardResult.Pending -> "PENDING (đang xử lý)"
                is CardResult.Failed -> "FAILED (${result.message})"
            }
            SchedulerUtils.runSync {
                reply(language.msg("admin.check-result", "id" to requestId, "db" to row.status, "api" to statusText))
            }
            if (result is CardResult.Success && row.status == "PENDING") {
                waitingList.remove(row.id)
                handleSuccess(row.id, row.uuid, row.playerName, waiting.type, row.cardPrice, result.realPrice)
            }
        }
    }

    private fun sendTo(uuid: UUID, message: String) = SchedulerUtils.runSync { deliverOrQueue(uuid, message) }

    private fun deliverOrQueue(uuid: UUID, message: String) {
        val player = Bukkit.getPlayer(uuid)
        if (player != null && player.isOnline) player.sendMessage(message) else queueNotification(uuid, message)
    }

    fun flushNotifications(uuid: UUID) {
        val messages = pendingNotifications.remove(uuid) ?: return
        SchedulerUtils.runSync { Bukkit.getPlayer(uuid)?.let { p -> messages.forEach { p.sendMessage(it) } } }
    }

    fun queueNotification(uuid: UUID, message: String) {
        val messages = pendingNotifications.computeIfAbsent(uuid) { mutableListOf() }
        synchronized(messages) {
            if (messages.size >= 20) messages.removeAt(0)
            messages.add(message)
        }
    }

    fun clearRuntimeState() {
        waitingList.clear(); pendingNotifications.clear(); submitCooldowns.clear()
    }
}
