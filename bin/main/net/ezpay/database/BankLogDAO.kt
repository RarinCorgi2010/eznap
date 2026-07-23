package net.ezpay.database

import net.ezpay.bank.BankTransaction
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.sql.Timestamp
import java.util.UUID

class BankLogDAO(private val db: DatabaseManager) {

    fun insertPending(
        uuid: UUID, playerName: String, amount: Long,
        content: String, provider: String, expiredAtMillis: Long,
        source: String = "MINECRAFT", payerDiscordId: String? = null,
        payerName: String? = null, externalRequestId: String? = null,
        discordMessageId: String? = null, payerUuid: UUID? = null
    ): Long = db.getConnection().use { conn ->
        conn.prepareStatement(
            "INSERT INTO ezpay_bank_logs (uuid, player_name, amount, content, provider, status, expired_at, " +
                "source, payer_discord_id, payer_name, external_request_id, discord_message_id, payer_uuid) " +
                "VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?, ?)",
            Statement.RETURN_GENERATED_KEYS
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.setString(2, playerName)
            ps.setLong(3, amount)
            ps.setString(4, content)
            ps.setString(5, provider)
            ps.setTimestamp(6, Timestamp(expiredAtMillis))
            ps.setString(7, source)
            ps.setString(8, payerDiscordId)
            ps.setString(9, payerName)
            ps.setString(10, externalRequestId)
            ps.setString(11, discordMessageId)
            ps.setString(12, payerUuid?.toString())
            ps.executeUpdate()
            ps.generatedKeys.use { rs ->
                if (rs.next()) rs.getLong(1) else error("Không lấy được generated key")
            }
        }
    }

