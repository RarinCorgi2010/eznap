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
