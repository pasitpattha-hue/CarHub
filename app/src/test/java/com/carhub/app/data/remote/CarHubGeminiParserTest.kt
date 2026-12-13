package com.carhub.app.data.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.MaintenanceCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CarHubGeminiParserTest {

    @Test
    fun `parseMaintenanceReceiptJson parses multi-item fenced response into categories and costs`() {
        val raw = """
            ```json
            {
              "date": "2026-12-10",
              "odoKm": 240150,
              "workshop": "B-Quik Demo",
              "items": [
                {
                  "title": "Engine Coolant",
                  "category": "pm_scheduled",
                  "partsCost": 450,
                  "laborCost": 150,
                  "suggestedIntervalKm": 40000,
                  "suggestedIntervalMonths": 24,
                  "note": "ถ่ายน้ำยาหล่อเย็น"
                },
                {
                  "title": "เปลี่ยนปีกนกล่างซ้าย-ขวา",
                  "category": "parts_repair",
                  "partsCost": 2800,
                  "laborCost": 600,
                  "suggestedIntervalKm": null,
                  "suggestedIntervalMonths": null,
                  "note": ""
                },
                {
                  "title": "ล้างแอร์ + ล้างรถ",
                  "category": "care_cleaning",
                  "partsCost": 500,
                  "laborCost": 0,
                  "suggestedIntervalKm": null,
                  "suggestedIntervalMonths": 6,
                  "note": "ล้างทำความสะอาด"
                }
              ]
            }
            ```
        """.trimIndent()

        val receipt = CarHubGeminiService.parseMaintenanceReceiptJson(raw, fallbackDate = "2026-12-01")
        assertEquals("2026-12-10", receipt.date)
        assertEquals(240150.0, receipt.odoKm!!, 0.01)
        assertEquals("B-Quik Demo", receipt.workshop)
        assertEquals(3, receipt.items.size)

        assertEquals(MaintenanceCategory.PM_SCHEDULED, receipt.items[0].category)
        assertEquals(450.0, receipt.items[0].partsCost, 0.01)
        assertEquals(150.0, receipt.items[0].laborCost, 0.01)
        assertEquals(40000.0, receipt.items[0].suggestedIntervalKm!!, 0.01)
        assertEquals(24, receipt.items[0].suggestedIntervalMonths)

        assertEquals(MaintenanceCategory.PARTS_REPAIR, receipt.items[1].category)
        assertEquals(MaintenanceCategory.CARE_CLEANING, receipt.items[2].category)
    }

    @Test
    fun `parseInsurancePolicyJson extracts policy details, dates, premium, and coverage summary`() {
        val raw = """
            {
              "docType": "INSURANCE_CLASS1",
              "title": "ประกันภัยชั้น 1 ซ่อมอู่",
              "policyNumber": "POL-DEMO-2026-999",
              "provider": "วิริยะประกันภัย (Demo)",
              "hotlinePhone": "1557",
              "startDate": "2026-05-01",
              "expiryDate": "2027-05-01",
              "premiumAmount": 12850.5,
              "coverageSummary": "ทุนประกัน 350,000 บาท • ซ่อมอู่ • Excess 1,000 บาทกรณีไม่มีคู่กรณี • คุ้มครองกระจกและรถยก 24 ชม."
            }
        """.trimIndent()

        val policy = CarHubGeminiService.parseInsurancePolicyJson(raw, fallbackDate = "2026-01-01")
        assertEquals(EmergencyDocType.INSURANCE_CLASS1, policy.docType)
        assertEquals("POL-DEMO-2026-999", policy.policyNumber)
        assertEquals("1557", policy.hotlinePhone)
        assertEquals("2027-05-01", policy.expiryDate)
        assertEquals(12850.5, policy.premiumAmount, 0.01)
        assertTrue(policy.coverageSummary.contains("Excess"))
    }
}
