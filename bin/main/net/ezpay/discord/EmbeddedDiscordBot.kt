package net.ezpay.discord

import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.JDABuilder
import net.dv8tion.jda.api.entities.Activity
import net.dv8tion.jda.api.entities.MessageEmbed
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData
import net.dv8tion.jda.api.interactions.components.ActionRow
import net.dv8tion.jda.api.interactions.components.buttons.Button
import net.dv8tion.jda.api.interactions.components.selections.SelectOption
import net.dv8tion.jda.api.interactions.components.selections.StringSelectMenu
import net.dv8tion.jda.api.interactions.components.text.TextInput
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle
import net.dv8tion.jda.api.interactions.modals.Modal
import net.dv8tion.jda.api.utils.MemberCachePolicy
import net.ezpay.bank.BankManager
import net.ezpay.card.CardManager
import net.ezpay.card.CardType
import net.ezpay.config.MainConfig
import net.ezpay.database.BankLogDAO
import net.ezpay.database.CardLogDAO
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.MinecraftNames
import net.ezpay.utils.SchedulerUtils
import org.bukkit.plugin.java.JavaPlugin
import java.awt.Color
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PlayerIdentity(val uuid: UUID, val name: String)

class EmbeddedDiscordBot(
    private val plugin: JavaPlugin,
    private val discordConfig: EmbeddedDiscordConfig,
    private val mainConfig: MainConfig,
    private val bankManager: BankManager,
    private val cardManager: CardManager,
    private val bankLogDAO: BankLogDAO,
    private val cardLogDAO: CardLogDAO,
    private val resolvePlayer: (String) -> PlayerIdentity?
) : ListenerAdapter() {

    private data class Session(
        val ownerId: String,
        val beneficiary: PlayerIdentity,
        val gift: Boolean,
        val createdAtMillis: Long = System.currentTimeMillis(),
        var cardType: CardType? = null,
        var price: Int? = null
    )

    private val sessions = ConcurrentHashMap<String, Session>()
    private var cleanupTask: SchedulerUtils.CancellableTask? = null
    @Volatile private var jda: JDA? = null
    @Volatile private var activeGuildId: String? = null

    fun start() {
        if (!discordConfig.enabled) {
            plugin.logger.info("Discord bot tắt (discord.yml → enabled: false).")
            return
        }
        discordConfig.validationError()?.let {
            plugin.logger.severe("Discord không khởi động: $it")
            return
        }
        val previousCl = Thread.currentThread().contextClassLoader
        try {
            // Paper async thread: JDA/OkHttp cần classloader của plugin (đặc biệt khi shadow relocate)
            Thread.currentThread().contextClassLoader = plugin.javaClass.classLoader
            cleanupTask = SchedulerUtils.runAsyncRepeat(20L * 60L, 20L * 60L) {
                val cutoff = System.currentTimeMillis() - SESSION_TTL_MILLIS
                sessions.entries.removeIf { it.value.createdAtMillis < cutoff }
            }
            jda = JDABuilder.createLight(discordConfig.token)
                .setMemberCachePolicy(MemberCachePolicy.NONE)
                .setActivity(Activity.watching("EzPay"))
                .addEventListeners(this)
                .build()
            jda!!.awaitReady()
            val guild = if (discordConfig.guildId.isNotBlank()) {
                jda!!.getGuildById(discordConfig.guildId)
            } else {
                jda!!.guilds.singleOrNull()
            }
            if (guild == null) {
                val reason = when {
                    discordConfig.guildId.isNotBlank() ->
                        "Không tìm thấy guild ${discordConfig.guildId}. Kiểm tra bot đã vào server và guild-id đúng."
                    jda!!.guilds.isEmpty() ->
                        "Bot chưa ở Discord server nào — mời bot với scope bot + applications.commands."
                    else ->
                        "Bot đang ở ${jda!!.guilds.size} server; hãy điền bot.guild-id."
                }
                plugin.logger.severe(reason)
                stop()
                return
            }
            activeGuildId = guild.id
            val cmds = buildCommands()
            if (cmds.isEmpty()) {
                plugin.logger.severe("Discord: không có lệnh nào được bật trong commands.*")
                stop()
                return
            }
            guild.updateCommands().addCommands(cmds).complete()
            if (discordConfig.notificationsEnabled && discordConfig.notificationChannelId.isNotBlank()) {
                val ch = jda!!.getChannelById(MessageChannel::class.java, discordConfig.notificationChannelId)
                if (ch == null) {
                    plugin.logger.warning(
                        "Discord notifications.channel-id=${discordConfig.notificationChannelId} " +
                            "không tìm thấy — bot cần quyền View Channel + Send Messages."
                    )
                } else if (discordConfig.debug) {
                    plugin.logger.info("Discord notifications → #${ch.name}")
                }
            }
            plugin.logger.info(
                "Discord bot đã kết nối: ${jda!!.selfUser.name} @ ${guild.name}; " +
                    "lệnh: ${cmds.joinToString { "/${it.name}" }}"
            )
        } catch (e: Exception) {
            plugin.logger.severe("Discord bot khởi động thất bại: ${safeError(e)}")
            if (discordConfig.debug) e.printStackTrace()
            stop()
        } finally {
            Thread.currentThread().contextClassLoader = previousCl
        }
    }

    fun stop() {
        cleanupTask?.cancel()
        cleanupTask = null
        sessions.clear()
        try { jda?.shutdownNow() } catch (_: Exception) {}
        jda = null
        activeGuildId = null
    }

    /** Gửi thông báo nạp thành công vào kênh cấu hình (nếu bật). */
    fun announceSuccess(
        kind: String, playerName: String, amountLabel: String,
        point: Int, source: String, payerDiscordId: String? = null
    ) {
        if (!discordConfig.enabled || !discordConfig.notificationsEnabled) return
        val channelId = discordConfig.notificationChannelId
        if (channelId.isBlank()) return
        val api = jda ?: return
        val embed = EmbedBuilder().setColor(SUCCESS)
            .setTitle("✅ Nạp thành công")
            .addField("Loại", kind, true)
            .addField("Tài khoản", playerName, true)
            .addField("Số tiền", amountLabel, true)
            .addField("Point", "$point ${mainConfig.pointUnit}", true)
            .addField("Nguồn", source, true)
            .apply {
                if (!payerDiscordId.isNullOrBlank()) addField("Discord", "<@$payerDiscordId>", true)
            }
            .setFooter("EzPay")
            .build()
        api.getChannelById(MessageChannel::class.java, channelId)
            ?.sendMessageEmbeds(embed)
            ?.queue(
                null,
                { err -> plugin.logger.warning("Discord notify thất bại: ${err.message}") }
            )
    }

    private fun buildCommands(): List<SlashCommandData> = buildList {
        if (discordConfig.commandBank && mainConfig.bankEnabled) add(
            Commands.slash("bank", "Tạo QR chuyển khoản nạp cho tài khoản Minecraft")
                .addOption(OptionType.STRING, "ig", "Tên nhân vật Minecraft nhận point", true)
        )
        if (discordConfig.commandCard && mainConfig.cardEnabled) add(
            Commands.slash("napthe", "Nạp thẻ cào cho tài khoản Minecraft")
                .addOption(OptionType.STRING, "ig", "Tên nhân vật Minecraft nhận point", true)
        )
        if (discordConfig.commandGift && mainConfig.giftEnabled) add(
            Commands.slash("gift", "Nạp thẻ hoặc chuyển khoản tặng người chơi khác")
                .addOption(OptionType.STRING, "ig", "Tên nhân vật Minecraft nhận quà", true)
        )
    }

    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.guild?.id != activeGuildId) {
            event.reply("Lệnh EzPay chỉ dùng trong server Discord đã cấu hình.").setEphemeral(true).queue()
            return
        }
        if (event.name !in setOf("bank", "napthe", "gift")) return
        val featureOk = when (event.name) {
            "bank" -> mainConfig.bankEnabled
            "napthe" -> mainConfig.cardEnabled
            "gift" -> mainConfig.giftEnabled
            else -> false
        }
        if (!featureOk) {
            event.reply("Chức năng này đang tạm đóng trên server Minecraft.").setEphemeral(true).queue()
            return
        }
        val input = event.getOption("ig")?.asString?.trim().orEmpty()
        if (!MinecraftNames.isValid(input)) {
            event.reply(
                "Tên Minecraft không hợp lệ (1–16 ký tự, không khoảng trắng). " +
                    "Leaf hỗ trợ tên Unicode (VD tiếng Việt/Trung)."
            ).setEphemeral(true).queue()
            return
        }
        event.deferReply(true).queue()
        val beneficiary = try {
            resolvePlayer(input)
        } catch (e: Exception) {
            plugin.logger.warning("Discord /${event.name} resolve '$input': ${e.message}")
            null
        }
        if (beneficiary == null) {
            event.hook.editOriginal(
                "Không tìm thấy người chơi `$input`.\n" +
                    "Người chơi phải **đã từng vào Minecraft server ít nhất một lần** " +
                    "(tránh nạp nhầm khi gõ sai tên). Kiểm tra lại chính tả."
            ).queue()
            return
        }
        val sessionId = UUID.randomUUID().toString().replace("-", "").take(12)
        when (event.name) {
            "bank" -> {
                sessions[sessionId] = Session(event.user.id, beneficiary, gift = false)
                event.hook.editOriginalEmbeds(bankAmountEmbed(beneficiary.name, false))
                    .setComponents(bankAmountRows(sessionId)).queue()
            }
            "napthe" -> {
                sessions[sessionId] = Session(event.user.id, beneficiary, gift = false)
                event.hook.editOriginalEmbeds(cardSelectionEmbed(beneficiary.name, false))
                    .setComponents(cardSelectionRows(sessionId, sessions[sessionId]!!)).queue()
            }
            "gift" -> {
                sessions[sessionId] = Session(event.user.id, beneficiary, gift = true)
                event.hook.editOriginalEmbeds(
                    EmbedBuilder().setColor(GIFT).setTitle("🎁 Quà tặng")
                        .setDescription("Chọn hình thức tặng cho **${beneficiary.name}**.")
                        .build()
                ).setComponents(ActionRow.of(
                    Button.primary("ez:gift_card:$sessionId", "Nạp thẻ tặng"),
                    Button.primary("ez:gift_bank:$sessionId", "Chuyển khoản tặng")
                )).queue()
            }
        }
    }

    override fun onStringSelectInteraction(event: StringSelectInteractionEvent) {
        val parts = event.componentId.split(':')
        if (parts.size != 3 || parts[0] != "ez") return
        val session = sessions[parts[2]] ?: return expired(event)
        if (session.ownerId != event.user.id) return forbidden(event)
        when (parts[1]) {
            "bank_amount" -> createBank(event, parts[2], event.values.first().toLong())
            "card_type" -> {
                session.cardType = CardType.fromString(event.values.first())
                event.editMessageEmbeds(cardSelectionEmbed(session.beneficiary.name, session.gift))
                    .setComponents(cardSelectionRows(parts[2], session)).queue()
            }
            "card_price" -> {
                session.price = event.values.first().toIntOrNull()
                event.editMessageEmbeds(cardSelectionEmbed(session.beneficiary.name, session.gift))
                    .setComponents(cardSelectionRows(parts[2], session)).queue()
            }
        }
    }

    override fun onButtonInteraction(event: ButtonInteractionEvent) {
        val parts = event.componentId.split(':')
        if (parts.size < 3 || parts[0] != "ez") return
        when (parts[1]) {
            "gift_card", "gift_bank" -> {
                val session = sessions[parts[2]] ?: return expired(event)
                if (session.ownerId != event.user.id) return forbidden(event)
                if (parts[1] == "gift_card") {
                    event.editMessageEmbeds(cardSelectionEmbed(session.beneficiary.name, true))
                        .setComponents(cardSelectionRows(parts[2], session)).queue()
                } else {
                    event.editMessageEmbeds(bankAmountEmbed(session.beneficiary.name, true))
                        .setComponents(bankAmountRows(parts[2])).queue()
                }
            }
            "bank_custom" -> {
                val session = sessions[parts[2]] ?: return expired(event)
                if (session.ownerId != event.user.id) return forbidden(event)
                val input = TextInput.create("amount", "Số tiền (VNĐ)", TextInputStyle.SHORT)
                    .setPlaceholder(mainConfig.minAmount.toString()).setRequired(true).setMinLength(4).setMaxLength(10).build()
                event.replyModal(Modal.create("ez:bank_modal:${parts[2]}", "Nhập số tiền").addActionRow(input).build()).queue()
            }
            "card_continue" -> {
                val session = sessions[parts[2]] ?: return expired(event)
                if (session.ownerId != event.user.id) return forbidden(event)
                if (session.cardType == null || session.price == null) {
                    event.reply("Hãy chọn đủ loại thẻ và mệnh giá.").setEphemeral(true).queue()
                    return
                }
                val seri = TextInput.create("seri", "Seri thẻ", TextInputStyle.SHORT)
                    .setRequired(true).setMinLength(4).setMaxLength(20).build()
                val pin = TextInput.create("pin", "Mã thẻ / PIN", TextInputStyle.SHORT)
                    .setRequired(true).setMinLength(4).setMaxLength(20).build()
                event.replyModal(Modal.create("ez:card_modal:${parts[2]}", "Nhập thông tin thẻ")
                    .addActionRow(seri).addActionRow(pin).build()).queue()
            }
            "bank_cancel" -> {
                if (parts.size != 4 || parts[3] != event.user.id) return forbidden(event)
                event.deferEdit().queue()
                val code = bankManager.cancelFromDiscord(parts[2].toLong(), event.user.id)
                event.hook.editOriginal("Kết quả hủy giao dịch: `$code`").setComponents(emptyList()).queue()
            }
            "bank_check" -> {
                if (parts.size != 4 || parts[3] != event.user.id) return forbidden(event)
                val txId = parts[2].toLongOrNull() ?: return forbidden(event)
                val existing = bankLogDAO.findById(txId)
                if (existing == null || existing.payerDiscordId != event.user.id) return forbidden(event)
                event.deferReply(true).queue()
                SchedulerUtils.runAsync {
                    bankManager.poll(waitIfRunning = true)
                    val updated = bankLogDAO.findById(txId) ?: existing
                    event.hook.editOriginal("Trạng thái giao dịch #${updated.id}: **${updated.status}**").queue()
                }
            }
        }
    }

    override fun onModalInteraction(event: ModalInteractionEvent) {
        val parts = event.modalId.split(':')
        if (parts.size != 3 || parts[0] != "ez") return
        val session = sessions[parts[2]] ?: return expired(event)
        if (session.ownerId != event.user.id) return forbidden(event)
        when (parts[1]) {
            "bank_modal" -> {
                val amount = event.value("amount").replace(".", "").replace(",", "").toLongOrNull()
                if (amount == null) event.reply("Số tiền không hợp lệ.").setEphemeral(true).queue()
                else createBank(event, parts[2], amount)
            }
            "card_modal" -> createCard(event, parts[2], event.value("seri"), event.value("pin"))
        }
    }

    private fun createBank(event: net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent, sessionId: String, amount: Long) {
        val session = sessions[sessionId] ?: return
        when (event) {
            is StringSelectInteractionEvent -> event.deferEdit().queue()
            is ModalInteractionEvent -> event.deferReply(true).queue()
        }
        val result = bankManager.createFromDiscord(
            session.beneficiary.uuid, session.beneficiary.name, session.ownerId,
            null, event.user.name, amount, event.id
        )
        if (!result.success || result.transaction == null) {
            interactionHook(event)?.editOriginal("Không thể tạo giao dịch: `${result.code}`")?.setComponents(emptyList())?.queue()
            return
        }
        sessions.remove(sessionId)
        val tx = result.transaction
        val desc = buildString {
            append("Quét QR bên dưới để thanh toán.\nBot sẽ tự động đối soát giao dịch.")
            result.checkoutUrl?.let { append("\n🔗 [Mở trang thanh toán]($it)") }
        }
        val embed = EmbedBuilder().setColor(if (session.gift) GIFT else INFO).setTitle("💳 Thanh toán")
            .setDescription(desc)
            .addField("Người thanh toán", "<@${session.ownerId}>", true)
            .addField("Tài khoản nhận", session.beneficiary.name, true)
            .addField("Số tiền", FormatUtils.formatVnd(tx.amount), true)
            .addField("Mã đơn hàng", tx.content, true)
            .addField("Hiệu lực", "${mainConfig.timeoutMinutes} phút", true)
            .setFooter("Giao dịch #${tx.id}")
            .setImage(result.qrUrl)
            .build()
        interactionHook(event)?.editOriginalEmbeds(embed)?.setComponents(ActionRow.of(
            Button.secondary("ez:bank_check:${tx.id}:${session.ownerId}", "Kiểm tra"),
            Button.danger("ez:bank_cancel:${tx.id}:${session.ownerId}", "Hủy")
        ))?.queue()
    }

    private fun createCard(event: ModalInteractionEvent, sessionId: String, seri: String, pin: String) {
        val session = sessions[sessionId] ?: return
        event.deferReply(true).queue()
        val result = cardManager.submitFromDiscord(
            session.beneficiary.uuid, session.beneficiary.name, session.ownerId,
            null, event.user.name, session.cardType!!, session.price!!, seri.trim(), pin.trim(), event.id
        )
        sessions.remove(sessionId)
        val message = if (result.success)
            "Đã nhận thẻ cho **${session.beneficiary.name}**. Giao dịch #${result.logId} đang được xử lý."
        else "Không thể nhận thẻ: `${result.code}`"
        event.hook.editOriginal(message).setComponents(emptyList()).queue()
    }

    private fun cardSelectionRows(sessionId: String, session: Session): List<ActionRow> {
        val types = CardType.entries.filter { it in mainConfig.enabledCardTypes }
        val typeMenu = StringSelectMenu.create("ez:card_type:$sessionId")
            .setPlaceholder(session.cardType?.display ?: "Chọn loại thẻ")
            .addOptions(types.map { SelectOption.of(it.display, it.name) })
            .build()
        val priceMenu = StringSelectMenu.create("ez:card_price:$sessionId")
            .setPlaceholder(session.price?.let { FormatUtils.formatVnd(it.toLong()) } ?: "Chọn mệnh giá")
            .addOptions(mainConfig.donateAmounts.keys.sorted().map {
                SelectOption.of(FormatUtils.formatVnd(it.toLong()), it.toString())
            }).build()
        return listOf(ActionRow.of(typeMenu), ActionRow.of(priceMenu), ActionRow.of(
            Button.success("ez:card_continue:$sessionId", "Tiếp tục")
                .withDisabled(session.cardType == null || session.price == null)
        ))
    }

    private fun cardSelectionEmbed(name: String, gift: Boolean): MessageEmbed =
        EmbedBuilder().setColor(if (gift) GIFT else INFO)
            .setTitle(if (gift) "🎁 Nạp thẻ tặng" else "🎫 Nạp thẻ")
            .setDescription("Tài khoản nhận: **$name**\nChọn loại thẻ và mệnh giá, sau đó bấm **Tiếp tục**.")
            .build()

    private fun bankAmountRows(sessionId: String): List<ActionRow> {
        val menu = StringSelectMenu.create("ez:bank_amount:$sessionId").setPlaceholder("Chọn số tiền")
            .addOptions(mainConfig.amountsGui.map {
                SelectOption.of(FormatUtils.formatVnd(it), it.toString())
            }).build()
        return listOf(ActionRow.of(menu), ActionRow.of(
            Button.secondary("ez:bank_custom:$sessionId", "Số tiền khác")
        ))
    }

    private fun bankAmountEmbed(name: String, gift: Boolean): MessageEmbed =
        EmbedBuilder().setColor(if (gift) GIFT else INFO)
            .setTitle(if (gift) "🎁 Chuyển khoản tặng" else "💳 Chuyển khoản")
            .setDescription("Tài khoản nhận: **$name**\nChọn số tiền muốn thanh toán.").build()

    private fun ModalInteractionEvent.value(id: String): String =
        getValue(id)?.asString?.trim().orEmpty()

    private fun interactionHook(event: net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent) = when (event) {
        is StringSelectInteractionEvent -> event.hook
        is ModalInteractionEvent -> event.hook
        else -> null
    }

    private fun expired(event: net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent) {
        when (event) {
            is StringSelectInteractionEvent -> event.reply("Phiên thao tác đã hết hạn, hãy chạy lại lệnh.").setEphemeral(true).queue()
            is ButtonInteractionEvent -> event.reply("Phiên thao tác đã hết hạn, hãy chạy lại lệnh.").setEphemeral(true).queue()
            is ModalInteractionEvent -> event.reply("Phiên thao tác đã hết hạn, hãy chạy lại lệnh.").setEphemeral(true).queue()
        }
    }

    private fun forbidden(event: net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent) {
        when (event) {
            is StringSelectInteractionEvent -> event.reply("Bạn không sở hữu thao tác này.").setEphemeral(true).queue()
            is ButtonInteractionEvent -> event.reply("Bạn không sở hữu thao tác này.").setEphemeral(true).queue()
            is ModalInteractionEvent -> event.reply("Bạn không sở hữu thao tác này.").setEphemeral(true).queue()
        }
    }

    private fun safeError(e: Exception): String =
        e.message?.replace(discordConfig.token, "***") ?: e.javaClass.simpleName

    companion object {
        private const val SESSION_TTL_MILLIS = 15L * 60L * 1000L
        private val INFO = Color(245, 185, 66)
        private val GIFT = Color(157, 78, 221)
        private val SUCCESS = Color(87, 242, 135)
    }
}
