package net.ezpay.discord

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

class EmbeddedDiscordConfig(private val plugin: JavaPlugin) {
    var enabled = false; private set
    var token = ""; private set
    var guildId = ""; private set
    var notificationsEnabled = false; private set
    var notificationChannelId = ""; private set
    var commandBank = true; private set
    var commandCard = true; private set
    var commandGift = true; private set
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
        token = normalizeToken(resolveSecret(config.getString("bot.token", "") ?: "", "EZPAY_DISCORD_TOKEN"))
        guildId = config.getString("bot.guild-id", "")?.trim().orEmpty()
            .takeIf { it.isNotBlank() && !isPlaceholder(it) }.orEmpty()
        notificationsEnabled = config.getBoolean("notifications.enabled", true)
        notificationChannelId = config.getString("notifications.channel-id", "")?.trim().orEmpty()
            .takeIf { it.isNotBlank() && !isPlaceholder(it) }.orEmpty()
        commandBank = config.getBoolean("commands.bank", true)
        commandCard = config.getBoolean("commands.card", true)
        commandGift = config.getBoolean("commands.gift", true)
        debug = config.getBoolean("debug", false)
    }

    fun validationError(): String? = when {
        !enabled -> null
        token.isBlank() || isPlaceholder(token) ->
            "Thiếu bot.token hợp lệ — đặt token thật hoặc biến môi trường EZPAY_DISCORD_TOKEN"
        token.startsWith("\${") ->
            "bot.token đang dùng biến môi trường nhưng biến chưa tồn tại"
        guildId.isNotBlank() && !guildId.matches(SNOWFLAKE) ->
            "bot.guild-id không hợp lệ (cần ID số 15–24 chữ số, bật Developer Mode → Copy Server ID)"
        notificationsEnabled && notificationChannelId.isNotBlank() && !notificationChannelId.matches(SNOWFLAKE) ->
            "notifications.channel-id không hợp lệ"
        !commandBank && !commandCard && !commandGift ->
            "Cần bật ít nhất một lệnh trong commands (bank/card/gift)"
        else -> null
    }

    private fun resolveSecret(value: String, envName: String): String {
        val trimmed = value.trim().removeSurrounding("'").removeSurrounding("\"")
        if (trimmed.startsWith("\${") && trimmed.endsWith("}")) {
            val key = trimmed.substring(2, trimmed.length - 1)
            return System.getenv(key)?.takeIf { it.isNotBlank() }
                ?: System.getProperty(key)?.takeIf { it.isNotBlank() }
                ?: ""
        }
        if (isPlaceholder(trimmed)) {
            return System.getenv(envName)?.takeIf { it.isNotBlank() }
                ?: System.getProperty(envName)?.takeIf { it.isNotBlank() }
                ?: trimmed
        }
        return System.getenv(envName)?.takeIf { it.isNotBlank() } ?: trimmed
    }

    private fun normalizeToken(raw: String): String =
        raw.trim().removePrefix("Bot ").trim()

    private fun isPlaceholder(value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return true
        if (v.startsWith("\${") && v.endsWith("}")) return true
        val upper = v.uppercase()
        return upper.startsWith("YOUR_") ||
            upper.startsWith("TOKEN_") ||
            upper.startsWith("ID_") ||
            upper == "CHANGE_ME" ||
            upper == "PASTE_TOKEN_HERE"
    }

    companion object {
        private val SNOWFLAKE = Regex("[0-9]{15,24}")
    }
}
