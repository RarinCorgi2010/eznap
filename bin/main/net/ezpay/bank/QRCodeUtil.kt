package net.ezpay.bank

import net.ezpay.config.MainConfig
import net.ezpay.providers.bank.BankOrderDetails
import net.ezpay.utils.HttpUtils
import net.ezpay.utils.SchedulerUtils
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.MapMeta
import org.bukkit.map.MapCanvas
import org.bukkit.map.MapRenderer
import org.bukkit.map.MapView
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO

/**
 * Sinh URL img.vietqr.io và hiển thị QR cho player theo 2 chế độ:
 * - map: đưa map item vào offhand/túi đồ (gắn tag PDC để thu hồi + khóa)
 * - hologram: BẢNG QR nổi trước mặt player (panel nền xanh đậm + tiêu đề + QR +
 *   thông tin giao dịch), chỉ mình player thấy, tự xóa khi giao dịch kết thúc
 */
object QRCodeUtil {

    private fun contentKey(): NamespacedKey = NamespacedKey(SchedulerUtils.plugin, "qr_content")

    private class HoloRef(
        val content: String,
        val displays: List<Display>,
        val followTask: SchedulerUtils.CancellableTask?
    )

    /** owner uuid -> các bảng QR đang hiển thị. */
    private val holograms = ConcurrentHashMap<UUID, CopyOnWriteArrayList<HoloRef>>()

    private val legacy = LegacyComponentSerializer.legacySection()

    fun buildUrl(
        config: MainConfig,
        amount: Long,
        content: String,
        order: BankOrderDetails? = null
    ): String {
        val bankCode = order?.bankCode ?: config.bankCode
        val accountNumber = order?.accountNumber ?: config.accountNumber
        val accountName = order?.accountName ?: config.accountName
        val addInfo = order?.content ?: content
        return "https://img.vietqr.io/image/$bankCode-$accountNumber-qr_only.png" +
            "?amount=$amount" +
            "&addInfo=${HttpUtils.enc(addInfo)}" +
            "&accountName=${HttpUtils.enc(accountName)}"
    }

    /**
     * Tải ảnh QR (async) rồi hiển thị theo qr-mode trong config:
     * map item, hologram, hoặc cả hai.
     */
    fun deliver(
        config: MainConfig,
        playerUuid: UUID,
        amount: Long,
        content: String,
        fullMessage: String? = null,
        holoMessage: String? = null,
        boardText: String? = null,
        order: BankOrderDetails? = null
    ) {
        val bedrock = net.ezpay.utils.BedrockSupport.isBedrock(playerUuid)
        val giveMap = config.qrGiveMap || (bedrock && config.qrHologram)
        val showBoard = config.qrHologram && !bedrock
        if (!giveMap && !showBoard) return

        val url = buildUrl(config, amount, content, order)
        SchedulerUtils.runAsync {
            val bytes = HttpUtils.downloadBytes(url) ?: return@runAsync
            var matrix: Array<BooleanArray>? = null
            var image: BufferedImage? = null

            // 1. Kiểm tra nếu VietQR trả về định dạng SVG (chuẩn mới của VietQR CDN)
            if (bytes.size > 8 && bytes[0] == '<'.code.toByte()) {
                val svgText = String(bytes, Charsets.UTF_8)
                matrix = parseSvgMatrix(svgText)
                if (matrix != null) {
                    image = renderMatrixToImage(matrix, 256)
                }
            }

            // 2. Fallback nếu là file ảnh Raster (PNG/JPG chuẩn)
            if (image == null) {
                image = try {
                    ImageIO.read(ByteArrayInputStream(bytes))
                } catch (e: Exception) {
                    null
                }
            }
            if (image == null) return@runAsync
            if (matrix == null) {
                matrix = extractQrMatrix(image)
            }

            val scaled = toMapImage(image)
            val qrPixelText = if (showBoard && config.qrBoardStyle == "text" && matrix != null) {
                buildQrPixelText(matrix)
            } else null
            SchedulerUtils.runAtPlayer(playerUuid) { player ->
                removeQrMapsNow(player, null)
                removeHolograms(player.uniqueId, null)
                val mapItem = buildMapItem(player, scaled, content)
                if (giveMap) giveToInventory(player, mapItem, fullMessage)
                if (showBoard) {
                    spawnQrBoard(player, mapItem, qrPixelText, content, boardText,
                        config.timeoutMinutes * 60L * 20L)
                    holoMessage?.let { player.sendMessage(it) }
                }
            }
        }
    }

