package net.ezpay.database

import net.ezpay.card.CardType
import net.ezpay.card.CardWaiting
import java.sql.Connection
import java.sql.ResultSet
import java.sql.Timestamp
import java.util.UUID

data class CardLogRow(
    val id: Long, val uuid: UUID, val playerName: String, val cardType: String,
    val cardPrice: Int, val realPrice: Int, val seri: String, val pin: String,
    val requestId: String?, val status: String, val errorMsg: String?, val pointGiven: Int,
    val createdAt: Timestamp?, val source: String, val payerDiscordId: String?,
    val payerName: String?, val externalRequestId: String?, val discordMessageId: String?,
    val payerUuid: UUID?
)

class CardLogDAO(private val db: DatabaseManager) {

    fun claimForCredit(logId: Long): Boolean = db.exec(
        "UPDATE ezpay_card_logs SET status = 'CREDITING', updated_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'PENDING'"
    ) { setLong(1, logId) } == 1

    fun releaseCreditClaim(logId: Long) {
        db.exec("UPDATE ezpay_card_logs SET status = 'PENDING', updated_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'CREDITING'") {
            setLong(1, logId)
        }
    }

    fun insertPending(
        uuid: UUID, playerName: String, server: String,
        type: CardType, price: Int, seri: String, pin: String, requestId: String,
        source: String = "MINECRAFT", payerDiscordId: String? = null,
        payerName: String? = null, externalRequestId: String? = null,
        discordMessageId: String? = null, payerUuid: UUID? = null
    ): Long = db.insertId(
        "INSERT INTO ezpay_card_logs (uuid, player_name, server, card_type, card_price, seri, pin, request_id, status, " +
            "source, payer_discord_id, payer_name, external_request_id, discord_message_id, payer_uuid) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?)"
    ) {
        setString(1, uuid.toString()); setString(2, playerName); setString(3, server)
        setString(4, type.name); setInt(5, price); setString(6, seri); setString(7, pin)
        setString(8, requestId); setString(9, source); setString(10, payerDiscordId)
        setString(11, payerName); setString(12, externalRequestId); setString(13, discordMessageId)
        setString(14, payerUuid?.toString())
    }

    fun findById(id: Long) = db.query("SELECT * FROM ezpay_card_logs WHERE id = ?", { setLong(1, id) }, ::rowOf)
    fun findByExternalRequestId(requestId: String) =
        db.query("SELECT * FROM ezpay_card_logs WHERE external_request_id = ?", { setString(1, requestId) }, ::rowOf)
    fun findByRequestId(requestId: String) =
        db.query("SELECT * FROM ezpay_card_logs WHERE request_id = ?", { setString(1, requestId) }, ::rowOf)

    fun historyByDiscord(discordId: String, offset: Int, limit: Int) = db.queryList(
        "SELECT * FROM ezpay_card_logs WHERE payer_discord_id = ? ORDER BY id DESC LIMIT ? OFFSET ?",
        { setString(1, discordId); setInt(2, limit); setInt(3, offset) }, ::rowOf
    )

    fun history(uuid: UUID, offset: Int, limit: Int) = db.queryList(
        "SELECT * FROM ezpay_card_logs WHERE uuid = ? ORDER BY id DESC LIMIT ? OFFSET ?",
        { setString(1, uuid.toString()); setInt(2, limit); setInt(3, offset) }, ::rowOf
    )

    fun updateDiscordMessage(id: Long, discordMessageId: String) {
        db.exec("UPDATE ezpay_card_logs SET discord_message_id = ? WHERE id = ?") {
            setString(1, discordMessageId); setLong(2, id)
        }
    }

    fun updateResult(conn: Connection, logId: Long, status: String, realPrice: Int, pointGiven: Int, errorMsg: String?) {
        conn.prepareStatement(
            "UPDATE ezpay_card_logs SET status = ?, real_price = ?, point_given = ?, error_msg = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?"
        ).use { ps ->
            ps.setString(1, status); ps.setInt(2, realPrice); ps.setInt(3, pointGiven)
            ps.setString(4, errorMsg); ps.setLong(5, logId); ps.executeUpdate()
        }
    }

