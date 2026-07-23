package net.ezpay

import net.ezpay.bank.QRCodeUtil
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrPixelTest {

    /** Vẽ ma trận QR giả lập ra ảnh: moduleSize px/module + quiet zone trắng. */
    private fun renderMatrix(matrix: Array<BooleanArray>, moduleSize: Int, quietPx: Int): BufferedImage {
        val size = matrix.size * moduleSize + quietPx * 2
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, size, size)
        g.color = java.awt.Color.BLACK
        for (y in matrix.indices) for (x in matrix.indices) {
            if (matrix[y][x]) {
                g.fillRect(quietPx + x * moduleSize, quietPx + y * moduleSize, moduleSize, moduleSize)
            }
        }
        g.dispose()
        return img
    }

    /** Ma trận 25x25 với finder pattern 7x7 ở 3 góc như QR thật. */
    private fun sampleMatrix(): Array<BooleanArray> {
        val n = 25
        val m = Array(n) { BooleanArray(n) }
        fun finder(ox: Int, oy: Int) {
            for (y in 0 until 7) for (x in 0 until 7) {
                val ring = y == 0 || y == 6 || x == 0 || x == 6
                val core = y in 2..4 && x in 2..4
                m[oy + y][ox + x] = ring || core
            }
        }
        finder(0, 0)
        finder(n - 7, 0)
        finder(0, n - 7)
        // Dữ liệu giả ở giữa
        for (i in 9 until 16) m[12][i] = i % 2 == 0
        return m
    }

    @Test
    fun `trich ma tran dung kich thuoc va noi dung`() {
        val original = sampleMatrix()
        val img = renderMatrix(original, moduleSize = 12, quietPx = 48)
        val extracted = QRCodeUtil.extractQrMatrix(img)
        assertNotNull(extracted)
        assertEquals(original.size, extracted.size)
        for (y in original.indices) {
            for (x in original.indices) {
                assertEquals(original[y][x], extracted[y][x], "Sai module tại ($x,$y)")
            }
        }
    }

    @Test
    fun `anh trang tron tra null`() {
        val img = BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB).also {
            val g = it.createGraphics()
            g.color = java.awt.Color.WHITE
            g.fillRect(0, 0, 100, 100)
            g.dispose()
        }
        assertNull(QRCodeUtil.extractQrMatrix(img))
    }

    @Test
    fun `pixel text dung so dong va co quiet zone trang`() {
        val matrix = sampleMatrix()
        val text = QRCodeUtil.buildQrPixelText(matrix, quiet = 2)
        val lines = text.split("\n")
        assertEquals(matrix.size + 4, lines.size)
        // Dòng đầu (quiet zone) phải toàn trắng
        assertTrue(lines[0].startsWith("§f"))
        assertTrue(!lines[0].contains("§0"))
        // Mỗi dòng có đúng size+4 ký tự █ (bỏ mã màu)
        val blocks = lines[0].replace(Regex("§."), "")
        assertEquals(matrix.size + 4, blocks.length)
        assertTrue(blocks.all { it == '█' })
    }
}