    // ---------- QR dạng pixel ký tự ----------

    /**
     * Trích ma trận module đen/trắng từ ảnh QR: tìm bounding box vùng đen,
     * đo cạnh finder pattern (7 module) để suy ra kích thước module,
     * rồi lấy mẫu tâm từng module. Trả null nếu ảnh không giống QR.
     */

    fun parseSvgMatrix(svg: String): Array<BooleanArray>? {
        val idx = svg.indexOf("<path")
        if (idx == -1) return null
        val dIdx = svg.indexOf("d=\"", idx)
        if (dIdx == -1) return null
        val end = svg.indexOf("\"", dIdx + 3)
        if (end == -1) return null
        val path = svg.substring(dIdx + 3, end)

        val m = java.util.regex.Pattern.compile("M(\\d+)\\s+(\\d+)h(\\d+)").matcher(path)
        var maxY = -1
        val runs = java.util.ArrayList<IntArray>()
        while (m.find()) {
            val x = m.group(1).toInt()
            val y = m.group(2).toInt()
            val w = m.group(3).toInt()
            runs.add(intArrayOf(x, y, w))
            if (y > maxY) maxY = y
        }
        if (maxY < 10) return null
        val size = maxY + 1
        val matrix = Array(size) { BooleanArray(size) }
        for (r in runs) {
            val x = r[0]; val y = r[1]; val w = r[2]
            for (dx in 0 until w) {
                if (x + dx < size && y < size) {
                    matrix[y][x + dx] = true
                }
            }
        }
        return matrix
    }

    fun renderMatrixToImage(matrix: Array<BooleanArray>, targetSize: Int = 256): BufferedImage {
        val n = matrix.size
        val quiet = 2
        val total = n + quiet * 2
        val scale = Math.max(1, targetSize / total)
        val imgSize = total * scale

        val img = BufferedImage(imgSize, imgSize, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, imgSize, imgSize)
        g.color = java.awt.Color.BLACK

        for (y in 0 until n) {
            for (x in 0 until n) {
                if (matrix[y][x]) {
                    g.fillRect((x + quiet) * scale, (y + quiet) * scale, scale, scale)
                }
            }
        }
        g.dispose()
        return img
    }

