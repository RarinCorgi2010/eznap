package net.ezpay.config

import net.ezpay.utils.FormatUtils
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

/**
 * messages.yml — mọi text hiển thị đều qua đây, hỗ trợ placeholder {key}.
 */
class Language(private val plugin: JavaPlugin) {

    private var config: YamlConfiguration = YamlConfiguration()
    private var prefix: String = ""

    fun load(prefixRaw: String) {
        val file = File(plugin.dataFolder, "messages.yml")
        if (!file.exists()) plugin.saveResource("messages.yml", false)
        config = YamlConfiguration.loadConfiguration(file)
        // Merge default để key mới không bị thiếu sau khi update plugin
        plugin.getResource("messages.yml")?.let { input ->
            val def = YamlConfiguration.loadConfiguration(input.reader(Charsets.UTF_8))
            val bundledRevision = def.getInt("ui-message-revision", 0)
            val installedRevision = config.getInt("ui-message-revision", 0)
            if (bundledRevision > installedRevision) {
                def.getConfigurationSection("dialog")?.getKeys(true)?.forEach { key ->
                    if (!def.isConfigurationSection("dialog.$key")) {
                        config.set("dialog.$key", def.get("dialog.$key"))
                    }
                }
                config.set("ui-message-revision", bundledRevision)
                plugin.logger.info("Đã nâng cấp nội dung Dialog lên revision $bundledRevision.")
            }
            config.setDefaults(def)
            config.options().copyDefaults(true)
            config.save(file)
        }
        prefix = FormatUtils.parseColor(prefixRaw)
    }

    fun raw(key: String, vararg pairs: Pair<String, Any?>): String {
        var msg = config.getString(key) ?: return key
        pairs.forEach { (k, v) -> msg = msg.replace("{$k}", v?.toString() ?: "") }
        return FormatUtils.parseColor(msg)
    }

    fun msg(key: String, vararg pairs: Pair<String, Any?>): String = prefix + raw(key, *pairs)

    fun list(key: String, vararg pairs: Pair<String, Any?>): List<String> =
        config.getStringList(key).map { line ->
            var s = line
            pairs.forEach { (k, v) -> s = s.replace("{$k}", v?.toString() ?: "") }
            FormatUtils.parseColor(s)
        }

    fun send(to: CommandSender, key: String, vararg pairs: Pair<String, Any?>) {
        to.sendMessage(msg(key, *pairs))
    }

    fun sendList(to: CommandSender, key: String, vararg pairs: Pair<String, Any?>) {
        list(key, *pairs).forEach { to.sendMessage(it) }
    }
}
