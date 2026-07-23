package net.ezpay.utils

import org.bukkit.Bukkit
import java.util.UUID

/**
 * Nhận diện người chơi Bedrock/PE (vào qua Geyser + Floodgate).
 * Không cài Floodgate → coi như không có player PE.
 */
object BedrockSupport {

    val available: Boolean by lazy {
        Bukkit.getPluginManager().getPlugin("floodgate") != null &&
            try {
                Class.forName("org.geysermc.floodgate.api.FloodgateApi")
                true
            } catch (e: ClassNotFoundException) {
                false
            }
    }

    fun isBedrock(uuid: UUID): Boolean {
        if (!available) return false
        return try {
            org.geysermc.floodgate.api.FloodgateApi.getInstance().isFloodgatePlayer(uuid)
        } catch (e: Throwable) {
            false
        }
    }
}