    fun extractQrMatrix(img: BufferedImage): Array<BooleanArray>? {
        fun dark(x: Int, y: Int): Boolean {
            val rgb = img.getRGB(x, y)
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return (r + g + b) / 3 < 128
        }

        var minX = img.width; var minY = img.height; var maxX = -1; var maxY = -1
        for (y in 0 until img.height) {
            for (x in 0 until img.width) {
                if (dark(x, y)) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0 || maxX - minX < 20) return null

        // Hàng đầu tiên của QR bắt đầu bằng finder pattern: run đen đầu = đúng 7 module
        var run = 0
        var x = minX
        while (x <= maxX && dark(x, minY)) { run++; x++ }
        if (run < 7) return null
        val bbW = maxX - minX + 1
        val estimated = Math.round(bbW / (run / 7.0)).toInt()
        // QR chỉ có kích thước 21 + 4k — chốt về kích thước hợp lệ gần nhất
        // rồi tính lại module size chính xác, tránh trôi mẫu tích lũy ở mép
        val k = Math.round((estimated - 21) / 4.0).toInt()
        val modules = (21 + 4 * k).coerceIn(21, 177)
        if (Math.abs(modules - estimated) > 2) return null
        val moduleSize = bbW.toDouble() / modules

        // Mỗi module lấy 5 điểm quanh tâm, biểu quyết đa số — chống nhiễu/anti-alias
        fun sampleDark(mx: Int, my: Int): Boolean {
            val cx = minX + (mx + 0.5) * moduleSize
            val cy = minY + (my + 0.5) * moduleSize
            val d = moduleSize / 4.0
            var darkVotes = 0
            for ((ox, oy) in arrayOf(0.0 to 0.0, -d to 0.0, d to 0.0, 0.0 to -d, 0.0 to d)) {
                val px = (cx + ox).toInt().coerceIn(minX, maxX)
                val py = (cy + oy).toInt().coerceIn(minY, maxY)
                if (dark(px, py)) darkVotes++
            }
            return darkVotes >= 3
        }

        return Array(modules) { my -> BooleanArray(modules) { mx -> sampleDark(mx, my) } }
    }

    /**
     * Ma trận → text: mỗi module 1 ký tự █ (§0 đen / §f trắng), kèm quiet zone 2 module.
     * Nền TextDisplay trắng đặc sẽ lấp khe hở giữa các glyph nên QR liền mạch.
     */
    fun buildQrPixelText(matrix: Array<BooleanArray>, quiet: Int = 2): String {
        val size = matrix.size + quiet * 2
        val sb = StringBuilder(size * (size + 4))
        for (y in 0 until size) {
            if (y > 0) sb.append('\n')
            var lastColor = ' '
            for (xx in 0 until size) {
                val isDark = y in quiet until size - quiet &&
                    xx in quiet until size - quiet &&
                    matrix[y - quiet][xx - quiet]
                val color = if (isDark) '0' else 'f'
                if (color != lastColor) {
                    sb.append('§').append(color)
                    lastColor = color
                }
                sb.append('█')
            }
        }
        return sb.toString()
    }

    // ---------- Map item ----------

    /** Item này có phải map QR do EzPay phát không. */
    fun isQrMap(item: ItemStack?): Boolean {
        if (item == null || item.type != Material.FILLED_MAP) return false
        return item.itemMeta?.persistentDataContainer
            ?.has(contentKey(), PersistentDataType.STRING) == true
    }

    /**
     * Thu hồi map QR (túi đồ, offhand, con trỏ chuột) VÀ hologram QR của player.
     * [content] = null → xóa tất cả; khác null → chỉ xóa của giao dịch đó.
     * Gọi được từ mọi thread.
     */
    fun removeQrMaps(playerUuid: UUID, content: String? = null) {
        removeHolograms(playerUuid, content)
        SchedulerUtils.runAtPlayer(playerUuid) { player -> removeQrMapsNow(player, content) }
    }

    /** PHẢI gọi trên thread hợp lệ với player (region thread trên Folia). */
    fun removeQrMapsNow(player: Player, content: String? = null) {
        val key = contentKey()

        fun matches(item: ItemStack?): Boolean {
            if (item == null || item.type != Material.FILLED_MAP) return false
            val tag = item.itemMeta?.persistentDataContainer
                ?.get(key, PersistentDataType.STRING) ?: return false
            return content == null || tag == content
        }

        val inv = player.inventory
        for (slot in 0 until inv.size) {
            if (matches(inv.getItem(slot))) inv.setItem(slot, null)
        }
        if (matches(inv.itemInOffHand)) inv.setItemInOffHand(null)
        if (matches(player.itemOnCursor)) player.setItemOnCursor(null)
    }

    private fun buildMapItem(player: Player, image: BufferedImage, content: String): ItemStack {
        val view: MapView = Bukkit.createMap(player.world)
        view.renderers.toList().forEach { view.removeRenderer(it) }
        view.addRenderer(object : MapRenderer() {
            private var rendered = false
            override fun render(map: MapView, canvas: MapCanvas, p: Player) {
                if (rendered) return
                canvas.drawImage(0, 0, image)
                rendered = true
            }
        })

        val item = ItemStack(Material.FILLED_MAP)
        val meta = item.itemMeta as MapMeta
        meta.mapView = view
        meta.setDisplayName("§aǫʀ ᴄʜᴜʏểɴ ᴋʜᴏảɴ §7(quét bằng app ngân hàng)")
        meta.persistentDataContainer.set(contentKey(), PersistentDataType.STRING, content)
        item.itemMeta = meta
        return item
    }

    private fun giveToInventory(player: Player, item: ItemStack, fullMessage: String?) {
        if (player.inventory.itemInOffHand.type == Material.AIR) {
            player.inventory.setItemInOffHand(item)
        } else {
            val leftover = player.inventory.addItem(item)
            if (leftover.isNotEmpty()) {
                // KHÔNG drop xuống đất — QR rơi ra người khác nhặt được sẽ bị lợi dụng
                fullMessage?.let { player.sendMessage(it) }
            }
        }
    }

    // ---------- Bảng QR nổi (chỉ chủ giao dịch thấy, bám theo tầm mắt) ----------

    private const val BOARD_DISTANCE = 0.75   // khoảng cách bảng trước mắt (block)
    private const val PANEL_SCALE = 0.55f     // cỡ chữ panel — "kích thước vừa"
    private const val QR_SCALE = 0.85f        // cỡ QR kiểu map (block)
    // Lưu ý: QR pixel cao hơn bề ngang ~11% (dòng 10px, ký tự 9px) — chỉnh size phải tính cả chiều cao
    private const val QR_TEXT_SIZE = 0.66     // bề ngang QR kiểu pixel ký tự (block)
    private const val QR_LIFT = 0.275         // đẩy QR lên trên tâm bảng — vùng trống nằm cao hơn phần thông tin
    private const val PANEL_GAP = 0.03        // khe hở QR ↔ panel — càng nhỏ QR càng "dính" vào bảng
    private const val LINE_HEIGHT = 0.25      // chiều cao 1 dòng TextDisplay ở scale 1

    /**
     * Dựng bảng thanh toán bám theo tầm mắt player: panel nền xanh đậm
     * (tiêu đề + thông tin) với QR căn giữa. QR ưu tiên dạng pixel ký tự
     * ([qrPixelText] != null); fallback map display. PHẢI gọi trên region thread của player.
     */
    private fun spawnQrBoard(
        player: Player,
        mapItem: ItemStack,
        qrPixelText: String?,
        content: String,
        boardText: String?,
        durationTicks: Long
    ) {
        // TextDisplay vẽ chữ HƯỚNG LÊN từ điểm neo → neo panel thấp hơn tầm mắt
        // nửa chiều cao để tâm panel (và QR) nằm đúng tầm mắt
        val lineCount = (boardText ?: "").split("\n").size.coerceAtLeast(1)
        val panelHeight = lineCount * LINE_HEIGHT * PANEL_SCALE

        // QR text: tính scale theo QR_TEXT_SIZE; TextDisplay neo đáy nên hạ nửa chiều cao
        val qrLineCount = qrPixelText?.let { it.split("\n").size } ?: 0
        val qrTextScale = if (qrLineCount > 0) (QR_TEXT_SIZE / (qrLineCount * 9.0 * 0.025)).toFloat() else 0f
        val qrTextHeight = qrLineCount * LINE_HEIGHT * qrTextScale

        /**
         * Bảng xoay VUÔNG GÓC với hướng nhìn cả chiều dọc (bám pitch camera, kẹp ±60°)
         * — QR luôn phẳng chính diện trên màn hình, không méo hình thang → dễ quét hơn hẳn.
         * [liftAlongUp] tính theo trục "lên" cục bộ của bảng (không phải trục Y thế giới).
         */
        fun boardLoc(distance: Double, liftAlongUp: Double, shiftRight: Double = 0.0): org.bukkit.Location {
            val yawDeg = player.location.yaw.toDouble()
            val pitchDeg = player.location.pitch.toDouble().coerceIn(-60.0, 60.0)
            val yawRad = Math.toRadians(yawDeg)
            val pitchRad = Math.toRadians(pitchDeg)
            // Vector hướng nhìn (công thức Minecraft) với pitch đã kẹp
            val dir = org.bukkit.util.Vector(
                -Math.sin(yawRad) * Math.cos(pitchRad),
                -Math.sin(pitchRad),
                Math.cos(yawRad) * Math.cos(pitchRad)
            )
            val right = dir.clone().crossProduct(org.bukkit.util.Vector(0, 1, 0)).normalize()
            val up = right.clone().crossProduct(dir).normalize()
            return player.eyeLocation.clone()
                .add(dir.multiply(distance))
                .add(up.multiply(liftAlongUp))
                .add(right.multiply(shiftRight))
                .apply {
                    yaw = (yawDeg + 180.0).toFloat()
                    pitch = (-pitchDeg).toFloat()
                }
        }

        fun panelLoc() = boardLoc(BOARD_DISTANCE + PANEL_GAP, -panelHeight / 2)

        val qrBaseLift = QR_LIFT - (if (qrPixelText != null) qrTextHeight / 2 else 0.0)

        fun qrLoc() = boardLoc(BOARD_DISTANCE, qrBaseLift)

        val spawned = mutableListOf<Display>()

        var panel: TextDisplay? = null
        if (!boardText.isNullOrBlank()) {
            panel = player.world.spawn(panelLoc(), TextDisplay::class.java) { t ->
                t.text(legacy.deserialize(boardText))
                t.backgroundColor = Color.fromARGB(215, 8, 22, 54) // xanh navy đậm như khung Status
                t.alignment = TextDisplay.TextAlignment.CENTER
                t.lineWidth = 170
                t.isSeeThrough = false
                t.isShadowed = false
                t.isPersistent = false
                t.brightness = Display.Brightness(15, 15)
                t.teleportDuration = 2 // nội suy mượt khi bám theo player
                t.transformation = Transformation(
                    Vector3f(0f, 0f, 0f), Quaternionf(),
                    Vector3f(PANEL_SCALE, PANEL_SCALE, PANEL_SCALE), Quaternionf()
                )
            }
            spawned += panel
        }

        // Vị trí các lớp QR pixel: lớp phủ dịch theo trục cục bộ của bảng để lấp khe font
        // (1 pixel chữ = 0.025 block * scale). Lớp phủ nhích nhẹ về phía player chống z-fight.
        fun qrLayerLoc(depthOffset: Double, downPx: Double, rightPx: Double) = boardLoc(
            BOARD_DISTANCE - depthOffset,
            qrBaseLift - downPx * 0.025 * qrTextScale,
            rightPx * 0.025 * qrTextScale
        )

        val qrLayers = mutableListOf<Pair<Display, () -> org.bukkit.Location>>()

        val qr: Display = if (qrPixelText != null) {
            fun spawnQrLayer(
                depthOffset: Double, downPx: Double, rightPx: Double, withBackground: Boolean
            ): TextDisplay = player.world.spawn(
                qrLayerLoc(depthOffset, downPx, rightPx), TextDisplay::class.java
            ) { t ->
                t.text(legacy.deserialize(qrPixelText))
                // Chỉ lớp gốc có nền trắng (quiet zone); lớp phủ trong suốt, chỉ vẽ glyph
                t.backgroundColor = if (withBackground) Color.WHITE else Color.fromARGB(0, 0, 0, 0)
                t.alignment = TextDisplay.TextAlignment.CENTER
                t.lineWidth = 10000 // không cho wrap dòng — vỡ lưới QR là hỏng
                t.isSeeThrough = false
                t.isShadowed = false // bóng chữ tạo pixel xám ma — phá QR
                t.isPersistent = false
                t.teleportDuration = 2
                t.brightness = Display.Brightness(15, 15)
                t.transformation = Transformation(
                    Vector3f(0f, 0f, 0f), Quaternionf(),
                    Vector3f(qrTextScale, qrTextScale, qrTextScale), Quaternionf()
                )
            }
            // 3 lớp chồng: gốc + phủ khe ngang (glyph 8px/dòng 10px → dịch xuống 2px)
            // + phủ khe dọc (glyph 8px/bước 9px → dịch ngang 1px). Module liền khối, dễ quét.
            val base = spawnQrLayer(0.0, 0.0, 0.0, true)
            val fillRows = spawnQrLayer(0.002, 2.0, 0.0, false)
            val fillCols = spawnQrLayer(0.004, 0.0, 1.0, false)
            qrLayers += base to { qrLayerLoc(0.0, 0.0, 0.0) }
            qrLayers += fillRows to { qrLayerLoc(0.002, 2.0, 0.0) }
            qrLayers += fillCols to { qrLayerLoc(0.004, 0.0, 1.0) }
            spawned += fillRows
            spawned += fillCols
            base
        } else {
            val display = player.world.spawn(qrLoc(), ItemDisplay::class.java) { d ->
                d.setItemStack(mapItem)
                d.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.FIXED
                d.isPersistent = false // không lưu vào world — restart là sạch
                d.teleportDuration = 2
                d.transformation = Transformation(
                    Vector3f(0f, 0f, 0f), Quaternionf(),
                    Vector3f(QR_SCALE, QR_SCALE, QR_SCALE), Quaternionf()
                )
                d.brightness = Display.Brightness(15, 15) // luôn sáng rõ để quét ban đêm
            }
            // Map trong ItemDisplay không được server tự gửi pixel → chủ động sendMap
            val mapView = (mapItem.itemMeta as? MapMeta)?.mapView
            if (mapView != null) {
                player.sendMap(mapView)
                SchedulerUtils.runSyncLater(20L) {
                    SchedulerUtils.runAtPlayer(player.uniqueId) { p -> p.sendMap(mapView) }
                }
            }
            display
        }
        spawned += qr

        // Chỉ chủ giao dịch nhìn thấy — người khác quét hộ sẽ mất tiền oan
        for (other in Bukkit.getOnlinePlayers()) {
            if (other.uniqueId != player.uniqueId) {
                SchedulerUtils.runAtEntity(other) {
                    spawned.forEach { other.hideEntity(SchedulerUtils.plugin, it) }
                }
            }
        }

        // Bám theo tầm mắt: cập nhật vị trí mỗi 2 tick (teleportDuration nội suy cho mượt)
        val ownerUuid = player.uniqueId
        val followTask = SchedulerUtils.runAtEntityRepeat(player, 2L, 2L) {
            if (!player.isOnline || !qr.isValid) {
                removeHolograms(ownerUuid, content)
                return@runAtEntityRepeat
            }
            panel?.teleportAsync(panelLoc())
            if (qrLayers.isNotEmpty()) {
                qrLayers.forEach { (display, loc) -> display.teleportAsync(loc()) }
            } else {
                qr.teleportAsync(qrLoc())
            }
        }

        holograms.computeIfAbsent(ownerUuid) { CopyOnWriteArrayList() }
            .add(HoloRef(content, spawned, followTask))

        SchedulerUtils.runSyncLater(durationTicks) { removeHolograms(ownerUuid, content) }
    }

    /** Xóa bảng QR của player. Gọi được từ mọi thread, kể cả khi player offline. */
    fun removeHolograms(ownerUuid: UUID, content: String? = null) {
        val list = holograms[ownerUuid] ?: return
        val targets = list.filter { content == null || it.content == content }
        targets.forEach { ref ->
            list.remove(ref)
            ref.followTask?.cancel()
            ref.displays.forEach { display ->
                SchedulerUtils.runAtEntity(display) { display.remove() }
            }
        }
        if (list.isEmpty()) holograms.remove(ownerUuid)
    }

    /** Ẩn mọi bảng QR đang tồn tại khỏi player mới vào (chống nhìn thấy QR người khác). */
    fun hideAllFrom(viewer: Player) {
        val refs = holograms.values.flatten()
        if (refs.isEmpty()) return
        SchedulerUtils.runAtEntity(viewer) {
            refs.forEach { ref ->
                ref.displays.forEach { display ->
                    if (display.isValid) viewer.hideEntity(SchedulerUtils.plugin, display)
                }
            }
        }
    }

    private fun toMapImage(src: BufferedImage): BufferedImage {
        val out = BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, 128, 128)
        g.drawImage(src.getScaledInstance(128, 128, Image.SCALE_SMOOTH), 0, 0, null)
        g.dispose()
        return out
    }
}
