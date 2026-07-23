package net.ezpay.database

import java.sql.SQLException
import java.util.UUID

class MilestoneDAO(private val db: DatabaseManager) {

    fun hasClaimed(uuid: UUID, milestone: String): Boolean = db.getConnection().use { conn ->
        conn.prepareStatement(
            "SELECT 1 FROM ezpay_milestones WHERE uuid = ? AND milestone = ?"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.setString(2, milestone)
            ps.executeQuery().use { rs -> rs.next() }
        }
    }

    /** Trả về false nếu đã claim rồi (PRIMARY KEY uuid+milestone chống nhận lại). */
    fun markClaimed(uuid: UUID, milestone: String): Boolean = db.getConnection().use { conn ->
        try {
            conn.prepareStatement(
                "INSERT INTO ezpay_milestones (uuid, milestone) VALUES (?, ?)"
            ).use { ps ->
                ps.setString(1, uuid.toString())
                ps.setString(2, milestone)
                ps.executeUpdate() > 0
            }
        } catch (e: SQLException) {
            false
        }
    }

    /** Reset mốc đợt của player (chỉ xóa mốc có prefix đợt, giữ mốc tổng). */
    fun resetSeasonal(uuid: UUID, seasonPrefix: String): Int = db.getConnection().use { conn ->
        conn.prepareStatement(
            "DELETE FROM ezpay_milestones WHERE uuid = ? AND milestone LIKE ?"
        ).use { ps ->
            ps.setString(1, uuid.toString())
            ps.setString(2, "$seasonPrefix%")
            ps.executeUpdate()
        }
    }
}
