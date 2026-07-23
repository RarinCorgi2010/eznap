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
import org.bukkit.plugin.java.JavaPlugin
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Luồng nạp thẻ hoàn chỉnh: validate → rate-limit → log PENDING → charge API
 * → recheck 30s/lần (tối đa 30 phút) → cộng thưởng.
 */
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
        const val RECHECK_INTERVAL_TICKS = 30L * 20L
        const val MAX_WAIT_MILLIS = 30L * 60L * 1000L
    }

    /** Thẻ PENDING đang chờ đối soát, key = logId. */
    private val waitingList = ConcurrentHashMap<Long, CardWaiting>()

    /** Thông báo chờ cho player offline, key = uuid. */
    private val pendingNotifications = ConcurrentHashMap<UUID, MutableList<String>>()
    private val submitCooldowns = ConcurrentHashMap<UUID, Long>()
    private val submitCooldownMillis = 3_000L

    fun checkSubmitCooldown(uuid: UUID): Boolean {
        val now = System.currentTimeMillis()
        val previous = submitCooldowns.putIfAbsent(uuid, now)
        if (previous == null) return true
        if (now - previous >= submitCooldownMillis) {
            submitCooldowns[uuid] = now
            return true
        }
        return false
    }

    fun start() {
        // Restart recovery: load thẻ PENDING từ DB rồi đối soát tiếp
        SchedulerUtils.runAsync {
            val pending = cardLogDAO.getPendingAll()
            pending.forEach { waitingList[it.logId] = it }
            if (pending.isNotEmpty()) {
                plugin.logger.info("Khôi phục ${pending.size} thẻ PENDING, tiếp tục đối soát.")
            }
        }
        SchedulerUtils.runAsyncRepeat(RECHECK_INTERVAL_TICKS, RECHECK_INTERVAL_TICKS) { recheckAll() }
    }

    fun pendingCount(): Int = waitingList.size

    /**
     * Nhận thẻ từ player (gọi từ main thread — GUI/command). Toàn bộ phần nặng chạy async.
     */
    fun submit(uuid: UUID, playerName: String, type: CardType, price: Int, seri: String, pin: String) {
        if (!config.cardEnabled) {
            sendTo(uuid, language.msg("card.disabled"))
            return
        }
        if (type !in config.enabledCardTypes) {
            sendTo(uuid, language.msg("card.type-disabled"))
            return
        }
        if (price !in config.donateAmounts.keys) {
            sendTo(uuid, language.msg("card.invalid-price"))
            return
        }
        if (!VALID_INPUT.matches(seri) || !VALID_INPUT.matches(pin)) {
            sendTo(uuid, language.msg("card.invalid-format"))
            return
        }

        SchedulerUtils.runAsync {
            try {
                if (cardLogDAO.countPending(uuid) >= config.maxPendingPerPlayer) {
                    sendTo(uuid, language.msg("card.rate-limit", "max" to config.maxPendingPerPlayer))
                    return@runAsync
                }
                val requestId = UUID.randomUUID().toString()
                // Ghi log PENDING TRƯỚC khi gọi API — nếu server sập giữa chừng vẫn đối soát được
                val logId = cardLogDAO.insertPending(uuid, playerName, config.server, type, price, seri, pin, requestId)
                sendTo(uuid, language.msg("card.processing"))

                val card = Card(type, price, seri, pin, requestId, logId)
                when (val result = provider.charge(card)) {
                    is CardResult.Success -> handleSuccess(logId, uuid, playerName, type, price, result.realPrice)
                    is CardResult.Pending -> {
                        waitingList[logId] = CardWaiting(
                            logId, uuid, playerName, type, price, seri, pin,
                            result.requestId, System.currentTimeMillis()
                        )
                        sendTo(uuid, language.msg("card.pending"))
                    }
                    is CardResult.Failed -> handleFailed(logId, uuid, playerName, type, price, result.message)
                }
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi xử lý thẻ của $playerName: ${e.message}")
                sendTo(uuid, language.msg("card.error"))
            }
        }
    }

    fun submitGift(
        payer: org.bukkit.entity.Player,
        beneficiaryUuid: UUID,
        beneficiaryName: String,
        type: CardType,
        price: Int,
        seri: String,
        pin: String
    ) {
        if (!config.cardEnabled) return language.send(payer, "card.disabled")
        if (type !in config.enabledCardTypes) return language.send(payer, "card.type-disabled")
        if (price !in config.donateAmounts.keys) return language.send(payer, "card.invalid-price")
        if (!VALID_INPUT.matches(seri) || !VALID_INPUT.matches(pin)) {
            return language.send(payer, "card.invalid-format")
        }
        val payerUuid = payer.uniqueId
        val payerName = payer.name
        SchedulerUtils.runAsync {
            try {
                if (cardLogDAO.countPending(beneficiaryUuid) >= config.maxPendingPerPlayer ||
                    cardLogDAO.countPendingByPayer(payerUuid) >= config.maxPendingPerPlayer) {
                    sendTo(payerUuid, language.msg("card.rate-limit", "max" to config.maxPendingPerPlayer))
                    return@runAsync
                }
                val requestId = UUID.randomUUID().toString()
                val logId = cardLogDAO.insertPending(
                    beneficiaryUuid, beneficiaryName, config.server, type, price, seri, pin, requestId,
                    source = "MINECRAFT_GIFT", payerName = payerName, payerUuid = payerUuid
                )
                sendTo(payerUuid, language.msg("card.gift-processing", "player" to beneficiaryName))
                when (val result = provider.charge(Card(type, price, seri, pin, requestId, logId))) {
                    is CardResult.Success -> handleSuccess(logId, beneficiaryUuid, beneficiaryName, type, price, result.realPrice)
                    is CardResult.Pending -> {
                        waitingList[logId] = CardWaiting(
                            logId, beneficiaryUuid, beneficiaryName, type, price, seri, pin,
                            result.requestId, System.currentTimeMillis()
                        )
                        sendTo(payerUuid, language.msg("card.pending"))
                    }
                    is CardResult.Failed -> handleFailed(
                        logId, beneficiaryUuid, beneficiaryName, type, price, result.message
                    )
                }
            } catch (e: Exception) {
                plugin.logger.severe("Lỗi nạp thẻ tặng từ $payerName cho $beneficiaryName: ${e.message}")
                sendTo(payerUuid, language.msg("card.error"))
            }
        }
    }

    /** Nhận thẻ từ Discord API và trả ngay log PENDING; provider tiếp tục xử lý async. */
    fun submitFromDiscord(
        beneficiaryUuid: UUID,
        beneficiaryName: String,
        payerDiscordId: String,
        payerUuid: UUID?,
        payerName: String,
        type: CardType,
        price: Int,
        seri: String,
        pin: String,
        externalRequestId: String,
        discordMessageId: String? = null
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
            (payerUuid != null && cardLogDAO.countPendingByPayer(payerUuid) >= config.maxPendingPerPlayer)) {
            return SubmissionResult(false, "PENDING_TRANSACTION_EXISTS")
        }

        return try {
            val providerRequestId = UUID.randomUUID().toString()
            val logId = cardLogDAO.insertPending(
                beneficiaryUuid, beneficiaryName, config.server, type, price, seri, pin, providerRequestId,
                source = "DISCORD", payerDiscordId = payerDiscordId, payerName = payerName,
                externalRequestId = externalRequestId, discordMessageId = discordMessageId,
                payerUuid = payerUuid
            )
            SchedulerUtils.runAsync {
                try {
                    val card = Card(type, price, seri, pin, providerRequestId, logId)
                    when (val result = provider.charge(card)) {
                        is CardResult.Success -> handleSuccess(logId, beneficiaryUuid, beneficiaryName, type, price, result.realPrice)
                        is CardResult.Pending -> waitingList[logId] = CardWaiting(
                            logId, beneficiaryUuid, beneficiaryName, type, price, seri, pin,
                            result.requestId, System.currentTimeMillis()
                        )
                        is CardResult.Failed -> handleFailed(
                            logId, beneficiaryUuid, beneficiaryName, type, price, result.message
                        )
                    }
                } catch (e: Exception) {
                    handleFailed(logId, beneficiaryUuid, beneficiaryName, type, price, "Lỗi provider: ${e.message}")
                }
            }
            SubmissionResult(true, "OK", logId)
        } catch (e: Exception) {
            plugin.logger.warning("Không nhận được thẻ Discord $externalRequestId: ${e.message}")
            SubmissionResult(false, "DATABASE_ERROR")
        }
    }

    /** Đối soát toàn bộ WaitingList — chạy trên async thread. */
    private fun recheckAll() {
        val now = System.currentTimeMillis()
        for (waiting in waitingList.values.toList()) {
            try {
                when (val result = provider.recheck(waiting)) {
                    is CardResult.Success -> {
                        waitingList.remove(waiting.logId)
                        handleSuccess(waiting.logId, waiting.uuid, waiting.playerName, waiting.type, waiting.price, result.realPrice)
                    }
                    is CardResult.Failed -> {
                        waitingList.remove(waiting.logId)
                        handleFailed(waiting.logId, waiting.uuid, waiting.playerName, waiting.type, waiting.price, result.message)
                    }
                    is CardResult.Pending -> {
                        if (now - waiting.createdAtMillis > MAX_WAIT_MILLIS) {
                            waitingList.remove(waiting.logId)
                            handleFailed(waiting.logId, waiting.uuid, waiting.playerName, waiting.type, waiting.price,
                                "Quá thời gian chờ xử lý (30 phút)")
                        }
                    }
                }
            } catch (e: Exception) {
                plugin.logger.warning("Lỗi recheck thẻ #${waiting.logId}: ${e.message}")
            }
        }
    }

    /** Chạy trên ASYNC thread. realPriceFromApi = 0 nghĩa là API không báo mệnh giá thật. */
    private fun handleSuccess(
        logId: Long, uuid: UUID, playerName: String,
        type: CardType, declaredPrice: Int, realPriceFromApi: Int
    ) {
        val realPrice = if (realPriceFromApi > 0) realPriceFromApi else declaredPrice
        val wrongPrice = realPrice != declaredPrice

        if (wrongPrice && config.wrongPriceMode == "reject") {
            handleFailed(logId, uuid, playerName, type, declaredPrice,
                "Sai mệnh giá (thẻ ${FormatUtils.formatVnd(realPrice.toLong())})")
            return
        }

        val extraRate = config.currentExtraRate()
        val point: Int = if (wrongPrice) {
            PointCalculator.wrongPricePoint(realPrice, config.donateAmounts, config.wrongPricePenalty)
        } else {
            PointCalculator.applyPromo(
                PointCalculator.basePointFor(declaredPrice, config.donateAmounts), extraRate
            )
        }
        val creditedPrice = if (wrongPrice) realPrice else declaredPrice

        // Cộng point trước, rồi chốt DB trong 1 transaction
        if (!cardLogDAO.claimForCredit(logId)) return
        val credited = try {
            SchedulerUtils.callSync { economy.addPoints(uuid, point) }
        } catch (e: Exception) {
            plugin.logger.severe("Economy error for card #$logId: ${e.message}")
            false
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
        if (false && !economy.addPoints(uuid, point)) {
            plugin.logger.severe("Không cộng được $point point cho $playerName (thẻ #$logId)!")
        }
        val newTotal: Long
        try {
            db.getConnection().use { conn ->
                conn.autoCommit = false
                try {
                    val finalized = cardLogDAO.finalizeCredit(
                        conn, logId, if (wrongPrice) "WRONG_PRICE" else "SUCCESS", realPrice, point
                    )
                    if (!finalized) throw SQLException("Card #$logId is not in CREDITING state")
                    playerDataDAO.addTotal(conn, uuid, playerName, creditedPrice.toLong(), 0L, point.toLong())
                    conn.commit()
                } catch (e: SQLException) {
                    conn.rollback()
                    plugin.logger.severe("DB transaction failed: ${e.message}")
                    throw e
                } finally {
                    conn.autoCommit = true
                }
            }
            newTotal = playerDataDAO.getTotals(uuid).total
        } catch (e: Exception) {
            plugin.logger.severe("Lỗi chốt giao dịch thẻ #$logId: ${e.message}")
            return
        }

        val successMsg = if (wrongPrice) {
            language.msg("card.success-wrong-price",
                "real" to FormatUtils.formatVnd(realPrice.toLong()),
                "point" to point, "unit" to config.pointUnit)
        } else {
            language.msg("card.success",
                "price" to FormatUtils.formatVnd(declaredPrice.toLong()),
                "point" to point, "unit" to config.pointUnit)
        }

        // Phần chạm Bukkit API — về MAIN thread
        SchedulerUtils.runSync {
            deliverOrQueue(uuid, successMsg)
            val commands = config.donateCommands[creditedPrice] ?: emptyList()
            commands.forEach { cmd ->
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%PLAYER%", playerName))
            }
            if (config.announceCharge) {
                Bukkit.broadcastMessage(
                    language.msg("card.broadcast",
                        "player" to playerName,
                        "price" to FormatUtils.formatVnd(creditedPrice.toLong()))
                )
            }
        }

        milestones.check(uuid, playerName, newTotal)
        leaderBoard.refreshAsync()
        cardLogDAO.findById(logId)?.payerUuid?.takeIf { it != uuid }?.let { payerUuid ->
            sendTo(payerUuid, language.msg("card.gift-success-payer",
                "player" to playerName, "price" to FormatUtils.formatVnd(creditedPrice.toLong())))
        }
    }

    private fun handleFailed(
        logId: Long, uuid: UUID, playerName: String,
        type: CardType, price: Int, message: String
    ) {
        try {
            cardLogDAO.updateResultStandalone(logId, "FAILED", 0, 0, message)
        } catch (e: Exception) {
            plugin.logger.severe("Không update được log thẻ #$logId: ${e.message}")
        }
        sendTo(uuid, language.msg("card.failed", "reason" to message))
        cardLogDAO.findById(logId)?.payerUuid?.takeIf { it != uuid }?.let { payerUuid ->
            sendTo(payerUuid, language.msg("card.gift-failed-payer",
                "player" to playerName, "reason" to message))
        }
    }

    /**
     * /ezpay check <request_id> — đối soát 1 thẻ với API, báo kết quả qua [reply].
     * Nếu API trả SUCCESS mà log vẫn PENDING → chạy luồng cộng thưởng.
     */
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
                reply(language.msg("admin.check-result",
                    "id" to requestId, "db" to row.status, "api" to statusText))
            }
            if (result is CardResult.Success && row.status == "PENDING") {
                waitingList.remove(row.id)
                handleSuccess(row.id, row.uuid, row.playerName, waiting.type, row.cardPrice, result.realPrice)
            }
        }
    }

    /** Gửi message an toàn từ mọi thread; nếu offline thì xếp hàng chờ đến khi login. */
    private fun sendTo(uuid: UUID, message: String) {
        SchedulerUtils.runSync { deliverOrQueue(uuid, message) }
    }

    /** PHẢI gọi trên main thread. */
    private fun deliverOrQueue(uuid: UUID, message: String) {
        val player = Bukkit.getPlayer(uuid)
        if (player != null && player.isOnline) {
            player.sendMessage(message)
        } else {
            queueNotification(uuid, message)
        }
    }

    /** Gọi từ PlayerJoinEvent để trả các thông báo còn nợ. */
    fun flushNotifications(uuid: UUID) {
        val messages = pendingNotifications.remove(uuid) ?: return
        SchedulerUtils.runSync {
            Bukkit.getPlayer(uuid)?.let { p -> messages.forEach { p.sendMessage(it) } }
        }
    }

    fun queueNotification(uuid: UUID, message: String) {
        val messages = pendingNotifications.computeIfAbsent(uuid) { mutableListOf() }
        synchronized(messages) {
            if (messages.size >= 20) messages.removeAt(0)
            messages.add(message)
        }
    }

    fun clearRuntimeState() {
        waitingList.clear()
        pendingNotifications.clear()
        submitCooldowns.clear()
    }
}
