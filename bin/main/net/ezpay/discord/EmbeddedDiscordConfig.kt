package net.ezpay.discord

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

class EmbeddedDiscordConfig(private val plugin: JavaPlugin) {
    var enabled = false; private set
    var token = ""; private set
    var guildId = ""; private set
    var notificationChannelId = ""; private set
    var debug = false; private set

    fun load() {
        val file = File(plugin.dataFolder, "discord.yml")
        if (!file.exists()) plugin.saveResource("discord.yml", false)
        var config = YamlConfiguration.loadConfiguration(file)
        val legacy = config.contains("bot-integration") && !config.contains("bot")
        if (legacy) {
            val backup = File(plugin.dataFolder, "discord.yml.legacy.bak")
            file.copyTo(backup, overwrite = true)
            plugin.getResource("discord.yml")!!.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            config = YamlConfiguration.loadConfiguration(file)
            plugin.logger.info("Đã chuyển discord.yml cũ sang cấu hình bot token (backup: ${backup.name}).")
        }
        plugin.getResource("discord.yml")?.use { input ->
            val defaults = YamlConfiguration.loadConfiguration(input.reader(Charsets.UTF_8))
            config.setDefaults(defaults)
            config.options().copyDefaults(true)
            config.save(file)
        }
        enabled = config.getBoolean("enabled", false)
        token = resolve(config.getString("bot.token", "") ?: "")
        guildId = config.getString("bot.guild-id", "")?.trim().orEmpty()
        notificationChannelId = config.getString("notifications.channel-id", "")?.trim().orEmpty()
        debug = config.getBoolean("debug", false)
    }

    fun validationError(): String? = when {
        !enabled -> null
        token.isBlank() -> "Thiếu bot.token hoặc biến môi trường EZPAY_DISCORD_TOKEN"
        token.startsWith("\${") -> "bot.token đang dùng biến môi trường nhưng biến chưa tồn tại; dùng EZPAY_DISCORD_TOKEN hoặc đặt token trực tiếp trong dấu nháy"
        guildId.isNotBlank() && !guildId.matches(Regex("[0-9]{15,24}")) -> "bot.guild-id không hợp lệ"
        else -> null
    }

    private fun resolve(value: String): String {
        val trimmed = value.trim()
        val match = Regex("""^\$\{([A-Za-z_][A-Za-z0-9_]*)}$""").matchEntire(trimmed)
        return if (match != null) {
            System.getenv(match.groupValues[1]).orEmpty().trim().ifBlank { trimmed }
        } else trimmed
    }
}
