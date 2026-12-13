package com.carhub.app.service

import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney

data class ParsedTollNotification(
    val category: TollOtherCategory,
    val isTopUp: Boolean,
    val title: String,
    val amount: Double,
    val note: String,
    val dedupeKey: String,
)

/**
 * Pure Kotlin parser for Thai highway toll notifications (M-Pass, Krungthai M-Pass,
 * Easy Pass / EXAT, and M-Flow). Distinguishes Top-Up vs Toll Passage and tags titles cleanly
 * for CarHub Travel Expenses + Money Expense Hub Inbox (`pending_review`).
 */
object TollNotificationParser {

    private val amountRegexes = listOf(
        Regex("""(?:฿|THB|จำนวน(?:เงิน)?|ยอด(?:เงิน)?)\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE),
        Regex("""([0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)\s*(?:บาท|฿|THB)""", RegexOption.IGNORE_CASE),
    )

    private val topUpRegex = Regex("""เติมเงิน|top[- ]?up|โอนเข้า|รับเงินเข้า|เพิ่มเงินเข้าบัตร""", RegexOption.IGNORE_CASE)
    private val tollActionRegex = Regex("""ผ่านด่าน|หักค่า|ชำระค่า|ค่าผ่านทาง|ด่าน|ทางพิเศษ|มอเตอร์เวย์|motorway|toll""", RegexOption.IGNORE_CASE)

    fun parse(packageName: String, title: String, text: String): ParsedTollNotification? {
        val combined = "$packageName $title $text".lowercase()

        val category: TollOtherCategory = when {
            combined.contains("mpass") || combined.contains("m-pass") || combined.contains("เอ็มพาส") ->
                TollOtherCategory.M_PASS
            combined.contains("mflow") || combined.contains("m-flow") || combined.contains("เอ็มโฟลว์") ->
                TollOtherCategory.M_FLOW
            combined.contains("easypass") || combined.contains("easy pass") || combined.contains("อีซี่พาส") ||
                combined.contains("exat") ->
                TollOtherCategory.EASY_PASS
            (combined.contains("krungthai") || combined.contains("ktb")) &&
                (combined.contains("ทางหลวง") || combined.contains("ด่าน") || combined.contains("ผ่านทาง")) ->
                TollOtherCategory.M_PASS
            else -> return null
        }

        val rawContent = "$title $text"
        val isTopUp = topUpRegex.containsMatchIn(rawContent)
        val isTollPass = tollActionRegex.containsMatchIn(rawContent)
        if (!isTopUp && !isTollPass) {
            return null
        }

        val amount = extractAmount(rawContent) ?: return null
        if (amount <= 0.0) return null

        val prefix = when (category) {
            TollOtherCategory.M_PASS -> if (isTopUp) "[M-Pass เติมเงิน]" else "[M-Pass ผ่านด่าน]"
            TollOtherCategory.EASY_PASS -> if (isTopUp) "[Easy Pass เติมเงิน]" else "[Easy Pass ผ่านด่าน]"
            TollOtherCategory.M_FLOW -> if (isTopUp) "[M-Flow เติมเงิน]" else "[M-Flow ผ่านด่าน]"
            else -> "[ค่าเดินทาง]"
        }

        val cleanSnippet = text.trim().replace(Regex("\\s+"), " ").take(64)
        val finalTitle = if (cleanSnippet.isNotBlank() && !isTopUp) {
            "$prefix $cleanSnippet"
        } else {
            prefix
        }

        val dedupeKey = "${category.name}_${if (isTopUp) "TOPUP" else "PASS"}_${formatMoney2Dec(amount)}"
        return ParsedTollNotification(
            category = category,
            isTopUp = isTopUp,
            title = finalTitle,
            amount = amount,
            note = "Auto-captured from $packageName: ${title.trim()} ${text.trim()}".trim().take(200),
            dedupeKey = dedupeKey,
        )
    }

    internal fun extractAmount(raw: String): Double? {
        for (regex in amountRegexes) {
            val match = regex.find(raw)
            val numStr = match?.groupValues?.getOrNull(1)?.replace(",", "")
            val parsed = numStr?.toDoubleOrNull()
            if (parsed != null && parsed.isFinite() && parsed > 0.0) {
                return roundMoney(parsed)
            }
        }
        return null
    }
}
