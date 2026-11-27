package net.ezpay.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import net.ezpay.config.MainConfig
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.sql.Connection

/**
 * Khởi tạo HikariCP (H2 hoặc MySQL) và chạy migration theo version.
 */
class DatabaseManager(private val plugin: JavaPlugin, private val config: MainConfig) {

    private lateinit var dataSource: HikariDataSource
    val isMysql: Boolean get() = config.dbEngine == "mysql"

    fun init() {
        val hikari = HikariConfig().apply {
            poolName = "EzPay-Pool"
            if (isMysql) {
                val ssl = if (config.mysqlUseSsl) "useSSL=true&requireSSL=true" else "useSSL=false&allowPublicKeyRetrieval=true"
                jdbcUrl = "jdbc:mysql://${config.mysqlHost}:${config.mysqlPort}/${config.mysqlDatabase}" +
                    "?$ssl&useUnicode=true&characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci" +
                    "&serverTimezone=UTC&tcpKeepAlive=true"
                username = config.mysqlUser
                password = config.mysqlPassword
                maximumPoolSize = config.mysqlPoolSize
            } else {
                // sqlite trong config = file local (H2 MODE=MySQL, khong can cai them)
                val dbFile = File(plugin.dataFolder, config.h2File).absolutePath
                jdbcUrl = "jdbc:h2:$dbFile;MODE=MySQL;AUTO_SERVER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            }
            connectionTimeout = 10_000
            validationTimeout = 5_000
            idleTimeout = 600_000
            maxLifetime = 1_800_000
            leakDetectionThreshold = 30_000
        }
        dataSource = HikariDataSource(hikari)
        migrate()
        plugin.logger.info("Database (${config.dbEngine}) đã sẵn sàng.")
    }

    fun getConnection(): Connection = dataSource.connection

    fun close() {
        if (::dataSource.isInitialized && !dataSource.isClosed) dataSource.close()
    }

    private fun migrate() {
        // Thêm migration mới: bổ sung "000N_ten.sql" vào cuối danh sách (đủ cả h2 lẫn mysql)
        val migrations = listOf(
            "0001_init.sql",
            "0002_discord_integration.sql",
            "0003_payer_uuid.sql",
            "0004_security_indexes.sql",
            "0005_unique_transaction_keys.sql",
            "0006_unicode_player_names.sql",
            "0007_bank_order_details.sql"
        )
        getConnection().use { conn ->
            conn.createStatement().use { st ->
                st.executeUpdate(
                    "CREATE TABLE IF NOT EXISTS ezpay_schema_version (" +
                        "version INT NOT NULL PRIMARY KEY, applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)"
                )
            }
            val current = conn.createStatement().use { st ->
                st.executeQuery("SELECT MAX(version) FROM ezpay_schema_version").use { rs ->
                    if (rs.next()) rs.getInt(1) else 0
                }
            }
            val folder = if (isMysql) "mysql" else "h2"
            migrations.forEachIndexed { index, fileName ->
                val version = index + 1
                if (version <= current) return@forEachIndexed
                val path = "db/migrations/$folder/$fileName"
                val stream = plugin.getResource(path)
                    ?: throw IllegalStateException("Thiếu file migration $path trong jar")
                val sql = stream.reader(Charsets.UTF_8).readText()
                plugin.logger.info("Chạy migration $path ...")
                conn.autoCommit = false
                try {
                    sql.split(";").map { it.trim() }.filter { it.isNotEmpty() }.forEach { stmt ->
                        conn.createStatement().use { it.executeUpdate(stmt) }
                    }
                    conn.prepareStatement("INSERT INTO ezpay_schema_version (version) VALUES (?)").use {
                        it.setInt(1, version)
                        it.executeUpdate()
                    }
                    conn.commit()
                } catch (e: Exception) {
                    conn.rollback()
                    throw IllegalStateException("Migration $path thất bại: ${e.message}", e)
                } finally {
                    conn.autoCommit = true
                }
            }
        }
    }
}
