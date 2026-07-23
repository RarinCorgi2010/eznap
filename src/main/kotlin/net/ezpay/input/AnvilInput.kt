package net.ezpay.input

import net.ezpay.config.Language
import net.wesjd.anvilgui.AnvilGUI
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin

/**
 * Nhập liệu qua AnvilGUI (WesJD/AnvilGUI, shade vào net.ezpay.libs.anvilgui).
 */
class AnvilInput(private val plugin: JavaPlugin, private val language: Language) {

    /** PHẢI gọi trên main thread. */
    fun prompt(player: Player, titleKey: String, onInput: (String) -> Unit, onCancel: () -> Unit = {}) {
        var completed = false
        AnvilGUI.Builder()
            .plugin(plugin)
            .title(language.raw(titleKey))
            .itemLeft(ItemStack(Material.PAPER).also { st ->
                st.itemMeta = st.itemMeta?.also { it.setDisplayName(" ") }
            })
            .onClick { slot, stateSnapshot ->
                if (slot != AnvilGUI.Slot.OUTPUT) return@onClick emptyList()
                val text = stateSnapshot.text.trim()
                if (text.isEmpty()) {
                    return@onClick listOf(AnvilGUI.ResponseAction.replaceInputText(""))
                }
                completed = true
                listOf(
                    AnvilGUI.ResponseAction.close(),
                    AnvilGUI.ResponseAction.run { onInput(text) }
                )
            }
            .onClose {
                if (!completed) onCancel()
            }
            .open(player)
    }
}
