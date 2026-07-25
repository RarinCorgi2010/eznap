package net.ezpay.config

import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

/** Đọc providers/<name>.yml — API key không hardcode trong code. */
class ProviderConfig(private val plugin: JavaPlugin, val name: String) {

    private var config: YamlConfiguration = YamlConfiguration()

    fun load() {
        ensureDefaults(plugin)
        val file = File(plugin.dataFolder, "providers/$name.yml")
        if (!file.exists()) {
            val path = "providers/$name.yml"
            if (plugin.getResource(path) != null) plugin.saveResource(path, false)
            else plugin.logger.severe("JAR thiếu $path — rebuild plugin với đủ file providers/")
        }
        config = YamlConfiguration.loadConfiguration(file)
    }

    fun string(key: String, def: String = ""): String = config.getString(key, def) ?: def
    fun int(key: String, def: Int = 0): Int = config.getInt(key, def)
    fun boolean(key: String, def: Boolean = false): Boolean = config.getBoolean(key, def)

    companion object {
        /** Tất cả file mẫu trong jar — ghi ra plugins/EzPay/providers/ khi thiếu. */
        val ALL = listOf("thesieure", "card2k", "gamebank", "sepay", "payos", "web2m")

        fun ensureDefaults(plugin: JavaPlugin) {
            val dir = File(plugin.dataFolder, "providers")
            if (!dir.isDirectory && !dir.mkdirs()) {
                plugin.logger.severe("Không tạo được thư mục ${dir.path}")
                return
            }
            for (name in ALL) {
                val path = "providers/$name.yml"
                val out = File(dir, "$name.yml")
                if (out.exists()) continue
                if (plugin.getResource(path) == null) {
                    plugin.logger.warning("JAR thiếu $path")
                    continue
                }
                plugin.saveResource(path, false)
            }
        }
    }
}
