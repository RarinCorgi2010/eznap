package net.ezpay.config

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

/**
 * Đọc providers/<name>.yml — API key không bao giờ hardcode trong code.
 */
class ProviderConfig(private val plugin: JavaPlugin, val name: String) {

    private var config: YamlConfiguration = YamlConfiguration()

    fun load() {
        val file = File(plugin.dataFolder, "providers/$name.yml")
        if (!file.exists()) plugin.saveResource("providers/$name.yml", false)
        config = YamlConfiguration.loadConfiguration(file)
    }

    fun string(key: String, def: String = ""): String = config.getString(key, def) ?: def
    fun int(key: String, def: Int = 0): Int = config.getInt(key, def)
    fun boolean(key: String, def: Boolean = false): Boolean = config.getBoolean(key, def)
}
