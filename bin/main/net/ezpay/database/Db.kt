package net.ezpay.database

import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement

/** Short JDBC helpers — cắt boilerplate prepare/execute/close. */
internal inline fun <T> DatabaseManager.withConn(block: (Connection) -> T): T =
    getConnection().use(block)

internal inline fun <T> DatabaseManager.query(
    sql: String,
    crossinline bind: PreparedStatement.() -> Unit = {},
    crossinline map: ResultSet.() -> T
): T? = withConn { conn ->
    conn.prepareStatement(sql).use { ps ->
        ps.bind()
        ps.executeQuery().use { rs -> if (rs.next()) rs.map() else null }
    }
}

internal inline fun <T> DatabaseManager.queryList(
    sql: String,
    crossinline bind: PreparedStatement.() -> Unit = {},
    crossinline map: ResultSet.() -> T
): List<T> = withConn { conn ->
    conn.prepareStatement(sql).use { ps ->
        ps.bind()
        ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.map()) } }
    }
}

internal inline fun DatabaseManager.exec(
    sql: String,
    crossinline bind: PreparedStatement.() -> Unit = {}
): Int = withConn { conn ->
    conn.prepareStatement(sql).use { ps -> ps.bind(); ps.executeUpdate() }
}

internal inline fun DatabaseManager.insertId(
    sql: String,
    crossinline bind: PreparedStatement.() -> Unit
): Long = withConn { conn ->
    conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { ps ->
        ps.bind()
        ps.executeUpdate()
        ps.generatedKeys.use { rs -> if (rs.next()) rs.getLong(1) else error("Không lấy được generated key") }
    }
}

internal fun DatabaseManager.dateSince(column: String, days: Int): String =
    if (isMysql) "$column >= DATE_SUB(NOW(), INTERVAL $days DAY)"
    else "$column >= DATEADD('DAY', -$days, CURRENT_TIMESTAMP)"
