package net.ezpay.commands

import net.ezpay.config.Language
import net.ezpay.database.BankLogDAO
import net.ezpay.database.CardLogDAO
import net.ezpay.utils.FormatUtils
import net.ezpay.utils.SchedulerUtils
import org.bukkit.Bukkit
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * /lichsunap — 10 giao dịch gần nhất (thẻ + bank gộp, mới nhất trước).
 */
class LichSuCmd(
    private val language: Language,
    private val cardLogDAO: CardLogDAO,
    private val bankLogDAO: BankLogDAO
) : CommandExecutor {

    private val dateFmt = SimpleDateFormat("dd/MM HH:mm", Locale.US)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        if (sender !is Player) {
            sender.sendMessage(language.msg("general.player-only"))
            return true
        }
        val uuid = sender.uniqueId
        SchedulerUtils.runAsync {
            data class Entry(val time: Long, val line: String)

            val cards = cardLogDAO.history(uuid, 0, 10).map { row ->
                Entry(
                    row.createdAt?.time ?: 0L,
                    language.raw("history.card-entry",
                        "time" to dateFmt.format(row.createdAt ?: java.util.Date(0)),
                        "type" to row.cardType,
                        "price" to FormatUtils.formatVnd(row.cardPrice.toLong()),
                        "status" to statusDisplay(row.status),
                        "point" to row.pointGiven)
                )
            }
            val banks = bankLogDAO.history(uuid, 0, 10).map { tx ->
                Entry(
                    tx.createdAtMillis,
                    language.raw("history.bank-entry",
                        "time" to dateFmt.format(java.util.Date(tx.createdAtMillis)),
                        "amount" to FormatUtils.formatVnd(tx.amount),
                        "status" to statusDisplay(tx.status),
                        "point" to tx.pointGiven)
                )
            }
            val merged = (cards + banks).sortedByDescending { it.time }.take(10)

            SchedulerUtils.runSync {
                val p = Bukkit.getPlayer(uuid) ?: return@runSync
                p.sendMessage(language.msg("history.header"))
                if (merged.isEmpty()) {
                    language.send(p, "history.empty")
                } else {
                    merged.forEach { p.sendMessage(it.line) }
                }
            }
        }
        return true
    }

    private fun statusDisplay(status: String): String = language.raw("status.${status.lowercase()}")
}
