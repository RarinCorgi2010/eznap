package net.ezpay.database

import net.ezpay.bank.BankTransaction
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Timestamp
import java.util.UUID

class BankLogDAO(private val db: DatabaseManager) {

    private val hasOrderDetailColumns: Boolean by lazy {
        try {
            db.withConn { conn ->
                conn.prepareStatement("SELECT pay_bank_code FROM ezpay_bank_logs WHERE 1=0").use { it.executeQuery().close() }
                true
            }
        } catch (_: SQLException) {
            false
        }
    }

    @JvmOverloads
    fun insertPending(
        uuid: UUID, playerName: String, amount: Long,
        content: String, provider: String, expiredAtMillis: Long,
        source: String = "MINECRAFT", payerDiscordId: String? = null,
        payerName: String? = null, externalRequestId: String? = null,
        discordMessageId: String? = null, payerUuid: UUID? = null,
        payBankCode: String? = null, payAccountNumber: String? = null,
        payAccountName: String? = null, payContent: String? = null,
        payCheckoutUrl: String? = null
    ): Long = if (hasOrderDetailColumns) {
        db.insertId(
            "INSERT INTO ezpay_bank_logs (uuid, player_name, amount, content, provider, status, expired_at, " +
                "source, payer_discord_id, payer_name, external_request_id, discord_message_id, payer_uuid, " +
                "pay_bank_code, pay_account_number, pay_account_name, pay_content, pay_checkout_url) " +
                "VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        ) {
            setString(1, uuid.toString()); setString(2, playerName); setLong(3, amount)
            setString(4, content); setString(5, provider); setTimestamp(6, Timestamp(expiredAtMillis))
            setString(7, source); setString(8, payerDiscordId); setString(9, payerName)
            setString(10, externalRequestId); setString(11, discordMessageId); setString(12, payerUuid?.toString())
            setString(13, payBankCode); setString(14, payAccountNumber); setString(15, payAccountName)
            setString(16, payContent); setString(17, payCheckoutUrl)
        }
    } else {
        db.insertId(
            "INSERT INTO ezpay_bank_logs (uuid, player_name, amount, content, provider, status, expired_at, " +
                "source, payer_discord_id, payer_name, external_request_id, discord_message_id, payer_uuid) " +
                "VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?, ?)"
        ) {
            setString(1, uuid.toString()); setString(2, playerName); setLong(3, amount)
            setString(4, content); setString(5, provider); setTimestamp(6, Timestamp(expiredAtMillis))
            setString(7, source); setString(8, payerDiscordId); setString(9, payerName)
            setString(10, externalRequestId); setString(11, discordMessageId); setString(12, payerUuid?.toString())
        }
    }

    fun findById(id: Long) = db.query("SELECT * FROM ezpay_bank_logs WHERE id = ?", { setLong(1, id) }, ::rowOf)
    fun findByExternalRequestId(requestId: String) =
        db.query("SELECT * FROM ezpay_bank_logs WHERE external_request_id = ?", { setString(1, requestId) }, ::rowOf)

    fun getPendingByDiscord(discordId: String) = db.query(
        "SELECT * FROM ezpay_bank_logs WHERE payer_discord_id = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1",
        { setString(1, discordId) }, ::rowOf
    )
    fun getPendingByPayer(uuid: UUID) = db.query(
        "SELECT * FROM ezpay_bank_logs WHERE payer_uuid = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1",
        { setString(1, uuid.toString()) }, ::rowOf
    )
    fun getPendingByPlayer(uuid: UUID) = db.query(
        "SELECT * FROM ezpay_bank_logs WHERE uuid = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1",
        { setString(1, uuid.toString()) }, ::rowOf
    )

    fun historyByDiscord(discordId: String, offset: Int, limit: Int) = db.queryList(
        "SELECT * FROM ezpay_bank_logs WHERE payer_discord_id = ? ORDER BY id DESC LIMIT ? OFFSET ?",
        { setString(1, discordId); setInt(2, limit); setInt(3, offset) }, ::rowOf
    )
    fun history(uuid: UUID, offset: Int, limit: Int) = db.queryList(
        "SELECT * FROM ezpay_bank_logs WHERE uuid = ? ORDER BY id DESC LIMIT ? OFFSET ?",
        { setString(1, uuid.toString()); setInt(2, limit); setInt(3, offset) }, ::rowOf
    )

    fun updateDiscordMessage(id: Long, discordMessageId: String) {
        db.exec("UPDATE ezpay_bank_logs SET discord_message_id = ? WHERE id = ?") {
            setString(1, discordMessageId); setLong(2, id)
        }
    }

    fun markAmountMismatch(id: Long, receivedAmount: Long): Boolean = db.exec(
        "UPDATE ezpay_bank_logs SET status = 'AMOUNT_MISMATCH', received_amount = ? " +
            "WHERE id = ? AND status IN ('PENDING', 'EXPIRED')"
    ) {
        setLong(1, receivedAmount); setLong(2, id)
    } == 1

    fun contentExists(content: String): Boolean =
        db.query("SELECT 1 FROM ezpay_bank_logs WHERE content = ? LIMIT 1", { setString(1, content) }) { true } == true

    fun bankTxExists(bankTxId: String): Boolean =
        db.query("SELECT 1 FROM ezpay_bank_logs WHERE bank_tx_id = ? LIMIT 1", { setString(1, bankTxId) }) { true } == true

