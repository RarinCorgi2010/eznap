package net.ezpay

import net.ezpay.bank.BankManager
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
import net.ezpay.database.MilestoneDAO
import net.ezpay.database.PlayerDataDAO
import net.ezpay.discord.EmbeddedDiscordBot
import net.ezpay.discord.EmbeddedDiscordConfig
import net.ezpay.discord.PlayerIdentity
import net.ezpay.gui.BankAmountGUI
import net.ezpay.gui.CardPriceGUI
import net.ezpay.gui.CardTypeGUI
import net.ezpay.gui.DialogSupport
import net.ezpay.gui.DialogUi
import net.ezpay.gui.DonateGUI
import net.ezpay.gui.GuiManager
import net.ezpay.gui.MenuConfig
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
import net.ezpay.utils.HttpUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.java.JavaPlugin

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
    private var webhookServer: WebhookServer? = null
    private var embeddedDiscordBot: EmbeddedDiscordBot? = null
    private lateinit var embeddedDiscordConfig: EmbeddedDiscordConfig

    private lateinit var menuLoaiThe: MenuConfig
    private lateinit var menuMenhGia: MenuConfig
    private lateinit var menuBank: MenuConfig
    private lateinit var menuDonate: MenuConfig
    private lateinit var menuGift: MenuConfig

    private val providerConfigs = mutableMapOf<String, ProviderConfig>()

    override fun onEnable() {
        SchedulerUtils.init(this)
        HttpUtils.logger = logger

        // 1. Config
        mainConfig = MainConfig(this)
        language = Language(this)
        seasonalMilestones = Milestones(this, "mocnap.yml", "season_")
        totalMilestones = MilestonesTotal(this)
        try {
            mainConfig.load()
            language.load(mainConfig.prefix)
            seasonalMilestones.load()
            totalMilestones.load()
            embeddedDiscordConfig = EmbeddedDiscordConfig(this).also { it.load() }
        } catch (e: Exception) {
            logger.severe("Lỗi load config: ${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }

        // 2. Database
        db = DatabaseManager(this, mainConfig)
        try {
            db.init()
        } catch (e: Exception) {
            logger.severe("Không kết nối được database: ${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }
        val cardLogDAO = CardLogDAO(db)
        val bankLogDAO = BankLogDAO(db)
        playerDataDAO = PlayerDataDAO(db)
        val milestoneDAO = MilestoneDAO(db)

        // 3. Economy hook
        val economy: EconomyHook = try {
            EconomyHook.create(this, mainConfig.economyType)
        } catch (e: Exception) {
            logger.severe("${e.message}")
            server.pluginManager.disablePlugin(this)
            return
        }
        logger.info("Economy: ${economy.name}")
        val pointTransfer = net.ezpay.gift.PointTransferService(economy, language, mainConfig.pointUnit, playerDataDAO)

        // 4. Services
        leaderBoard = LeaderBoard(playerDataDAO)
        val milestoneManager = MilestoneManager(seasonalMilestones, totalMilestones, milestoneDAO)

        // 5. Providers
        val cardProvider = createCardProvider(mainConfig.cardProvider)
        val bankProvider = createBankProvider(mainConfig.bankProvider)

        // 6. Managers
        cardManager = CardManager(
            this, mainConfig, language, db, cardLogDAO, playerDataDAO,
            economy, milestoneManager, leaderBoard, cardProvider
        )
        bankManager = BankManager(
            this, mainConfig, language, db, bankLogDAO, playerDataDAO,
            economy, milestoneManager, leaderBoard, bankProvider,
            { uuid, msg -> cardManager.queueNotification(uuid, msg) }
        )

        // 7. GUI + input
        val guiManager = GuiManager()
        server.pluginManager.registerEvents(guiManager, this)
        menuLoaiThe = MenuConfig(this, "loaithe.yml").also { it.load() }
        menuMenhGia = MenuConfig(this, "menhgia.yml").also { it.load() }
        menuBank = MenuConfig(this, "bank.yml").also { it.load() }
        menuDonate = MenuConfig(this, "donate.yml").also { it.load() }
        menuGift = MenuConfig(this, "gift.yml").also { it.load() }

        val chatInput = ChatInput(language)
        server.pluginManager.registerEvents(chatInput, this)
        // Khóa map QR: chặn vứt/cất rương/khung tranh/rơi khi chết
        server.pluginManager.registerEvents(net.ezpay.bank.QrMapListener(language), this)
        val anvilInput = AnvilInput(this, language)
        val cardInputFlow = CardInputFlow(mainConfig, language, chatInput, anvilInput, cardManager)

        val cardPriceGUI = CardPriceGUI(
            mainConfig, language, menuMenhGia, guiManager,
            { p, type, price -> cardInputFlow.start(p, type, price) }
        )
        val cardTypeGUI = CardTypeGUI(mainConfig, language, menuLoaiThe, guiManager) { p, type ->
            cardPriceGUI.open(p, type)
        }
        val bankAmountGUI = BankAmountGUI(
            mainConfig, menuBank, guiManager,
            { p, amount -> bankManager.create(p, amount) },
            { p ->
                chatInput.prompt(p, "input.chat-bank-amount", { text ->
                    val amount = text.replace(".", "").replace(",", "").toLongOrNull()
                    if (amount == null) language.send(p, "bank.usage")
                    else bankManager.create(p, amount)
                })
            }
        )

        // Dialog UI (MC 1.21.6+) — menu chọn + nhập liệu bằng dialog, fallback GUI/chat nếu server cũ
        val dialogUi: DialogUi? =
            if (mainConfig.useDialog && DialogSupport.available) {
                logger.info("Dialog API khả dụng — dùng dialog cho menu và nhập liệu.")
                DialogUi(mainConfig, language, cardManager, bankManager, pointTransfer)
            } else {
                if (mainConfig.useDialog) {
                    logger.info("Server không có Dialog API (cần MC 1.21.6+) — dùng GUI/chat như cũ.")
                }
                null
            }
        // Form Bedrock/PE qua Floodgate (chỉ khởi tạo khi Floodgate có mặt)
        val bedrockForms: net.ezpay.gui.BedrockForms? =
            if (net.ezpay.utils.BedrockSupport.available) {
                logger.info("Floodgate khả dụng — người chơi Bedrock/PE dùng form native.")
                net.ezpay.gui.BedrockForms(mainConfig, language, cardManager, bankManager, pointTransfer)
            } else null

        // Định tuyến theo từng player: PE → form Bedrock, Java client mới → dialog,
        // Java client cũ (qua ViaVersion) → GUI sách + anvil/chat
        val openCardMenu: (org.bukkit.entity.Player) -> Unit = { p ->
            when {
                bedrockForms != null && net.ezpay.utils.BedrockSupport.isBedrock(p.uniqueId) ->
                    bedrockForms.openCardType(p)
                dialogUi != null && DialogSupport.playerSupports(p) -> dialogUi.openCardType(p)
                else -> cardTypeGUI.open(p)
            }
        }
        val openBankMenu: (org.bukkit.entity.Player) -> Unit = { p ->
            when {
                bedrockForms != null && net.ezpay.utils.BedrockSupport.isBedrock(p.uniqueId) ->
                    bedrockForms.openBankAmount(p)
                dialogUi != null && DialogSupport.playerSupports(p) -> dialogUi.openBankAmount(p)
                else -> bankAmountGUI.open(p)
            }
        }

        // Menu tổng hợp: /donate, /quyengop... (tên lệnh đổi được trong config)
        lateinit var fallbackGiftMenu: (org.bukkit.entity.Player) -> Unit
        val openGiftRoot: (org.bukkit.entity.Player) -> Unit = { p ->
            when {
                bedrockForms != null && net.ezpay.utils.BedrockSupport.isBedrock(p.uniqueId) -> bedrockForms.openGiftHub(p)
                dialogUi != null && DialogSupport.playerSupports(p) -> dialogUi.openGiftHub(p)
                else -> fallbackGiftMenu(p)
            }
        }
        val donateGUI = net.ezpay.gui.DonateGUI(mainConfig, menuDonate, guiManager, openCardMenu, openBankMenu, openGiftRoot)
        val openDonateMenu: (org.bukkit.entity.Player) -> Unit = { p ->
            when {
                bedrockForms != null && net.ezpay.utils.BedrockSupport.isBedrock(p.uniqueId) ->
                    bedrockForms.openDonate(p)
                dialogUi != null && DialogSupport.playerSupports(p) -> dialogUi.openDonate(p)
                else -> donateGUI.open(p)
            }
        }
        if (mainConfig.donateMenuEnabled) {
            registerCommand("donate", DonateCmd(language, openDonateMenu))
            registerDonateCommands(mainConfig.donateMenuCommands.filterNot { it == "donate" }, openDonateMenu)
        }
        val openGiftMenu: (org.bukkit.entity.Player, java.util.UUID, String) -> Unit = { payer, targetUuid, targetName ->
            if (bedrockForms != null && net.ezpay.utils.BedrockSupport.isBedrock(payer.uniqueId)) {
                bedrockForms.openGiftDonate(payer, targetUuid, targetName)
            } else if (dialogUi != null && DialogSupport.playerSupports(payer)) {
                dialogUi.openGiftDonate(payer, targetUuid, targetName)
            } else {
                lateinit var giftTypeGui: CardTypeGUI
                val giftPriceGui = CardPriceGUI(
                    mainConfig, language, menuMenhGia, guiManager,
                    { p, type, price -> cardInputFlow.startGift(p, targetUuid, targetName, type, price) },
                    { p -> giftTypeGui.open(p, language.raw("dialog.gift-type-title", "player" to targetName)) }
                )
                giftTypeGui = CardTypeGUI(mainConfig, language, menuLoaiThe, guiManager) { p, type ->
                    giftPriceGui.open(p, type, language.raw("dialog.gift-price-title", "player" to targetName))
                }
                val giftBankGui = BankAmountGUI(
                    mainConfig, menuBank, guiManager,
                    { p, amount -> bankManager.createGift(p, targetUuid, targetName, amount) },
                    { p -> chatInput.prompt(p, "input.chat-bank-amount", { text ->
                        val amount = text.replace(".", "").replace(",", "").toLongOrNull()
                        if (amount == null) language.send(p, "bank.gift-usage")
                        else bankManager.createGift(p, targetUuid, targetName, amount)
                    }) }
                )
                DonateGUI(mainConfig, menuDonate, guiManager,
                    { p -> giftTypeGui.open(p, language.raw("dialog.gift-type-title", "player" to targetName)) },
                    { p -> giftBankGui.open(p, language.raw("dialog.gift-bank-title", "player" to targetName)) }
                ).open(payer, language.raw("dialog.gift-title", "player" to targetName))
            }
        }
        fun promptGiftTarget(p: org.bukkit.entity.Player, next: (org.bukkit.entity.Player, java.util.UUID, String) -> Unit) {
            chatInput.prompt(p, "input.chat-gift-player", { input ->
                val target = Bukkit.getPlayerExact(input)
                if (target == null || target.uniqueId == p.uniqueId) {
                    language.send(p, if (target?.uniqueId == p.uniqueId) "bank.gift-self" else "general.player-not-found", "player" to input)
                } else next(p, target.uniqueId, target.name)
            })
        }
        fallbackGiftMenu = { payer ->
            net.ezpay.gui.GiftGUI(
                guiManager,
                menuGift,
                { p -> promptGiftTarget(p) { sender, _, targetName ->
                    chatInput.prompt(sender, "input.chat-gift-point", { raw ->
                        val amount = raw.toIntOrNull()
                        if (amount == null) language.send(sender, "gift.point-invalid")
                        else pointTransfer.transfer(sender, targetName, amount)
                    })
                } },
                { p -> promptGiftTarget(p) { sender, uuid, name -> openGiftMenu(sender, uuid, name) } },
                { p -> promptGiftTarget(p) { sender, uuid, name -> openGiftMenu(sender, uuid, name) } },
                openDonateMenu
            ).open(payer)
        }

        // 8. Commands
        registerCommand("napthe", NapCmd(mainConfig, language, openCardMenu, cardManager))
        registerCommand("bank", BankCmd(mainConfig, language, openBankMenu, bankManager))
        registerCommand("napgift", NapGiftCmd(mainConfig, language, bankManager, openGiftMenu, playerDataDAO))
        registerCommand("topnap", TopNapCmd(language, leaderBoard))
        registerCommand("lichsunap", LichSuCmd(language, cardLogDAO, bankLogDAO))
        registerCommand("ezpay", AdminCmd(
            mainConfig, language, cardLogDAO, bankLogDAO, economy,
            cardManager, bankManager, milestoneManager, playerDataDAO, leaderBoard
        ) { reloadAll() })

        // 9. Background tasks
        cardManager.start()
        bankManager.start()
        leaderBoard.startAutoRefresh()
        embeddedDiscordBot = EmbeddedDiscordBot(
            this, embeddedDiscordConfig, mainConfig, bankManager, cardManager,
            bankLogDAO, cardLogDAO, ::resolvePlayerForDiscord
        ).also { bot ->
            if (embeddedDiscordConfig.enabled) {
                SchedulerUtils.runAsync { bot.start() }
            }
        }

        if (mainConfig.bankEnabled && mainConfig.bankMode == "webhook") {
            val providerCfg = providerConfigs[mainConfig.bankProvider]
                ?: ProviderConfig(this, mainConfig.bankProvider).also { it.load() }
            webhookServer = WebhookServer(this, mainConfig, providerCfg, bankManager).also { it.start() }
        }

        // 10. PlaceholderAPI
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            val papi = PapiExpansion(mainConfig, playerDataDAO, leaderBoard, description.version)
            papi.register()
            papi.startCacheRefresh()
            logger.info("Đã hook PlaceholderAPI.")
        }

        server.pluginManager.registerEvents(this, this)
        logger.info("v${description.version} đã bật. Card: ${mainConfig.cardProvider}, Bank: ${mainConfig.bankProvider} (${mainConfig.bankMode})")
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

    /**
     * Trả thông báo còn nợ (nạp thành công lúc offline), ẩn bảng QR của người khác,
     * và phát lại QR nếu player còn giao dịch bank đang chờ.
     */
    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        cardManager.flushNotifications(event.player.uniqueId)
        net.ezpay.bank.QRCodeUtil.hideAllFrom(event.player)
        bankManager.redeliverOnJoin(event.player.uniqueId)
    }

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

    private fun providerConfig(name: String): ProviderConfig =
        providerConfigs.getOrPut(name) { ProviderConfig(this, name).also { it.load() } }

    /**
     * Đăng ký lệnh menu tổng hợp ĐỘNG theo config (không nằm trong plugin.yml
     * nên admin đổi tên lệnh thoải mái). Đổi tên cần restart để áp dụng.
     */
    private fun registerDonateCommands(names: List<String>, open: (org.bukkit.entity.Player) -> Unit) {
        if (names.isEmpty()) return
        val cmd = object : org.bukkit.command.Command(
            names.first(),
            "Mo menu nap tien (the cao / chuyen khoan)",
            "/${names.first()}",
            names.drop(1)
        ) {
            override fun execute(
                sender: org.bukkit.command.CommandSender,
                commandLabel: String,
                args: Array<out String>
            ): Boolean {
                val p = sender as? org.bukkit.entity.Player
                if (p == null) {
                    sender.sendMessage(language.msg("general.player-only"))
                    return true
                }
                open(p)
                return true
            }
        }
        server.commandMap.register("ezpay", cmd)
        logger.info("Lệnh menu nạp: ${names.joinToString(", ") { "/$it" }}")
    }

    private fun registerCommand(name: String, executor: org.bukkit.command.CommandExecutor) {
        val cmd = getCommand(name) ?: run {
            logger.severe("Lệnh /$name chưa khai báo trong plugin.yml!")
            return
        }
        cmd.setExecutor(executor)
        if (executor is org.bukkit.command.TabCompleter) cmd.tabCompleter = executor
    }

    /** /ezpay reload — reload config/messages/menu/milestone/discord/provider không restart. */
    private fun reloadAll() {
        mainConfig.load()
        language.load(mainConfig.prefix)
        seasonalMilestones.load()
        totalMilestones.load()
        embeddedDiscordConfig.load()
        menuLoaiThe.load()
        menuMenhGia.load()
        menuBank.load()
        menuDonate.load()
        menuGift.load()
        providerConfigs.values.forEach { it.load() }
        logger.info("Đã reload cấu hình.")
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        bankManager.clearRuntimeState(event.player.uniqueId)
    }

    /** Resolve tên game trên global/main thread; API không được tự tin UUID từ bot. */
    private fun resolvePlayerForDiscord(name: String): PlayerIdentity? {
        if (!name.matches(Regex("[A-Za-z0-9_]{1,16}"))) return null
        return playerDataDAO.findByName(name)?.let { PlayerIdentity(it.uuid, it.name) }
    }
}
