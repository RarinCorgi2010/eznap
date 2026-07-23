package net.ezpay

import net.ezpay.bank.ContentGenerator
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContentGeneratorTest {

    @Test
    fun `content dung format prefix cong 7 ky tu`() {
        val content = ContentGenerator.generate("NAP")
        assertTrue(Regex("^NAP[A-Z2-9]{7}$").matches(content), "Content sai format: $content")
    }

    @Test
    fun `khong chua ky tu de nham 0 1 I O`() {
        repeat(200) {
            val body = ContentGenerator.generate("X").removePrefix("X")
            assertTrue(body.none { it in "01IO" }, "Chua ky tu de nham: $body")
        }
    }

    @Test
    fun `1000 content lien tiep khong trung nhau`() {
        val seen = HashSet<String>()
        repeat(1000) {
            assertTrue(seen.add(ContentGenerator.generate("NAP")), "Sinh content trung!")
        }
    }

    @Test
    fun `generateUnique sinh lai khi content dau tien bi trung`() {
        var firstCandidate: String? = null
        val result = ContentGenerator.generateUnique("NAP") { candidate ->
            if (firstCandidate == null) {
                firstCandidate = candidate
                true // gia vo "da ton tai trong DB" de ep sinh lai
            } else false
        }
        assertTrue(result.startsWith("NAP"))
        assertTrue(result != firstCandidate, "Phai sinh content khac khi bi trung")
    }

    @Test
    fun `generateUnique khi luon trung van tra ve ket qua co timestamp`() {
        val result = ContentGenerator.generateUnique("NAP") { true }
        assertTrue(result.startsWith("NAP"))
        assertTrue(result.length > 10)
    }
}
