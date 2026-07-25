package net.ezpay.gui

import net.ezpay.utils.FormatUtils
import org.bukkit.Material
import org.bukkit.ChatColor
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.java.JavaPlugin
import java.io.File

object UiFont {
    private val smallCaps = mapOf(
        'a' to 'ᴀ', 'b' to 'ʙ', 'c' to 'ᴄ', 'd' to 'ᴅ', 'e' to 'ᴇ', 'f' to 'ꜰ',
        'g' to 'ɢ', 'h' to 'ʜ', 'i' to 'ɪ', 'j' to 'ᴊ', 'k' to 'ᴋ', 'l' to 'ʟ',
        'm' to 'ᴍ', 'n' to 'ɴ', 'o' to 'ᴏ', 'p' to 'ᴘ', 'q' to 'ǫ', 'r' to 'ʀ',
        's' to 'ꜱ', 't' to 'ᴛ', 'u' to 'ᴜ', 'v' to 'ᴠ', 'w' to 'ᴡ', 'x' to 'x',
        'y' to 'ʏ', 'z' to 'ᴢ'
    )

    fun apply(text: String): String = buildString(text.length) {
        var skip = false
        text.forEach { c ->
            when {
                skip -> { append(c); skip = false }
                c == '§' || c == '&' -> { append(c); skip = true }
                else -> append(smallCaps[c.lowercaseChar()] ?: c.lowercaseChar())
            }
        }
    }
}

data class MenuItemDef(
    val key: String,
    val slot: Int,
    val material: Material,
    val name: String,
    val lore: List<String>,
    val action: String,
    val glow: Boolean,
    val customModelData: Int?
) {
    /** Tạo ItemStack với tên/lore đã xử lý placeholder sẵn; áp glow + model-data. */
    fun buildItem(displayName: String, loreLines: List<String>): ItemStack =
        ItemStack(material).also { st ->
            st.itemMeta = st.itemMeta?.also { meta ->
                meta.setDisplayName(displayName)
                meta.lore = loreLines
                if (customModelData != null) meta.setCustomModelData(customModelData)
                if (glow) {
                    meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true)
                    meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ENCHANTS)
                }
            }
        }
}

data class MenuDef(
    val title: String,
    val rows: Int,
    val items: List<MenuItemDef>,
    /** Vật liệu lấp ô trống (null = không lấp). */
    val fillerMaterial: Material?,
    val fillerName: String
) {
    /** Lấp mọi ô trống bằng filler — gọi sau khi đã đặt item chính. */
    fun applyFiller(inv: Inventory) {
        val mat = fillerMaterial ?: return
        val filler = ItemStack(mat).also { st ->
            st.itemMeta = st.itemMeta?.also { it.setDisplayName(fillerName) }
        }
        for (slot in 0 until inv.size) {
            if (inv.getItem(slot) == null) inv.setItem(slot, filler)
        }
    }
}

/**
 * Đọc file YAML trong thư mục menu thành MenuDef. Gọi lại load() khi /ezpay reload.
 */
class MenuConfig(private val plugin: JavaPlugin, private val fileName: String) {

    lateinit var def: MenuDef; private set

    fun load() {
        val file = File(plugin.dataFolder, "menu/$fileName")
        val wasExisting = file.exists()
        if (!file.exists()) plugin.saveResource("menu/$fileName", false)
        var c = YamlConfiguration.loadConfiguration(file)
        val bundledRevision = plugin.getResource("menu/$fileName")?.use { input ->
            YamlConfiguration.loadConfiguration(input.reader(Charsets.UTF_8)).getInt("ui-revision", 0)
        } ?: 0
        val installedRevision = c.getInt("ui-revision", 0)
        if (wasExisting && bundledRevision > installedRevision) {
            val backup = File(file.parentFile, "$fileName.ui$installedRevision.bak")
            file.copyTo(backup, overwrite = true)
            plugin.getResource("menu/$fileName")!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            c = YamlConfiguration.loadConfiguration(file)
            plugin.logger.info("Đã nâng cấp menu/$fileName lên UI revision $bundledRevision (backup: ${backup.name}).")
        }
        plugin.getResource("menu/$fileName")?.let { input ->
            val defaults = YamlConfiguration.loadConfiguration(input.reader(Charsets.UTF_8))
            c.setDefaults(defaults)
            c.options().copyDefaults(true)
            c.save(file)
        }
        val rows = c.getInt("rows", 3).coerceIn(1, 6)
        val items = c.getConfigurationSection("items")?.getKeys(false)?.mapNotNull { key ->
            val base = "items.$key"
            val slot = c.getInt("$base.slot", -1)
            if (slot !in 0 until rows * 9) {
                plugin.logger.warning("menu/$fileName: item '$key' có slot $slot không hợp lệ")
                return@mapNotNull null
            }
            val material = Material.matchMaterial(c.getString("$base.material", "STONE")!!) ?: Material.STONE
            val action = c.getString("$base.action", "") ?: ""
            MenuItemDef(
                key = key,
                slot = slot,
                material = material,
                name = themedName(action, c.getString("$base.name", "") ?: ""),
                lore = c.getStringList("$base.lore").map(::themedLore),
                action = action,
                glow = c.getBoolean("$base.glow", false),
                customModelData = if (c.contains("$base.model-data")) c.getInt("$base.model-data") else null
            )
        } ?: emptyList()

        val fillerMat = c.getString("filler.material")
            ?.let { Material.matchMaterial(it) }
            ?.takeUnless { it == Material.AIR }
        def = MenuDef(
            title = UiFont.apply(FormatUtils.parseColor(c.getString("title", fileName) ?: fileName)),
            rows = rows,
            items = items,
            fillerMaterial = fillerMat,
            fillerName = FormatUtils.parseColor(c.getString("filler.name", " ") ?: " ")
        )
    }

    private fun themedName(action: String, raw: String): String {
        val plain = ChatColor.stripColor(FormatUtils.parseColor(raw)) ?: raw
        val color = when (action) {
            "close" -> "&c"
            "back" -> "&f"
            "" -> "&f"
            else -> "&e&l"
        }
        return UiFont.apply(FormatUtils.parseColor(color + plain))
    }

    private fun themedLore(raw: String): String = UiFont.apply(
        FormatUtils.parseColor(raw).replace("§7", "§f")
    )
}
