package net.ezpay

import net.ezpay.utils.FormatUtils
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FormatUtilsTest {

    @Test
    fun `formatVnd dung dinh dang Viet Nam`() {
        assertEquals("1.250.000đ", FormatUtils.formatVnd(1_250_000))
        assertEquals("10.000đ", FormatUtils.formatVnd(10_000))
        assertEquals("500đ", FormatUtils.formatVnd(500))
    }

    @Test
    fun `normalize bo dau uppercase gop khoang trang`() {
        assertEquals("NAP ABC123", FormatUtils.normalize("  nạp   abc123 "))
        assertEquals("NGUYEN VAN DUNG", FormatUtils.normalize("Nguyễn Văn Dũng"))
    }

    @Test
    fun `normalize dung cho match noi dung bank`() {
        // Bank thuong them prefix/suffix quanh noi dung goc — match bang contains sau normalize
        val bankContent = "MBVCB.123456.napabc1234.CT tu 0123 den 9876"
        val ourContent = "NAPABC1234"
        assertTrue(FormatUtils.normalize(bankContent).contains(FormatUtils.normalize(ourContent)))
    }

    @Test
    fun `normalize khong match noi dung khac`() {
        assertTrue(!FormatUtils.normalize("MBVCB.1.NAPXYZ9999.CT").contains(FormatUtils.normalize("NAPABC1234")))
    }

    @Test
    fun `maskSecret chi hien 4 ky tu cuoi`() {
        assertEquals("********3456", FormatUtils.maskSecret("123456783456"))
        assertEquals("****", FormatUtils.maskSecret("abc"))
    }

    @Test
    fun `parseColor ma mau thuong`() {
        assertEquals("§aXin chao§r", FormatUtils.parseColor("&aXin chao&r"))
    }

    @Test
    fun `parseColor hex RRGGBB`() {
        assertEquals("§x§f§f§0§0§0§0Do", FormatUtils.parseColor("&#FF0000Do"))
    }

    @Test
    fun `parseAmount xu ly moi dinh dang`() {
        assertEquals(50000L, FormatUtils.parseAmount("50000"))
        assertEquals(50000L, FormatUtils.parseAmount("50000.00"))
        assertEquals(50000L, FormatUtils.parseAmount("50,000"))
        assertEquals(50000L, FormatUtils.parseAmount("50.000"))
        assertEquals(1250000L, FormatUtils.parseAmount("1.250.000"))
        assertEquals(0L, FormatUtils.parseAmount("abc"))
    }

    @Test
    fun `md5 lowercase hex nhu chuan sign TheSieuRe`() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", FormatUtils.md5("abc"))
    }
}
