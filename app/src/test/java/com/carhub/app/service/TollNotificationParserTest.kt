package com.carhub.app.service

import com.carhub.app.data.model.TollOtherCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TollNotificationParserTest {

    @Test
    fun `parses M-Pass top-up notification with exact prefix and amount`() {
        val parsed = TollNotificationParser.parse(
            packageName = "th.co.doh.mpass",
            title = "M-Pass แจ้งเตือนเติมเงิน",
            text = "คุณได้เติมเงินเข้าบัตร M-Pass จำนวน 1,000.00 บาท เรียบร้อยแล้ว",
        )
        assertNotNull(parsed)
        assertEquals(TollOtherCategory.M_PASS, parsed!!.category)
        assertTrue(parsed.isTopUp)
        assertTrue(parsed.title.startsWith("[M-Pass เติมเงิน]"))
        assertEquals(1000.0, parsed.amount, 0.001)
    }

    @Test
    fun `parses Krungthai M-Pass toll passage notification`() {
        val parsed = TollNotificationParser.parse(
            packageName = "ktbcs.netbank",
            title = "Krungthai NEXT",
            text = "หักค่าผ่านทางมอเตอร์เวย์ ด่านลาดกระบัง จำนวน ฿30.00",
        )
        assertNotNull(parsed)
        assertEquals(TollOtherCategory.M_PASS, parsed!!.category)
        assertFalse(parsed.isTopUp)
        assertTrue(parsed.title.startsWith("[M-Pass ผ่านด่าน]"))
        assertEquals(30.0, parsed.amount, 0.001)
    }

    @Test
    fun `parses Easy Pass and M-Flow toll passages`() {
        val easy = TollNotificationParser.parse(
            packageName = "com.exat.easypass",
            title = "EXAT Easy Pass",
            text = "ผ่านด่านอโศก 50 บาท",
        )
        assertNotNull(easy)
        assertEquals(TollOtherCategory.EASY_PASS, easy!!.category)
        assertFalse(easy.isTopUp)
        assertEquals(50.0, easy.amount, 0.001)

        val mflow = TollNotificationParser.parse(
            packageName = "com.doh.mflow",
            title = "M-Flow แจ้งยอดค่าผ่านทาง",
            text = "ชำระค่าผ่านทาง M-Flow ด่านทับช้าง 60.00 บาท",
        )
        assertNotNull(mflow)
        assertEquals(TollOtherCategory.M_FLOW, mflow!!.category)
        assertFalse(mflow.isTopUp)
        assertEquals(60.0, mflow.amount, 0.001)
    }

    @Test
    fun `ignores non-toll chat and promo notifications`() {
        val chat = TollNotificationParser.parse(
            packageName = "jp.naver.line.android",
            title = "เพื่อน",
            text = "วันนี้โอนให้ 500 บาทแล้วนะ",
        )
        assertNull(chat)

        val promo = TollNotificationParser.parse(
            packageName = "th.co.doh.mpass",
            title = "ข่าวสาร M-Pass",
            text = "สมัครรับข่าวสารโปรโมชั่นเดือนนี้ได้เลย",
        )
        assertNull(promo)
    }
}