    fun claimForCredit(id: Long, bankTxId: String, receivedAmount: Long): Boolean = try {
        db.exec(
            "UPDATE ezpay_bank_logs SET status = 'CREDITING', bank_tx_id = ?, received_amount = ? " +
                "WHERE id = ? AND status IN ('PENDING', 'EXPIRED')"
        ) { setString(1, bankTxId); setLong(2, receivedAmount); setLong(3, id) } == 1
    } catch (_: SQLException) { false }

    fun releaseCreditClaim(id: Long) {
        db.exec("UPDATE ezpay_bank_logs SET status = 'PENDING', bank_tx_id = NULL WHERE id = ? AND status = 'CREDITING'") {
            setLong(1, id)
        }
    }

    fun markSuccess(conn: Connection, id: Long, bankTxId: String, pointGiven: Int, receivedAmount: Long): Boolean = try {
        conn.prepareStatement(
            "UPDATE ezpay_bank_logs SET status = 'SUCCESS', bank_tx_id = ?, point_given = ?, received_amount = ?, " +
                "completed_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'CREDITING' AND bank_tx_id = ?"
        ).use { ps ->
            ps.setString(1, bankTxId); ps.setInt(2, pointGiven); ps.setLong(3, receivedAmount)
            ps.setLong(4, id); ps.setString(5, bankTxId); ps.executeUpdate() > 0
        }
    } catch (_: SQLException) { false }

    fun markStatus(id: Long, status: String): Boolean {
        val allowed = if (status == "EXPIRED") "('PENDING')" else "('PENDING', 'EXPIRED')"
        return db.exec("UPDATE ezpay_bank_logs SET status = ? WHERE id = ? AND status IN $allowed") {
            setString(1, status); setLong(2, id)
        } == 1
    }

    fun getPendingAll(includeExpiredLate: Boolean): List<BankTransaction> {
        if (!includeExpiredLate) {
            return db.queryList(
                "SELECT * FROM ezpay_bank_logs WHERE status = 'PENDING' ORDER BY id",
                map = ::rowOf
            )
        }
        val lateCutoff = Timestamp(System.currentTimeMillis() - LATE_WINDOW_MILLIS)
        return db.queryList(
            "SELECT * FROM ezpay_bank_logs WHERE status = 'PENDING' " +
                "OR (status = 'EXPIRED' AND (expired_at IS NULL OR expired_at >= ?)) ORDER BY id",
            { setTimestamp(1, lateCutoff) },
            ::rowOf
        )
    }

    fun getCheckableForPayer(uuid: UUID, includeExpiredLate: Boolean): BankTransaction? {
        val sql = if (includeExpiredLate) {
            "SELECT * FROM ezpay_bank_logs WHERE (payer_uuid = ? OR (payer_uuid IS NULL AND uuid = ?)) " +
                "AND (status = 'PENDING' OR (status = 'EXPIRED' AND (expired_at IS NULL OR expired_at >= ?))) " +
                "ORDER BY id DESC LIMIT 1"
        } else {
            "SELECT * FROM ezpay_bank_logs WHERE (payer_uuid = ? OR (payer_uuid IS NULL AND uuid = ?)) " +
                "AND status = 'PENDING' ORDER BY id DESC LIMIT 1"
        }
        return db.query(sql, {
            setString(1, uuid.toString())
            setString(2, uuid.toString())
            if (includeExpiredLate) setTimestamp(3, Timestamp(System.currentTimeMillis() - LATE_WINDOW_MILLIS))
        }, ::rowOf)
    }

    companion object {
        private const val LATE_WINDOW_MILLIS = 24L * 60L * 60L * 1000L
    }

    fun statsSince(days: Int): Pair<Int, Long> =
        db.query(
            "SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM ezpay_bank_logs WHERE status = 'SUCCESS' AND ${db.dateSince("created_at", days)}"
        ) { getInt(1) to getLong(2) } ?: (0 to 0L)

    fun countPendingAll(): Int =
        db.query("SELECT COUNT(*) FROM ezpay_bank_logs WHERE status = 'PENDING'") { getInt(1) } ?: 0

    private fun rowOf(rs: ResultSet) = BankTransaction(
        rs.getLong("id"), UUID.fromString(rs.getString("uuid")), rs.getString("player_name"),
        rs.getLong("amount"), rs.getString("content"), rs.getString("provider"),
        rs.getString("bank_tx_id"), rs.getString("status"), rs.getInt("point_given"),
        rs.getTimestamp("expired_at")?.time ?: 0L, rs.getTimestamp("created_at")?.time ?: 0L,
        rs.getString("source") ?: "MINECRAFT", rs.getString("payer_discord_id"), rs.getString("payer_name"),
        rs.getString("external_request_id"), rs.getString("discord_message_id"),
        rs.getLong("received_amount").let { if (rs.wasNull()) null else it },
        rs.getString("payer_uuid")?.let(UUID::fromString),
        if (hasOrderDetailColumns) rs.getString("pay_bank_code") else null,
        if (hasOrderDetailColumns) rs.getString("pay_account_number") else null,
        if (hasOrderDetailColumns) rs.getString("pay_account_name") else null,
        if (hasOrderDetailColumns) rs.getString("pay_content") else null,
        if (hasOrderDetailColumns) rs.getString("pay_checkout_url") else null
    )
}
