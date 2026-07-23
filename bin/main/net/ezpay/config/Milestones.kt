package net.ezpay.config

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

data class MilestoneEntry(
    val threshold: Long,
    val commands: List<String>,
    val message: String
)

/**
 * Đọc file mốc nạp (mocnap.yml — mốc đợt, hoặc mocnaptong.yml — mốc tổng).
 */
open class Milestones(
    private val plugin: JavaPlugin,
    private val fileName: String,
    /** Prefix key lưu vào bảng ezpay_milestones để phân biệt đợt/tổng. */
    val keyPrefix: String
) {

    var enabled = false; private set
    var eventName = ""; private set
    var entries: List<MilestoneEntry> = emptyList(); private set

    fun load() {
        val file = File(plugin.dataFolder, fileName)
        if (!file.exists()) plugin.saveResource(fileName, false)
        val c = YamlConfiguration.loadConfiguration(file)
        enabled = c.getBoolean("enabled", false)
        eventName = c.getString("name", "") ?: ""
        entries = c.getConfigurationSection("milestones")
            ?.getKeys(false)
            ?.mapNotNull { key ->
                key.toLongOrNull()?.let { threshold ->
                    MilestoneEntry(
                        threshold,
                        c.getStringList("milestones.$key.commands"),
                        c.getString("milestones.$key.message", "") ?: ""
                    )
                }
            }
            ?.sortedBy { it.threshold }
            ?: emptyList()
    }

    fun milestoneKey(threshold: Long): String = "$keyPrefix$threshold"
}

class MilestonesTotal(plugin: JavaPlugin) : Milestones(plugin, "mocnaptong.yml", "total_")
