package net.ezpay.database

import net.ezpay.card.CardType
import net.ezpay.card.CardWaiting
import java.sql.Connection
import java.sql.Statement
import java.sql.Timestamp
import java.util.UUID

data class CardLogRow(
    val id: Long,
    val uuid: UUID,
    val playerName: String,
    val cardType: String,
    val cardPrice: Int,
    val realPrice: Int,
    val seri: String,
    val pin: String,
    val requestId: String?,
    val status: String,
    val errorMsg: String?,
    val pointGiven: Int,
    val createdAt: Timestamp?,
    val source: String,
    val payerDiscordId: String?,
    val payerName: String?,
    val externalRequestId: String?,
    val discordMessageId: String?,
    val payerUuid: UUID?
)

class CardLogDAO(private val db: DatabaseManager) {

    fun claimForCredit(logId: Long): Boolean = db.getConnection().use { conn ->
        conn.prepareStatement(
            "UPDATE ezpay_card_logs SET status = 'CREDITING', updated_at = CURRENT_TIMESTAMP " +
                "WHERE id = ? AND status = 'PENDING'"
        ).use { ps ->
            ps.setLong(1, logId)
            ps.executeUpdate() == 1
        }
    }

    fun releaseCreditClaim(logId: Long) {
        db.getConnection().use { conn ->
            conn.prepareStatement(
                "UPDATE ezpay_card_logs SET status = 'PENDING', updated_at = CURRENT_TIMESTAMP " +
                    "WHERE id = ? AND status = 'CREDITING'"
            ).use { ps ->
                ps.setLong(1, logId)
                ps.executeUpdate()
            }
        }
    }

    /** Ghi log PENDING TRƯỚC khi gọi API gạch thẻ. Trả về logId. */
    fun insertPending(
        uuid: UUID, playerName: String, server: String,
        type: CardType, price: Int, seri: String, pin: String, requestId: String,
        source: String = "MINECRAFT", payerDiscordId: String? = null,
        payerName: String? = null, externalRequestId: String? = null,
        discordMessageId: String? = null, payerUuid: UUID? = null
    ): Long = db.getConnection().use { conn ->
        conn.prepareStatement(
            "INSERT INTO ezpay_card_logs (uuid, player_name, server, card_type, card_price, seri, pin, request_id, status, " +
                "source, payer_discord_id, payer_name, external_request_id, discord_message_id, payer_uuid) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?)",
            Statement.RETURN_GENERATED_KEYS
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.setString(2, playerName)
            ps.setString(3, server)
            ps.setString(4, type.name)
            ps.setInt(5, price)
            ps.setString(6, seri)
            ps.setString(7, pin)
            ps.setString(8, requestId)
            ps.setString(9, source)
            ps.setString(10, payerDiscordId)
            ps.setString(11, payerName)
            ps.setString(12, externalRequestId)
            ps.setString(13, discordMessageId)
            ps.setString(14, payerUuid?.toString())
            ps.executeUpdate()
            ps.generatedKeys.use { rs ->
                if (rs.next()) rs.getLong(1) else error("Không lấy được generated key")
            }
        }
    }

