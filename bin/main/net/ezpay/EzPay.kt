package net.ezpay

import net.ezpay.bank.BankManager
import net.ezpay.bank.QRCodeUtil
import net.ezpay.bank.QrMapListener
import net.ezpay.bank.WebhookServer
import net.ezpay.card.CardManager
import net.ezpay.commands.AdminCmd
import net.ezpay.commands.BankCmd
import net.ezpay.commands.DonateCmd
import net.ezpay.commands.LichSuCmd
import net.ezpay.commands.NapCmd
import net.ezpay.commands.NapGiftCmd
import net.ezpay.commands.TopNapCmd
import net.ezpay.config.Language
import net.ezpay.config.MainConfig
import net.ezpay.config.Milestones
import net.ezpay.config.MilestonesTotal
import net.ezpay.config.ProviderConfig
import net.ezpay.database.BankLogDAO
import net.ezpay.database.CardLogDAO
import net.ezpay.database.DatabaseManager
import net.ezpay.database.PlayerDataDAO
import net.ezpay.discord.EmbeddedDiscordBot
import net.ezpay.discord.EmbeddedDiscordConfig
import net.ezpay.discord.PlayerIdentity
import net.ezpay.gift.PointTransferService
import net.ezpay.gui.BankAmountGUI
import net.ezpay.gui.CardPriceGUI
import net.ezpay.gui.CardTypeGUI
import net.ezpay.gui.DonateGUI
import net.ezpay.gui.GiftGUI
import net.ezpay.gui.GuiManager
import net.ezpay.gui.MenuConfig
import net.ezpay.gui.BedrockForms
import net.ezpay.gui.DialogUi
import net.ezpay.hooks.EconomyHook
import net.ezpay.hooks.PapiExpansion
import net.ezpay.input.AnvilInput
import net.ezpay.input.CardInputFlow
import net.ezpay.input.ChatInput
import net.ezpay.leaderboard.LeaderBoard
import net.ezpay.milestone.MilestoneManager
import net.ezpay.providers.bank.BankProvider
import net.ezpay.providers.bank.PayOSBP
import net.ezpay.providers.bank.SePayBP
import net.ezpay.providers.bank.Web2MBP
import net.ezpay.providers.card.Card2KCP
import net.ezpay.providers.card.CardProvider
import net.ezpay.providers.card.GameBankCP
import net.ezpay.providers.card.TheSieuReCP
import net.ezpay.utils.BedrockSupport
import net.ezpay.utils.DialogSupport
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.HttpUtils
import net.ezpay.utils.MinecraftNames
import net.ezpay.utils.SchedulerUtils
import net.ezpay.utils.ServerSoftware
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

class EzPay : JavaPlugin(), Listener {

    private lateinit var mainConfig: MainConfig
    private lateinit var language: Language
    private lateinit var seasonalMilestones: Milestones
    private lateinit var totalMilestones: MilestonesTotal
    private lateinit var db: DatabaseManager
    private lateinit var cardManager: CardManager
    private lateinit var bankManager: BankManager
    private lateinit var playerDataDAO: PlayerDataDAO
    private lateinit var leaderBoard: LeaderBoard
    private lateinit var embeddedDiscordConfig: EmbeddedDiscordConfig
    private var webhookServer: WebhookServer? = null
    private var embeddedDiscordBot: EmbeddedDiscordBot? = null

    private lateinit var menuLoaiThe: MenuConfig
    private lateinit var menuMenhGia: MenuConfig
    private lateinit var menuBank: MenuConfig
    private lateinit var menuDonate: MenuConfig
    private lateinit var menuGift: MenuConfig
    private val providerConfigs = mutableMapOf<String, ProviderConfig>()

