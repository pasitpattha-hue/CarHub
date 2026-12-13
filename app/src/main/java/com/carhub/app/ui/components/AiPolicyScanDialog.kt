package com.carhub.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.remote.ScannedInsurancePolicy
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Reads an image or PDF URI into a capped byte array safe for Gemini inline_data.
 * Images wider than 1600px are downscaled and compressed to JPEG to minimize latency and payload size.
 */
fun readMediaBytesForGemini(context: Context, uri: Uri): Pair<ByteArray, String>? {
    val cr = context.contentResolver
    val rawMime = cr.getType(uri).orEmpty().ifBlank { "image/jpeg" }
    val rawBytes = runCatching {
        cr.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull() ?: return null
    if (rawBytes.isEmpty()) return null

    if (rawMime.equals("application/pdf", ignoreCase = true)) {
        if (rawBytes.size > 12 * 1024 * 1024) return null
        return rawBytes to "application/pdf"
    }

    if (rawMime.startsWith("image/", ignoreCase = true)) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
        val maxDim = max(opts.outWidth, opts.outHeight)
        if (maxDim > 1600 || rawBytes.size > 1_500_000) {
            var sample = 1
            while (maxDim / sample > 1600) sample *= 2
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            if (bmp != null) {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                bmp.recycle()
                return out.toByteArray() to "image/jpeg"
            }
        }
        return rawBytes to rawMime
    }

    return null
}

@Composable
fun ScannedPolicyReviewDialog(
    initial: ScannedInsurancePolicy,
    onDismiss: () -> Unit,
    onSave: (ScannedInsurancePolicy, createRenewalReminder: Boolean, logPremiumExpense: Boolean) -> Unit,
) {
    var docType by remember(initial) { mutableStateOf(initial.docType) }
    var title by remember(initial) { mutableStateOf(initial.title) }
    var policyNo by remember(initial) { mutableStateOf(initial.policyNumber) }
    var provider by remember(initial) { mutableStateOf(initial.provider) }
    var hotline by remember(initial) { mutableStateOf(initial.hotlinePhone) }
    var startDate by remember(initial) { mutableStateOf(initial.startDate) }
    var expiryDate by remember(initial) { mutableStateOf(initial.expiryDate) }
    var premium by remember(initial) { mutableStateOf(formatMoney2Dec(initial.premiumAmount)) }
    var summary by remember(initial) { mutableStateOf(initial.coverageSummary) }
    var createReminder by remember(initial) { mutableStateOf(true) }
    var logExpense by remember(initial) { mutableStateOf(initial.premiumAmount > 0.0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ผลสแกนกรมธรรม์จาก AI", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        EmergencyDocType.INSURANCE_CLASS1 to "ประกันภัย",
                        EmergencyDocType.PRB to "พ.ร.บ.",
                        EmergencyDocType.OTHER to "เอกสารอื่น",
                    ).forEach { (type, label) ->
                        FilterChip(
                            selected = docType == type,
                            onClick = { docType = type },
                            label = { Text(label) },
                        )
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("ชื่อแผน/กรมธรรม์") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = policyNo, onValueChange = { policyNo = it }, label = { Text("เลขที่กรมธรรม์") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = provider, onValueChange = { provider = it }, label = { Text("บริษัทประกัน") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = hotline, onValueChange = { hotline = it }, label = { Text("สายด่วน") }, singleLine = true, modifier = Modifier.weight(0.75f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = startDate, onValueChange = { startDate = it }, label = { Text("วันเริ่มคุ้มครอง") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = expiryDate, onValueChange = { expiryDate = it }, label = { Text("วันหมดอายุ") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    value = premium,
                    onValueChange = { premium = it },
                    label = { Text("เบี้ยประกัน (฿)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = { Text("เงื่อนไขความคุ้มครอง (เก็บออฟไลน์ + ใช้ถาม AI ตอนเกิดเหตุ)") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = createReminder, onCheckedChange = { createReminder = it })
                    Text("เพิ่มแจ้งเตือนวันหมดอายุ (ตรอ./พ.ร.บ./ประกัน)", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = logExpense, onCheckedChange = { logExpense = it })
                    Text("ส่งยอดเบี้ยประกันเข้า Money Expense (รอตรวจสอบ)", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        ScannedInsurancePolicy(
                            docType = docType,
                            title = title.trim().ifBlank { "กรมธรรม์ประกันภัย" },
                            policyNumber = policyNo.trim(),
                            provider = provider.trim(),
                            hotlinePhone = hotline.trim(),
                            startDate = startDate.trim(),
                            expiryDate = expiryDate.trim(),
                            premiumAmount = premium.toDoubleOrNull() ?: 0.0,
                            coverageSummary = summary.trim(),
                        ),
                        createReminder,
                        logExpense,
                    )
                }
            ) {
                Text("บันทึกกรมธรรม์")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("ยกเลิก") }
        },
    )
}