    fun findById(id: Long): CardLogRow? = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT * FROM ezpay_card_logs WHERE id = ?").use { ps ->
            ps.setLong(1, id)
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun findByExternalRequestId(requestId: String): CardLogRow? = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT * FROM ezpay_card_logs WHERE external_request_id = ?").use { ps ->
            ps.setString(1, requestId)
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun historyByDiscord(discordId: String, offset: Int, limit: Int): List<CardLogRow> =
        db.getConnection().use { conn ->
            conn.prepareStatement(
                "SELECT * FROM ezpay_card_logs WHERE payer_discord_id = ? ORDER BY id DESC LIMIT ? OFFSET ?"
            ).use { ps ->
                ps.setString(1, discordId)
                ps.setInt(2, limit)
                ps.setInt(3, offset)
                ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rowOf(rs)) } }
            }
        }

    fun updateDiscordMessage(id: Long, discordMessageId: String) {
        db.getConnection().use { conn ->
            conn.prepareStatement("UPDATE ezpay_card_logs SET discord_message_id = ? WHERE id = ?").use { ps ->
                ps.setString(1, discordMessageId)
                ps.setLong(2, id)
                ps.executeUpdate()
            }
        }
    }

    /** Update kết quả trong transaction đang mở (dùng chung connection với PlayerDataDAO). */
    fun updateResult(
        conn: Connection, logId: Long, status: String,
        realPrice: Int, pointGiven: Int, errorMsg: String?
    ) {
        conn.prepareStatement(
            "UPDATE ezpay_card_logs SET status = ?, real_price = ?, point_given = ?, error_msg = ?, " +
                "updated_at = CURRENT_TIMESTAMP WHERE id = ?"
        ).use { ps ->
            ps.setString(1, status)
            ps.setInt(2, realPrice)
            ps.setInt(3, pointGiven)
            ps.setString(4, errorMsg)
            ps.setLong(5, logId)
            ps.executeUpdate()
        }
    }

    fun updateResultStandalone(logId: Long, status: String, realPrice: Int, pointGiven: Int, errorMsg: String?) {
        db.getConnection().use { conn -> updateResult(conn, logId, status, realPrice, pointGiven, errorMsg) }
    }

    fun countPending(uuid: UUID): Int = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT COUNT(*) FROM ezpay_card_logs WHERE uuid = ? AND status = 'PENDING'").use { ps ->
            ps.setString(1, uuid.toString())
            ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
    }

    fun finalizeCredit(
        conn: Connection, logId: Long, status: String,
        realPrice: Int, pointGiven: Int
    ): Boolean = conn.prepareStatement(
        "UPDATE ezpay_card_logs SET status = ?, real_price = ?, point_given = ?, error_msg = NULL, " +
            "updated_at = CURRENT_TIMESTAMP WHERE id = ? AND status = 'CREDITING'"
    ).use { ps ->
        ps.setString(1, status)
        ps.setInt(2, realPrice)
        ps.setInt(3, pointGiven)
        ps.setLong(4, logId)
        ps.executeUpdate() == 1
    }

    fun countPendingByPayer(uuid: UUID): Int = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT COUNT(*) FROM ezpay_card_logs WHERE payer_uuid = ? AND status = 'PENDING'"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
    }

    /** Load toàn bộ thẻ PENDING — dùng khi restart để đối soát tiếp. */
    fun getPendingAll(): List<CardWaiting> = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT id, uuid, player_name, card_type, card_price, seri, pin, request_id, created_at " +
                "FROM ezpay_card_logs WHERE status = 'PENDING'"
        ).use { ps ->
            ps.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        val type = CardType.fromString(rs.getString("card_type")) ?: continue
                        add(
                            CardWaiting(
                                logId = rs.getLong("id"),
                                uuid = UUID.fromString(rs.getString("uuid")),
                                playerName = rs.getString("player_name"),
                                type = type,
                                price = rs.getInt("card_price"),
                                seri = rs.getString("seri"),
                                pin = rs.getString("pin"),
                                requestId = rs.getString("request_id") ?: "",
                                createdAtMillis = rs.getTimestamp("created_at")?.time ?: System.currentTimeMillis()
                            )
                        )
                    }
                }
            }
        }
    }

    fun findByRequestId(requestId: String): CardLogRow? = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT * FROM ezpay_card_logs WHERE request_id = ?").use { ps ->
            ps.setString(1, requestId)
            ps.executeQuery().use { rs -> if (rs.next()) rowOf(rs) else null }
        }
    }

    fun history(uuid: UUID, offset: Int, limit: Int): List<CardLogRow> = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT * FROM ezpay_card_logs WHERE uuid = ? ORDER BY id DESC LIMIT ? OFFSET ?"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.setInt(2, limit)
            ps.setInt(3, offset)
            ps.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rowOf(rs)) }
            }
        }
    }

    fun countToday(): Pair<Int, Long> = statsSince("1 ngày")

    /** (số giao dịch SUCCESS, tổng tiền) từ đầu hôm nay / 7 ngày / 30 ngày. */
    fun statsSince(period: String): Pair<Int, Long> {
        val condition = when (period) {
            "1 ngày" -> dateCondition(1)
            "7 ngày" -> dateCondition(7)
            "30 ngày" -> dateCondition(30)
            else -> "1=1"
        }
        return db.getConnection().use { conn ->
            conn.prepareStatement(
                "SELECT COUNT(*), COALESCE(SUM(card_price), 0) FROM ezpay_card_logs " +
                    "WHERE status = 'SUCCESS' AND $condition"
            ).use { ps ->
                ps.executeQuery().use { rs ->
                    if (rs.next()) rs.getInt(1) to rs.getLong(2) else 0 to 0L
                }
            }
        }
    }

    fun countPendingAll(): Int = db.getConnection().use { conn ->
        conn.prepareStatement("SELECT COUNT(*) FROM ezpay_card_logs WHERE status = 'PENDING'").use { ps ->
            ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
    }

    private fun dateCondition(days: Int): String =
        if (db.isMysql) "created_at >= DATE_SUB(NOW(), INTERVAL $days DAY)"
        else "created_at >= DATEADD('DAY', -$days, CURRENT_TIMESTAMP)"

    private fun rowOf(rs: java.sql.ResultSet) = CardLogRow(
        id = rs.getLong("id"),
        uuid = UUID.fromString(rs.getString("uuid")),
        playerName = rs.getString("player_name"),
        cardType = rs.getString("card_type"),
        cardPrice = rs.getInt("card_price"),
        realPrice = rs.getInt("real_price"),
        seri = rs.getString("seri"),
        pin = rs.getString("pin"),
        requestId = rs.getString("request_id"),
        status = rs.getString("status"),
        errorMsg = rs.getString("error_msg"),
        pointGiven = rs.getInt("point_given"),
        createdAt = rs.getTimestamp("created_at"),
        source = rs.getString("source") ?: "MINECRAFT",
        payerDiscordId = rs.getString("payer_discord_id"),
        payerName = rs.getString("payer_name"),
        externalRequestId = rs.getString("external_request_id"),
        discordMessageId = rs.getString("discord_message_id"),
        payerUuid = rs.getString("payer_uuid")?.let(UUID::fromString)
    )
}
