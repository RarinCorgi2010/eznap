package net.ezpay.database

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.sql.Connection
import java.util.UUID

data class TopEntry(val name: String, val amount: Long)
data class StoredPlayer(val uuid: UUID, val name: String)

data class PlayerTotals(
    val totalCard: Long,
    val totalBank: Long,
    val totalPoint: Long
) {
    val total: Long get() = totalCard + totalBank
}

class PlayerDataDAO(private val db: DatabaseManager) {

    /**
     * PHẢI gọi trên main/global thread.
     * Chỉ trả về người đã từng vào server (chống nạp nhầm UUID khi gõ sai tên / chưa join).
     */
    fun resolveByName(name: String): StoredPlayer? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        onlineByName(trimmed)?.let { return StoredPlayer(it.uniqueId, it.name) }
        runCatching {
            val m = Bukkit::class.java.getMethod("getOfflinePlayerIfCached", String::class.java)
            (m.invoke(null, trimmed) as? org.bukkit.OfflinePlayer)?.takeIf { knownPlayer(it) }?.let {
                return StoredPlayer(it.uniqueId, it.name ?: trimmed)
            }
        }
        @Suppress("DEPRECATION")
        val offline = Bukkit.getOfflinePlayer(trimmed)
        if (knownPlayer(offline)) {
            return StoredPlayer(offline.uniqueId, offline.name ?: trimmed)
        }
        // DB chỉ dùng khi UUID đó thực sự đã vào server (bỏ qua bản ghi sai từ trước)
        findByName(trimmed)?.let { stored ->
            if (knownPlayer(Bukkit.getOfflinePlayer(stored.uuid))) {
                return stored
            }
        }
        return null
    }

    private fun knownPlayer(p: org.bukkit.OfflinePlayer): Boolean =
        p.isOnline || p.hasPlayedBefore() || Bukkit.getPlayer(p.uniqueId) != null

    fun findByName(name: String): StoredPlayer? = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT uuid, player_name FROM ezpay_players WHERE LOWER(player_name) = LOWER(?) LIMIT 1"
        ).use { ps ->
            ps.setString(1, name)
            ps.executeQuery().use { rs ->
                if (rs.next()) StoredPlayer(UUID.fromString(rs.getString(1)), rs.getString(2)) else null
            }
        }
    }

    companion object {
        fun onlineByName(name: String): Player? {
            val n = name.trim()
            return Bukkit.getPlayerExact(n)
                ?: Bukkit.getPlayer(n)
                ?: Bukkit.getOnlinePlayers().firstOrNull { it.name.equals(n, ignoreCase = true) }
        }
    }

    /**
     * Cộng số tiền nạp lịch sử vào tổng bank để player xuất hiện ở top tổng.
     * Không ghi donate_history vì khoản này xảy ra trước khi plugin theo dõi,
     * tránh làm sai top ngày/tuần/tháng hiện tại.
     */
    fun addHistoricalDonate(uuid: UUID, name: String, amount: Long) = db.getConnection().use { conn ->
        val sql = if (db.isMysql) {
            "INSERT INTO ezpay_players (uuid, player_name, total_card, total_bank, total_point, last_donate) " +
                "VALUES (?, ?, 0, ?, 0, CURRENT_TIMESTAMP) " +
                "ON DUPLICATE KEY UPDATE player_name = VALUES(player_name), " +
                "total_bank = total_bank + VALUES(total_bank)"
        } else {
            "MERGE INTO ezpay_players (uuid, player_name, total_card, total_bank, total_point, last_donate) " +
                "KEY (uuid) VALUES (?, ?, " +
                "COALESCE((SELECT total_card FROM ezpay_players WHERE uuid = ?), 0), " +
                "COALESCE((SELECT total_bank FROM ezpay_players WHERE uuid = ?), 0) + ?, " +
                "COALESCE((SELECT total_point FROM ezpay_players WHERE uuid = ?), 0), CURRENT_TIMESTAMP)"
        }
        conn.prepareStatement(sql).use { ps ->
            if (db.isMysql) {
                ps.setString(1, uuid.toString())
                ps.setString(2, name)
                ps.setLong(3, amount)
            } else {
                ps.setString(1, uuid.toString())
                ps.setString(2, name)
                ps.setString(3, uuid.toString())
                ps.setString(4, uuid.toString()); ps.setLong(5, amount)
                ps.setString(6, uuid.toString())
            }
            ps.executeUpdate()
        }
    }

    /**
     * Cộng dồn tổng nạp trong transaction đang mở + ghi lịch sử theo thời gian
     * (bảng ezpay_donate_history phục vụ top ngày/tuần/tháng).
     */
    fun addTotal(conn: Connection, uuid: UUID, name: String, cardAmount: Long, bankAmount: Long, point: Long) {
        val merged = if (db.isMysql) {
            "INSERT INTO ezpay_players (uuid, player_name, total_card, total_bank, total_point, last_donate) " +
                "VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP) " +
                "ON DUPLICATE KEY UPDATE player_name = VALUES(player_name), " +
                "total_card = total_card + VALUES(total_card), total_bank = total_bank + VALUES(total_bank), " +
                "total_point = total_point + VALUES(total_point), last_donate = CURRENT_TIMESTAMP"
        } else {
            "MERGE INTO ezpay_players (uuid, player_name, total_card, total_bank, total_point, last_donate) " +
                "KEY (uuid) VALUES (?, ?, " +
                "COALESCE((SELECT total_card FROM ezpay_players WHERE uuid = ?), 0) + ?, " +
                "COALESCE((SELECT total_bank FROM ezpay_players WHERE uuid = ?), 0) + ?, " +
                "COALESCE((SELECT total_point FROM ezpay_players WHERE uuid = ?), 0) + ?, CURRENT_TIMESTAMP)"
        }
        conn.prepareStatement(merged).use { ps ->
            if (db.isMysql) {
                ps.setString(1, uuid.toString())
                ps.setString(2, name)
                ps.setLong(3, cardAmount)
                ps.setLong(4, bankAmount)
                ps.setLong(5, point)
            } else {
                ps.setString(1, uuid.toString())
                ps.setString(2, name)
                ps.setString(3, uuid.toString()); ps.setLong(4, cardAmount)
                ps.setString(5, uuid.toString()); ps.setLong(6, bankAmount)
                ps.setString(7, uuid.toString()); ps.setLong(8, point)
            }
            ps.executeUpdate()
        }
        conn.prepareStatement("INSERT INTO ezpay_donate_history (uuid, amount) VALUES (?, ?)").use { ps ->
            ps.setString(1, uuid.toString())
            ps.setLong(2, cardAmount + bankAmount)
            ps.executeUpdate()
        }
    }

    fun getTotals(uuid: UUID): PlayerTotals = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT total_card, total_bank, total_point FROM ezpay_players WHERE uuid = ?"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.executeQuery().use { rs ->
                if (rs.next()) PlayerTotals(rs.getLong(1), rs.getLong(2), rs.getLong(3))
                else PlayerTotals(0, 0, 0)
            }
        }
    }

    /**
     * Gán tuyệt đối tổng tiền đã nạp (top tổng = total_card + total_bank).
     * Đặt toàn bộ vào total_bank, total_card = 0; giữ total_point.
     * Không ghi donate_history (không ảnh hưởng top ngày/tuần/tháng).
     */
    fun setTotalDonate(uuid: UUID, name: String, amount: Long): PlayerTotals = db.getConnection().use { conn ->
        val sql = if (db.isMysql) {
            "INSERT INTO ezpay_players (uuid, player_name, total_card, total_bank, total_point, last_donate) " +
                "VALUES (?, ?, 0, ?, 0, CURRENT_TIMESTAMP) " +
                "ON DUPLICATE KEY UPDATE player_name = VALUES(player_name), " +
                "total_card = 0, total_bank = VALUES(total_bank), last_donate = CURRENT_TIMESTAMP"
        } else {
            "MERGE INTO ezpay_players (uuid, player_name, total_card, total_bank, total_point, last_donate) " +
                "KEY (uuid) VALUES (?, ?, 0, ?, " +
                "COALESCE((SELECT total_point FROM ezpay_players WHERE uuid = ?), 0), CURRENT_TIMESTAMP)"
        }
        conn.prepareStatement(sql).use { ps ->
            if (db.isMysql) {
                ps.setString(1, uuid.toString())
                ps.setString(2, name)
                ps.setLong(3, amount)
            } else {
                ps.setString(1, uuid.toString())
                ps.setString(2, name)
                ps.setLong(3, amount)
                ps.setString(4, uuid.toString())
            }
            ps.executeUpdate()
        }
        val totalPoint = conn.prepareStatement("SELECT total_point FROM ezpay_players WHERE uuid = ?").use { ps ->
            ps.setString(1, uuid.toString())
            ps.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
        PlayerTotals(0, amount, totalPoint)
    }

    /** period: "day" | "week" | "month" | "total" */
    fun getTopDonators(period: String, limit: Int): List<TopEntry> = db.getConnection().use { conn ->
        if (period == "total") {
            conn.prepareStatement(
                "SELECT player_name, (total_card + total_bank) AS total FROM ezpay_players " +
                    "WHERE (total_card + total_bank) > 0 ORDER BY total DESC LIMIT ?"
            ).use { ps ->
                ps.setInt(1, limit)
                ps.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(TopEntry(rs.getString(1), rs.getLong(2))) }
                }
            }
        } else {
            val days = when (period) {
                "day" -> 1
                "week" -> 7
                else -> 30
            }
            val condition =
                if (db.isMysql) "h.donated_at >= DATE_SUB(NOW(), INTERVAL $days DAY)"
                else "h.donated_at >= DATEADD('DAY', -$days, CURRENT_TIMESTAMP)"
            conn.prepareStatement(
                "SELECT p.player_name, SUM(h.amount) AS total FROM ezpay_donate_history h " +
                    "JOIN ezpay_players p ON p.uuid = h.uuid WHERE $condition " +
                    "GROUP BY h.uuid, p.player_name ORDER BY total DESC LIMIT ?"
            ).use { ps ->
                ps.setInt(1, limit)
                ps.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(TopEntry(rs.getString(1), rs.getLong(2))) }
                }
            }
        }
    }

    /** Hạng của player trong top tổng (1-based, 0 = chưa nạp). */
    fun getRank(uuid: UUID): Int = db.getConnection().use { conn ->
        val exists = conn.prepareStatement("SELECT 1 FROM ezpay_players WHERE uuid = ?").use { check ->
            check.setString(1, uuid.toString())
            check.executeQuery().use { it.next() }
        }
        if (!exists) {
            0
        } else {
            conn.prepareStatement(
                "SELECT COUNT(*) + 1 FROM ezpay_players WHERE (total_card + total_bank) > " +
                    "(SELECT COALESCE(total_card + total_bank, 0) FROM ezpay_players WHERE uuid = ?)"
            ).use { ps ->
                ps.setString(1, uuid.toString())
                ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
        }
    }
}