    override fun onEnable() {
        SchedulerUtils.init(this)
        HttpUtils.logger = logger
        printStartupBanner()
        try {
            mainConfig = MainConfig(this).also { it.load() }
            language = Language(this).also { it.load(mainConfig.prefix) }
            seasonalMilestones = Milestones(this, "mocnap.yml", "season_").also { it.load() }
            totalMilestones = MilestonesTotal(this).also { it.load() }
            embeddedDiscordConfig = EmbeddedDiscordConfig(this).also { it.load() }
            // Ghi đủ providers/*.yml mẫu (payos, sepay, thesieure...) nếu thư mục còn thiếu
            ProviderConfig.ensureDefaults(this)
        } catch (e: Exception) {
            logger.severe("Lỗi load config: ${e.message}"); server.pluginManager.disablePlugin(this); return
        }

        db = DatabaseManager(this, mainConfig)
        try { db.init() } catch (e: Exception) {
            logger.severe("Không kết nối được database: ${e.message}"); server.pluginManager.disablePlugin(this); return
        }
        val cardLogDAO = CardLogDAO(db)
        val bankLogDAO = BankLogDAO(db)
        playerDataDAO = PlayerDataDAO(db)

        val economy = try {
            EconomyHook.create(mainConfig.economyType, mainConfig.economyCurrency)
        } catch (e: Exception) {
            logger.severe("${e.message}"); server.pluginManager.disablePlugin(this); return
        }
        logger.info("Economy: ${economy.name}")
        val pointTransfer = PointTransferService(economy, language, mainConfig.pointUnit, playerDataDAO)
        leaderBoard = LeaderBoard(playerDataDAO)
        val milestoneManager = MilestoneManager(seasonalMilestones, totalMilestones, db)

        cardManager = CardManager(
            this, mainConfig, language, db, cardLogDAO, playerDataDAO,
            economy, milestoneManager, leaderBoard, createCardProvider(mainConfig.cardProvider)
        )
        bankManager = BankManager(
            this, mainConfig, language, db, bankLogDAO, playerDataDAO,
            economy, milestoneManager, leaderBoard, createBankProvider(mainConfig.bankProvider),
            cardManager::queueNotification
        )

        val guiManager = GuiManager().also { server.pluginManager.registerEvents(it, this) }
        menuLoaiThe = MenuConfig(this, "loaithe.yml").also { it.load() }
        menuMenhGia = MenuConfig(this, "menhgia.yml").also { it.load() }
        menuBank = MenuConfig(this, "bank.yml").also { it.load() }
        menuDonate = MenuConfig(this, "donate.yml").also { it.load() }
        menuGift = MenuConfig(this, "gift.yml").also { it.load() }

        val chatInput = ChatInput(language).also { server.pluginManager.registerEvents(it, this) }
        server.pluginManager.registerEvents(QrMapListener(language), this)
        val cardInputFlow = CardInputFlow(mainConfig, language, chatInput, AnvilInput(this, language), cardManager)

        val cardPriceGUI = CardPriceGUI(mainConfig, language, menuMenhGia, guiManager) { p, type, price ->
            cardInputFlow.start(p, type, price)
        }
        val cardTypeGUI = CardTypeGUI(mainConfig, language, menuLoaiThe, guiManager) { p, type ->
            cardPriceGUI.open(p, type)
        }
        val bankAmountGUI = BankAmountGUI(
            mainConfig, menuBank, guiManager,
            { p, amount -> bankManager.create(p, amount) },
            { p -> chatInput.prompt(p, "input.chat-bank-amount") { text ->
                text.replace(".", "").replace(",", "").toLongOrNull()
                    ?.let { bankManager.create(p, it) }
                    ?: language.send(p, "bank.usage")
            } }
        )

        val dialogUi = if (mainConfig.useDialog && DialogSupport.available) {
            logger.info("Dialog API khả dụng — dùng dialog cho menu và nhập liệu.")
            DialogUi(mainConfig, language, cardManager, bankManager, pointTransfer)
        } else {
            if (mainConfig.useDialog) logger.info("Server không có Dialog API — dùng GUI/chat.")
            null
        }
        val bedrockForms = if (BedrockSupport.available) {
            logger.info("Floodgate khả dụng — người chơi Bedrock/PE dùng form native.")
            BedrockForms(mainConfig, language, cardManager, bankManager, pointTransfer)
        } else null

        fun route(p: Player, bedrock: ((Player) -> Unit)?, dialog: ((Player) -> Unit)?, fallback: (Player) -> Unit) {
            when {
                bedrockForms != null && BedrockSupport.isBedrock(p.uniqueId) && bedrock != null -> bedrock(p)
                dialogUi != null && DialogSupport.playerSupports(p) && dialog != null -> dialog(p)
                else -> fallback(p)
            }
        }

        lateinit var fallbackGiftMenu: (Player) -> Unit
        val openCardMenu: (Player) -> Unit = { p ->
            if (!mainConfig.canUseCard(p)) language.send(p, "card.disabled")
            else route(p,
            bedrockForms?.let { bf -> { pl: Player -> bf.openCardType(pl) } },
            dialogUi?.let { d -> { pl: Player -> d.openCardType(pl) } },
            cardTypeGUI::open) }
        val openBankMenu: (Player) -> Unit = { p ->
            if (!mainConfig.canUseBank(p)) language.send(p, "bank.disabled")
            else route(p,
            bedrockForms?.let { bf -> { pl: Player -> bf.openBankAmount(pl) } },
            dialogUi?.let { d -> { pl: Player -> d.openBankAmount(pl) } },
            bankAmountGUI::open) }
        val openGiftRoot: (Player) -> Unit = { p ->
            if (!mainConfig.canUseGift(p)) language.send(p, "gift.disabled")
            else route(p, bedrockForms?.let { it::openGiftHub }, dialogUi?.let { it::openGiftHub }, fallbackGiftMenu)
        }
        val donateGUI = DonateGUI(mainConfig, menuDonate, guiManager, openCardMenu, openBankMenu, openGiftRoot)
        val openDonateMenu: (Player) -> Unit = { p -> route(p, bedrockForms?.let { it::openDonate }, dialogUi?.let { it::openDonate }, donateGUI::open) }

        if (mainConfig.donateMenuEnabled) {
            registerCommand("donate", DonateCmd(language, openDonateMenu))
            registerDonateCommands(mainConfig.donateMenuCommands.filterNot { it == "donate" }, openDonateMenu)
        }

        val openGiftMenu: (Player, UUID, String) -> Unit = { payer, targetUuid, targetName ->
            when {
                bedrockForms != null && BedrockSupport.isBedrock(payer.uniqueId) ->
                    bedrockForms.openGiftDonate(payer, targetUuid, targetName)
                dialogUi != null && DialogSupport.playerSupports(payer) ->
                    dialogUi.openGiftDonate(payer, targetUuid, targetName)
                else -> {
                    lateinit var giftTypeGui: CardTypeGUI
                    val giftPriceGui = CardPriceGUI(
                        mainConfig, language, menuMenhGia, guiManager,
                        backAction = { p -> giftTypeGui.open(p, language.raw("dialog.gift-type-title", "player" to targetName)) }
                    ) { p, type, price -> cardInputFlow.startGift(p, targetUuid, targetName, type, price) }
                    giftTypeGui = CardTypeGUI(mainConfig, language, menuLoaiThe, guiManager) { p, type ->
                        giftPriceGui.open(p, type, language.raw("dialog.gift-price-title", "player" to targetName))
                    }
                    val giftBankGui = BankAmountGUI(
                        mainConfig, menuBank, guiManager,
                        { p, amount -> bankManager.createGift(p, targetUuid, targetName, amount) },
                        { p -> chatInput.prompt(p, "input.chat-bank-amount") { text ->
                            text.replace(".", "").replace(",", "").toLongOrNull()
                                ?.let { bankManager.createGift(p, targetUuid, targetName, it) }
                                ?: language.send(p, "bank.gift-usage")
                        } }
                    )
                    DonateGUI(
                        mainConfig, menuDonate, guiManager,
                        { p -> giftTypeGui.open(p, language.raw("dialog.gift-type-title", "player" to targetName)) },
                        { p -> giftBankGui.open(p, language.raw("dialog.gift-bank-title", "player" to targetName)) }
                    ).open(payer, language.raw("dialog.gift-title", "player" to targetName))
                }
            }
        }

        fun promptGiftTarget(p: Player, next: (Player, UUID, String) -> Unit) {
            chatInput.prompt(p, "input.chat-gift-player") { input ->
                val target = net.ezpay.database.PlayerDataDAO.onlineByName(input)
                if (target == null || target.uniqueId == p.uniqueId) {
                    language.send(p, if (target?.uniqueId == p.uniqueId) "bank.gift-self" else "general.player-not-found", "player" to input)
                } else next(p, target.uniqueId, target.name)
            }
        }

        fallbackGiftMenu = { payer ->
            if (!mainConfig.canUseGift(payer)) {
                language.send(payer, "gift.disabled")
            } else {
                GiftGUI(
                    mainConfig, guiManager, menuGift,
                    { p ->
                        if (!mainConfig.canUseGiftPoint(p)) language.send(p, "gift.point-disabled")
                        else promptGiftTarget(p) { sender, _, name ->
                            chatInput.prompt(sender, "input.chat-gift-point") { raw ->
                                raw.toIntOrNull()?.let { pointTransfer.transfer(sender, name, it) }
                                    ?: language.send(sender, "gift.point-invalid")
                            }
                        }
                    },
                    { p ->
                        if (!mainConfig.canUseGiftCard(p)) language.send(p, "card.disabled")
                        else promptGiftTarget(p) { s, u, n -> openGiftMenu(s, u, n) }
                    },
                    { p ->
                        if (!mainConfig.canUseGiftBank(p)) language.send(p, "bank.disabled")
                        else promptGiftTarget(p) { s, u, n -> openGiftMenu(s, u, n) }
                    },
                    openDonateMenu
                ).open(payer)
            }
        }

        registerCommand("napthe", NapCmd(mainConfig, language, openCardMenu, cardManager))
        registerCommand("bank", BankCmd(mainConfig, language, openBankMenu, bankManager))
        registerCommand("napgift", NapGiftCmd(mainConfig, language, bankManager, openGiftMenu, playerDataDAO))
        registerCommand("topnap", TopNapCmd(language, leaderBoard))
        registerCommand("lichsunap", LichSuCmd(language, cardLogDAO, bankLogDAO))
        registerCommand("ezpay", AdminCmd(
            mainConfig, language, cardLogDAO, bankLogDAO, economy,
            cardManager, bankManager, milestoneManager, playerDataDAO, leaderBoard, ::reloadAll
        ))

        cardManager.start()
        bankManager.start()
        leaderBoard.startAutoRefresh()
        embeddedDiscordBot = EmbeddedDiscordBot(
            this, embeddedDiscordConfig, mainConfig, bankManager, cardManager,
            bankLogDAO, cardLogDAO, ::resolvePlayerForDiscord
        ).also { bot ->
            cardManager.onSuccessNotify = { player, amount, point, source, discordId ->
                bot.announceSuccess("Thẻ cào", player, FormatUtils.formatVnd(amount), point, source, discordId)
            }
            bankManager.onSuccessNotify = { player, amount, point, source, discordId ->
                bot.announceSuccess("Chuyển khoản", player, FormatUtils.formatVnd(amount), point, source, discordId)
            }
            if (embeddedDiscordConfig.enabled) SchedulerUtils.runAsync { bot.start() }
            else logger.info("Discord bot tắt (discord.yml → enabled: false). Đặt enabled: true và điền bot.token để bật.")
        }

        if (mainConfig.bankEnabled && mainConfig.bankMode == "webhook") {
            val providerCfg = providerConfigs[mainConfig.bankProvider]
                ?: ProviderConfig(this, mainConfig.bankProvider).also { it.load() }
            webhookServer = WebhookServer(this, mainConfig, providerCfg, bankManager).also { it.start() }
        }

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            PapiExpansion(mainConfig, playerDataDAO, leaderBoard, description.version).also {
                it.register(); it.startCacheRefresh()
            }
            logger.info("Đã hook PlaceholderAPI.")
        }

