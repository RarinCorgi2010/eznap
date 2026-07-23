package net.ezpay

import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertTrue

class DiscordMigrationTest {
    @Test
    fun `h2 migration them metadata cho bot discord`() {
        DriverManager.getConnection("jdbc:h2:mem:discord_migration;MODE=MySQL;DB_CLOSE_DELAY=-1").use { conn ->
            listOf("0001_init.sql", "0002_discord_integration.sql", "0003_payer_uuid.sql").forEach { file ->
                val sql = checkNotNull(javaClass.getResourceAsStream("/db/migrations/h2/$file"))
                    .reader(Charsets.UTF_8).readText()
                sql.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { statement ->
                    conn.createStatement().use { it.execute(statement) }
                }
            }

            conn.createStatement().use { st ->
                st.executeQuery(
                    "SELECT source, payer_discord_id, external_request_id, received_amount, payer_uuid FROM ezpay_bank_logs"
                ).close()
                st.executeQuery(
                    "SELECT source, payer_discord_id, external_request_id, payer_uuid FROM ezpay_card_logs"
                ).close()
            }
            val indexes = conn.metaData.getIndexInfo(null, null, "EZPAY_BANK_LOGS", false, false).use { rs ->
                buildSet { while (rs.next()) rs.getString("INDEX_NAME")?.let(::add) }
            }
            assertTrue(indexes.any { it.equals("UQ_BANK_EXTERNAL_REQUEST", true) })
        }
    }
}