    fun updateResultStandalone(logId: Long, status: String, realPrice: Int, pointGiven: Int, errorMsg: String?) =
        db.withConn { updateResult(it, logId, status, realPrice, pointGiven, errorMsg) }

    fun countPending(uuid: UUID): Int =
        db.query("SELECT COUNT(*) FROM ezpay_card_logs WHERE uuid = ? AND status = 'PENDING'",
            { setString(1, uuid.toString()) }) { getInt(1) } ?: 0

    fun countPendingByPayer(uuid: UUID): Int =
        db.query("SELECT COUNT(*) FROM ezpay_card_logs WHERE payer_uuid = ? AND status = 'PENDING'",
            { setString(1, uuid.toString()) }) { getInt(1) } ?: 0

    fun countPendingAll(): Int =
        db.query("SELECT COUNT(*) FROM ezpay_card_logs WHERE status = 'PENDING'") { getInt(1) } ?: 0

    fun finalizeCredit(conn: Connection, logId: Long, status: String, realPrice: Int, pointGiven: Int): Boolean =
        conn.prepareStatement(
            "UPDATE ezpay_card_logs SET status = ?, real_price = ?, point_given = ?, error_msg = NULL, " +
                "updated_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'CREDITING'"
        ).use { ps ->
            ps.setString(1, status); ps.setInt(2, realPrice); ps.setInt(3, pointGiven)
            ps.setLong(4, logId); ps.executeUpdate() == 1
        }

    fun getPendingAll(): List<CardWaiting> = db.withConn { conn ->
        conn.prepareStatement(
            "SELECT id, uuid, player_name, card_type, card_price, seri, pin, request_id, created_at " +
                "FROM ezpay_card_logs WHERE status = 'PENDING'"
        ).use { ps ->
            ps.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        val type = CardType.fromString(rs.getString("card_type")) ?: continue
                        add(CardWaiting(
                            rs.getLong("id"), UUID.fromString(rs.getString("uuid")), rs.getString("player_name"), type,
                            rs.getInt("card_price"), rs.getString("seri"), rs.getString("pin"),
                            rs.getString("request_id") ?: "",
                            rs.getTimestamp("created_at")?.time ?: System.currentTimeMillis()
                        ))
                    }
                }
            }
        }
    }

    fun statsSince(period: String): Pair<Int, Long> {
        val days = when (period) { "1 ngày" -> 1; "7 ngày" -> 7; "30 ngày" -> 30; else -> null }
        val condition = days?.let { db.dateSince("created_at", it) } ?: "1=1"
        return db.query(
            "SELECT COUNT(*), COALESCE(SUM(CASE WHEN status = 'WRONG_PRICE' THEN real_price ELSE card_price END), 0) " +
                "FROM ezpay_card_logs WHERE status IN ('SUCCESS', 'WRONG_PRICE') AND $condition"
        ) { getInt(1) to getLong(2) } ?: (0 to 0L)
    }

    private fun rowOf(rs: ResultSet) = CardLogRow(
        rs.getLong("id"), UUID.fromString(rs.getString("uuid")), rs.getString("player_name"),
        rs.getString("card_type"), rs.getInt("card_price"), rs.getInt("real_price"),
        rs.getString("seri"), rs.getString("pin"), rs.getString("request_id"),
        rs.getString("status"), rs.getString("error_msg"), rs.getInt("point_given"),
        rs.getTimestamp("created_at"), rs.getString("source") ?: "MINECRAFT",
        rs.getString("payer_discord_id"), rs.getString("payer_name"),
        rs.getString("external_request_id"), rs.getString("discord_message_id"),
        rs.getString("payer_uuid")?.let(UUID::fromString)
    )
}