        server.pluginManager.registerEvents(this, this)
        logger.info(
            "v${description.version} đã bật trên ${ServerSoftware.displayName}" +
                (if (ServerSoftware.allowsUnicodeNames) " (Unicode username OK)" else "") +
                ". Card: ${mainConfig.cardProvider}, Bank: ${mainConfig.bankProvider} (${mainConfig.bankMode})"
        )
        if (ServerSoftware.kind == ServerSoftware.Kind.BUKKIT ||
            ServerSoftware.kind == ServerSoftware.Kind.SPIGOT
        ) {
            logger.info("Đang dùng Bukkit/Spigot: Dialog API và Folia scheduler sẽ tự tắt; GUI/chat fallback vẫn hoạt động.")
        }
    }

    /**
     * Banner console. Tên, version và tác giả luôn được đọc từ plugin.yml để
     * không phải sửa cứng trong source mỗi khi đổi thông tin phát hành.
     */
    private fun printStartupBanner() {
        val pluginName = description.name
        val pluginVersion = description.version
        val authors = description.authors.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "Unknown"
        val console = server.consoleSender
        val lines = listOf(
            "",
            "§b  ______     §3____             ",
            "§b |  ____|   §3|  _ \\ __ _ _   _ ",
            "§b | |__   §f___§3| |_) / _` | | | |",
            "§b |  __| §f|_  /§3  __/ (_| | |_| |",
            "§b | |____ §f/ /§3| |   \\__, |\\__, |",
            "§b |______§f/___§3|_|   |___/ |___/ ",
            "",
            "§f $pluginName §7v$pluginVersion  §8|  §eSupports Bukkit, Paper, Purpur, Leaf & Folia",
            "§7 Author: §f$authors  §8|  §aStarting...",
            ""
        )
        lines.forEach(console::sendMessage)
    }

    override fun onDisable() {
        webhookServer?.stop()
        embeddedDiscordBot?.stop()
        SchedulerUtils.cancelAll()
        if (::bankManager.isInitialized) bankManager.clearRuntimeState()
        if (::cardManager.isInitialized) cardManager.clearRuntimeState()
        if (::db.isInitialized) db.close()
        logger.info("Đã tắt.")
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        cardManager.flushNotifications(event.player.uniqueId)
        QRCodeUtil.hideAllFrom(event.player)
        bankManager.redeliverOnJoin(event.player.uniqueId)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) = bankManager.clearRuntimeState(event.player.uniqueId)

    private fun createCardProvider(name: String): CardProvider {
        val cfg = providerConfig(name)
        return when (name) {
            "card2k" -> Card2KCP(cfg)
            "gamebank" -> GameBankCP(cfg)
            else -> TheSieuReCP(cfg)
        }
    }

    private fun createBankProvider(name: String): BankProvider {
        val cfg = providerConfig(name)
        return when (name) {
            "payos" -> PayOSBP(cfg, logger)
            "web2m" -> Web2MBP(cfg, logger)
            else -> SePayBP(cfg, logger)
        }
    }

    private fun providerConfig(name: String) =
        providerConfigs.getOrPut(name) { ProviderConfig(this, name).also { it.load() } }

    private fun registerDonateCommands(names: List<String>, open: (Player) -> Unit) {
        if (names.isEmpty()) return
        server.commandMap.register("ezpay", object : Command(
            names.first(), "Mo menu nap tien", "/${names.first()}", names.drop(1)
        ) {
            override fun execute(sender: CommandSender, commandLabel: String, args: Array<out String>): Boolean {
                val p = sender as? Player
                if (p == null) sender.sendMessage(language.msg("general.player-only")) else open(p)
                return true
            }
        })
        logger.info("Lệnh menu nạp: ${names.joinToString(", ") { "/$it" }}")
    }

    private fun registerCommand(name: String, executor: CommandExecutor) {
        val cmd = getCommand(name) ?: run {
            logger.severe("Lệnh /$name chưa khai báo trong plugin.yml!"); return
        }
        cmd.setExecutor(executor)
        if (executor is org.bukkit.command.TabCompleter) cmd.tabCompleter = executor
    }

    private fun reloadAll() {
        mainConfig.load(); language.load(mainConfig.prefix)
        seasonalMilestones.load(); totalMilestones.load(); embeddedDiscordConfig.load()
        ProviderConfig.ensureDefaults(this)
        listOf(menuLoaiThe, menuMenhGia, menuBank, menuDonate, menuGift).forEach { it.load() }
        providerConfigs.values.forEach { it.load() }
        if (::bankManager.isInitialized) {
            bankManager.updateProvider(createBankProvider(mainConfig.bankProvider))
        }
        webhookServer?.stop()
        webhookServer = null
        if (mainConfig.bankEnabled && mainConfig.bankMode == "webhook") {
            val providerCfg = providerConfig(mainConfig.bankProvider)
            webhookServer = WebhookServer(this, mainConfig, providerCfg, bankManager).also { it.start() }
        }
        logger.info("Đã reload cấu hình.")
    }

    /** Discord/JDA thread → chuyển sang main thread rồi mới resolve player. */
    private fun resolvePlayerForDiscord(name: String): PlayerIdentity? {
        if (!MinecraftNames.isValid(name)) return null
        return try {
            SchedulerUtils.callSync {
                playerDataDAO.resolveByName(name)?.let { PlayerIdentity(it.uuid, it.name) }
            }
        } catch (e: Exception) {
            logger.warning("Discord không resolve được player '$name': ${e.message}")
            null
        }
    }
}
