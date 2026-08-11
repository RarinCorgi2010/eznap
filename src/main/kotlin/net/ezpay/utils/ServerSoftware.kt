package net.ezpay.utils

import org.bukkit.Bukkit

/**
 * Nhận diện fork server (Paper / Leaf / Purpur / Folia / …) qua brand + class marker.
 * Leaf kế thừa Paper API nên plugin Paper chạy được; detect chỉ để log / tương thích tên.
 */
object ServerSoftware {

    enum class Kind {
        FOLIA, LEAF, PURPUR, PUFFERFISH, PAPER, SPIGOT, BUKKIT, UNKNOWN
    }

    val kind: Kind by lazy { detect() }

    val brand: String by lazy {
        runCatching { Bukkit.getName() }.getOrDefault("Unknown")
    }

    val minecraftVersion: String by lazy {
        Bukkit.getBukkitVersion().substringBefore('-')
    }

    val displayName: String by lazy {
        val label = when (kind) {
            Kind.FOLIA -> "Folia"
            Kind.LEAF -> "Leaf"
            Kind.PURPUR -> "Purpur"
            Kind.PUFFERFISH -> "Pufferfish"
            Kind.PAPER -> "Paper"
            Kind.SPIGOT -> "Spigot"
            Kind.BUKKIT -> "Bukkit"
            Kind.UNKNOWN -> brand.ifBlank { "Unknown" }
        }
        "$label $minecraftVersion"
    }

    /** Leaf (và một số fork VN) cho phép ký tự Unicode trong tên — cần nới validation. */
    val allowsUnicodeNames: Boolean by lazy {
        kind == Kind.LEAF || brand.contains("leaf", ignoreCase = true)
    }

    private fun detect(): Kind {
        if (SchedulerUtils.isFolia || classExists("io.papermc.paper.threadedregions.RegionizedServer")) {
            return Kind.FOLIA
        }
        // Leaf đôi khi vẫn báo brand Paper — ưu tiên class marker
        if (brand.contains("leaf", ignoreCase = true)
            || classExists("org.dreeam.leaf.config.LeafConfig")
            || classExists("org.dreeam.leaf.config.modules.misc.VanillaUsernameCheck")
            || classExists("cn.dreeam.leaf.Leaf")
        ) {
            return Kind.LEAF
        }
        val brandLower = brand.lowercase()
        return when {
            brandLower.contains("purpur") || classExists("org.purpurmc.purpur.PurpurConfig") -> Kind.PURPUR
            brandLower.contains("pufferfish") || classExists("gg.pufferfish.pufferfish.PufferfishConfig") -> Kind.PUFFERFISH
            brandLower.contains("paper") || classExists("io.papermc.paper.configuration.Configuration") -> Kind.PAPER
            brandLower.contains("spigot") -> Kind.SPIGOT
            brandLower.contains("bukkit") || classExists("org.bukkit.Bukkit") -> Kind.BUKKIT
            else -> Kind.UNKNOWN
        }
    }

    private fun classExists(name: String): Boolean =
        runCatching { Class.forName(name) }.isSuccess
}
