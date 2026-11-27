package net.ezpay.utils

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.UUID

/** Floodgate (Bedrock/PE) + ViaVersion Dialog protocol checks — lazy, no hard deps. */
object BedrockSupport {
    val available: Boolean by lazy {
        Bukkit.getPluginManager().getPlugin("floodgate") != null &&
            runCatching { Class.forName("org.geysermc.floodgate.api.FloodgateApi") }.isSuccess
    }

    fun isBedrock(uuid: UUID): Boolean =
        available && runCatching {
            org.geysermc.floodgate.api.FloodgateApi.getInstance().isFloodgatePlayer(uuid)
        }.getOrDefault(false)
}

object DialogSupport {
    val available: Boolean by lazy {
        runCatching { Class.forName("io.papermc.paper.dialog.Dialog") }.isSuccess
    }

    /** Protocol 1.21.6+ (Dialog API). 1.21.11 và các bản sau vẫn >= ngưỡng này. */
    private const val DIALOG_PROTOCOL = 771

    private val viaAvailable: Boolean by lazy {
        Bukkit.getPluginManager().getPlugin("ViaVersion") != null &&
            runCatching { Class.forName("com.viaversion.viaversion.api.Via") }.isSuccess
    }

    fun playerSupports(player: Player): Boolean {
        if (!available) return false
        if (!viaAvailable) return true
        return runCatching {
            com.viaversion.viaversion.api.Via.getAPI().getPlayerVersion(player.uniqueId) >= DIALOG_PROTOCOL
        }.getOrDefault(true)
    }
}

/**
 * Tên nhân vật Minecraft.
 * Vanilla: [A-Za-z0-9_]{1,16}.
 * Leaf (và fork tương tự): cho phép Unicode (tiếng Việt/Trung/…) tối đa 16 ký tự protocol.
 * Resolve thật sự vẫn qua PlayerDataDAO (chỉ người đã vào server).
 */
object MinecraftNames {
    private val VANILLA = Regex("^[A-Za-z0-9_]{1,16}$")

    fun isValid(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n.length > 16) return false
        if (n.any { it.isISOControl() || it.isWhitespace() }) return false
        if (VANILLA.matches(n)) return true
        // Leaf / custom username: mọi ký tự printable không khoảng trắng, ≤ 16
        return n.codePoints().allMatch { cp ->
            !Character.isISOControl(cp) && !Character.isWhitespace(cp)
        }
    }
}