    fun findById(id: Long): BankTransaction? = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT * FROM ezpay_bank_logs WHERE id = ?").use { ps ->
            ps.setLong(1, id)
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun findByExternalRequestId(requestId: String): BankTransaction? = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT * FROM ezpay_bank_logs WHERE external_request_id = ?").use { ps ->
            ps.setString(1, requestId)
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun getPendingByDiscord(discordId: String): BankTransaction? = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT * FROM ezpay_bank_logs WHERE payer_discord_id = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1"
        ).use { ps ->
            ps.setString(1, discordId)
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun getPendingByPayer(uuid: UUID): BankTransaction? = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT * FROM ezpay_bank_logs WHERE payer_uuid = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun historyByDiscord(discordId: String, offset: Int, limit: Int): List<BankTransaction> =
        db.getConnection().use { conn ->
            conn.prepareStatement(
                "SELECT * FROM ezpay_bank_logs WHERE payer_discord_id = ? ORDER BY id DESC LIMIT ? OFFSET ?"
            ).use { ps ->
                ps.setString(1, discordId)
                ps.setInt(2, limit)
                ps.setInt(3, offset)
                ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rowOf(rs)) } }
            }
        }

    fun updateDiscordMessage(id: Long, discordMessageId: String) {
        db.getConnection().use { conn ->
            conn.prepareStatement("UPDATE ezpay_bank_logs SET discord_message_id = ? WHERE id = ?").use { ps ->
                ps.setString(1, discordMessageId)
                ps.setLong(2, id)
                ps.executeUpdate()
            }
        }
    }

    fun recordAmountMismatch(id: Long, receivedAmount: Long) {
        db.getConnection().use { conn ->
            conn.prepareStatement("UPDATE ezpay_bank_logs SET received_amount = ? WHERE id = ?").use { ps ->
                ps.setLong(1, receivedAmount)
                ps.setLong(2, id)
                ps.executeUpdate()
            }
        }
    }

    fun contentExists(content: String): Boolean = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT 1 FROM ezpay_bank_logs WHERE content = ? LIMIT 1").use { ps ->
            ps.setString(1, content)
            ps.executeQuery().use { rs -> rs.next() }
        }
    }

    /** Đã có giao dịch ngân hàng này được ghi nhận chưa (chống dupe). */
    fun bankTxExists(bankTxId: String): Boolean = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT 1 FROM ezpay_bank_logs WHERE bank_tx_id = ? LIMIT 1").use { ps ->
            ps.setString(1, bankTxId)
            ps.executeQuery().use { rs -> rs.next() }
        }
    }

    fun claimForCredit(id: Long, bankTxId: String, receivedAmount: Long): Boolean = try {
        db.getConnection().use { conn ->
            conn.prepareStatement(
                "UPDATE ezpay_bank_logs SET status = 'CREDITING', bank_tx_id = ?, received_amount = ? " +
                    "WHERE id = ? AND status IN ('PENDING', 'EXPIRED')"
            ).use { ps ->
                ps.setString(1, bankTxId)
                ps.setLong(2, receivedAmount)
                ps.setLong(3, id)
                ps.executeUpdate() == 1
            }
        }
    } catch (_: SQLException) {
        false
    }

    fun releaseCreditClaim(id: Long) {
        db.getConnection().use { conn ->
            conn.prepareStatement(
                "UPDATE ezpay_bank_logs SET status = 'PENDING', bank_tx_id = NULL " +
                    "WHERE id = ? AND status = 'CREDITING'"
            ).use { ps ->
                ps.setLong(1, id)
                ps.executeUpdate()
            }
        }
    }

    /**
     * Chốt SUCCESS + ghi bank_tx_id (UNIQUE) trong transaction đang mở.
     * Trả về false nếu bank_tx_id đã tồn tại (bị race — polling chạy song song).
     */
    fun markSuccess(conn: Connection, id: Long, bankTxId: String, pointGiven: Int, receivedAmount: Long): Boolean {
        return try {
            conn.prepareStatement(
                "UPDATE ezpay_bank_logs SET status = 'SUCCESS', bank_tx_id = ?, point_given = ?, received_amount = ?, " +
                    "completed_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'CREDITING' AND bank_tx_id = ?"
            ).use { ps ->
                ps.setString(1, bankTxId)
                ps.setInt(2, pointGiven)
                ps.setLong(3, receivedAmount)
                ps.setLong(4, id)
                ps.setString(5, bankTxId)
                ps.executeUpdate() > 0
            }
        } catch (e: SQLException) {
            // Vi phạm UNIQUE constraint bank_tx_id — giao dịch đã được ghi nhận trước đó
            false
        }
    }

    fun markStatus(id: Long, status: String) {
        db.getConnection().use { conn ->
            conn.prepareStatement("UPDATE ezpay_bank_logs SET status = ? WHERE id = ?").use { ps ->
                ps.setString(1, status)
                ps.setLong(2, id)
                ps.executeUpdate()
            }
        }
    }

    fun getPendingAll(includeExpiredLate: Boolean): List<BankTransaction> = db.getConnection().use { conn ->
        val statuses = if (includeExpiredLate) "('PENDING', 'EXPIRED')" else "('PENDING')"
        conn.prepareStatement(
            "SELECT * FROM ezpay_bank_logs WHERE status IN $statuses ORDER BY id"
        ).use { ps ->
            ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rowOf(rs)) } }
        }
    }

    fun getPendingByPlayer(uuid: UUID): BankTransaction? = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT * FROM ezpay_bank_logs WHERE uuid = ? AND status = 'PENDING' ORDER BY id DESC LIMIT 1"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun history(uuid: UUID, offset: Int, limit: Int): List<BankTransaction> = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT * FROM ezpay_bank_logs WHERE uuid = ? ORDER BY id DESC LIMIT ? OFFSET ?"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.setInt(2, limit)
            ps.setInt(3, offset)
            ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rowOf(rs)) } }
        }
    }

    fun statsSince(days: Int): Pair<Int, Long> {
        val condition =
            if (db.isMysql) "created_at >= DATE_SUB(NOW(), INTERVAL $days DAY)"
            else "created_at >= DATEADD('DAY', -$days, CURRENT_TIMESTAMP)"
        return db.getConnection().use { conn ->
            conn.prepareStatement(
                "SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM ezpay_bank_logs WHERE status = 'SUCCESS' AND $condition"
            ).use { ps ->
                ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) to rs.getLong(2) else 0 to 0L }
            }
        }
    }

    fun countPendingAll(): Int = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT COUNT(*) FROM ezpay_bank_logs WHERE status = 'PENDING'").use { ps ->
            ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
    }

    private fun rowOf(rs: ResultSet) = BankTransaction(
        id = rs.getLong("id"),
        uuid = UUID.fromString(rs.getString("uuid")),
        playerName = rs.getString("player_name"),
        amount = rs.getLong("amount"),
        content = rs.getString("content"),
        provider = rs.getString("provider"),
        bankTxId = rs.getString("bank_tx_id"),
        status = rs.getString("status"),
        pointGiven = rs.getInt("point_given"),
        expiredAtMillis = rs.getTimestamp("expired_at")?.time ?: 0L,
        createdAtMillis = rs.getTimestamp("created_at")?.time ?: 0L,
        source = rs.getString("source") ?: "MINECRAFT",
        payerDiscordId = rs.getString("payer_discord_id"),
        payerName = rs.getString("payer_name"),
        externalRequestId = rs.getString("external_request_id"),
        discordMessageId = rs.getString("discord_message_id"),
        receivedAmount = rs.getLong("received_amount").let { if (rs.wasNull()) null else it },
        payerUuid = rs.getString("payer_uuid")?.let(UUID::fromString)
    )
}
