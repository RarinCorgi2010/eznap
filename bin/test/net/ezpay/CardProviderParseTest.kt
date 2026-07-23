package net.ezpay

import net.ezpay.card.CardResult
import net.ezpay.providers.card.ChargingWsParser
import net.ezpay.providers.card.GameBankCP
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CardProviderParseTest {

    @Test
    fun `chargingws status 1 la SUCCESS voi realPrice`() {
        val result = ChargingWsParser.parse(
            """{ "status": 1, "message": "Thành công", "amount": 100000 }""", "req-1"
        )
        assertIs<CardResult.Success>(result)
        assertEquals(100000, result.realPrice)
    }

    @Test
    fun `chargingws uu tien field value hon amount`() {
        val result = ChargingWsParser.parse(
            """{ "status": 1, "value": 50000, "amount": 100000 }""", "req-1"
        )
        assertIs<CardResult.Success>(result)
        assertEquals(50000, result.realPrice)
    }

    @Test
    fun `chargingws status 99 la PENDING voi request_id tu API`() {
        val result = ChargingWsParser.parse(
            """{ "status": 99, "message": "Đang xử lý", "request_id": "abc-123" }""", "fallback"
        )
        assertIs<CardResult.Pending>(result)
        assertEquals("abc-123", result.requestId)
    }

    @Test
    fun `chargingws PENDING khong co request_id thi dung fallback`() {
        val result = ChargingWsParser.parse("""{ "status": 99 }""", "fallback-id")
        assertIs<CardResult.Pending>(result)
        assertEquals("fallback-id", result.requestId)
    }

    @Test
    fun `chargingws status khac la FAILED voi message`() {
        val result = ChargingWsParser.parse("""{ "status": 2, "message": "Thẻ sai" }""", "req")
        assertIs<CardResult.Failed>(result)
        assertEquals("Thẻ sai", result.message)
    }

    @Test
    fun `response null la FAILED khong throw`() {
        assertIs<CardResult.Failed>(ChargingWsParser.parse(null, "req"))
    }

    @Test
    fun `response HTML la FAILED khong throw`() {
        val result = ChargingWsParser.parse("<html><body>502 Bad Gateway</body></html>", "req")
        assertIs<CardResult.Failed>(result)
        assertTrue(result.message.contains("chưa bị trừ"))
    }

    @Test
    fun `response JSON thieu status la FAILED`() {
        assertIs<CardResult.Failed>(ChargingWsParser.parse("""{ "foo": "bar" }""", "req"))
    }

    @Test
    fun `gamebank status string SUCCESS`() {
        val result = GameBankCP.parseGameBank(
            """{ "status": "SUCCESS", "amount": 20000 }""", "req"
        )
        assertIs<CardResult.Success>(result)
        assertEquals(20000, result.realPrice)
    }

    @Test
    fun `gamebank status string PENDING`() {
        val result = GameBankCP.parseGameBank(
            """{ "status": "PENDING", "transaction_id": "gb-9" }""", "req"
        )
        assertIs<CardResult.Pending>(result)
        assertEquals("gb-9", result.requestId)
    }

    @Test
    fun `gamebank status so fallback ve chuan chargingws`() {
        val result = GameBankCP.parseGameBank("""{ "status": 1, "amount": 10000 }""", "req")
        assertIs<CardResult.Success>(result)
    }

    @Test
    fun `gamebank malformed la FAILED`() {
        assertIs<CardResult.Failed>(GameBankCP.parseGameBank("not json at all", "req"))
    }
}
