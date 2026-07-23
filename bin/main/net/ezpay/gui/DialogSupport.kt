package net.ezpay.gui

import org.bukkit.Bukkit
import org.bukkit.entity.Player

/**
 * Kiểm tra khả năng hiển thị Dialog (Paper/Folia MC 1.21.6+).
 * Tách riêng khỏi DialogUi để việc check không kéo theo load class dùng API dialog.
 */
object DialogSupport {

    /** Server có Dialog API không. */
    val available: Boolean by lazy {
        try {
            Class.forName("io.papermc.paper.dialog.Dialog")
            true
        } catch (e: ClassNotFoundException) {
            false
        }
    }

    /** Protocol version của MC 1.21.6 — client đầu tiên render được Dialog UI. */
    private const val DIALOG_PROTOCOL = 771

    private val viaAvailable: Boolean by lazy {
        Bukkit.getPluginManager().getPlugin("ViaVersion") != null &&
            try {
                Class.forName("com.viaversion.viaversion.api.Via")
                true
            } catch (e: ClassNotFoundException) {
                false
            }
    }

    /**
     * Player này có xem được dialog không: server phải có API VÀ client đủ mới.
     * Server chạy ViaVersion/ViaBackwards cho phép client cũ vào — client cũ
     * không render được dialog nên phải fallback về GUI thường.
     */
    fun playerSupports(player: Player): Boolean {
        if (!available) return false
        if (!viaAvailable) return true // không có ViaVersion → mọi client đều là bản native (mới)
        return try {
            com.viaversion.viaversion.api.Via.getAPI().getPlayerVersion(player.uniqueId) >= DIALOG_PROTOCOL
        } catch (e: Throwable) {
            // ViaVersion đổi API hoặc lỗi bất ngờ → coi như client mới, không chặn luồng nạp
            true
        }
    }
}
