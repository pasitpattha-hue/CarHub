package com.carhub.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.data.remote.ScannedInsurancePolicy
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.ScannedPolicyReviewDialog
import com.carhub.app.ui.components.readMediaBytesForGemini
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val THAI_ROADSIDE_HOTLINES = listOf(
    "1669 กู้ชีพ" to "1669",
    "1193 ตำรวจทางหลวง" to "1193",
    "191 เหตุด่วน" to "191",
    "1543 ทางพิเศษ" to "1543",
)

private val INCIDENT_PROMPTS = listOf(
    "รถชนมีคู่กรณี ต้องทำยังไงและกรมธรรม์คุ้มครองอะไรบ้าง",
    "ชนเสา/กำแพง ไม่มีคู่กรณี เสียค่าเสียหายส่วนแรก (Excess) เท่าไร",
    "กระจกแตก / หินดีด เคลมอย่างไร",
    "รถเสีย สตาร์ทไม่ติด มีบริการรถยกลากในกรมธรรม์ไหม",
    "รถน้ำท่วม ต้องรีบแจ้งประกันอย่างไร",
)

@Composable
fun EmergencyWalletScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    onAddDoc: (EmergencyDocType, String, String, String, String, String, String) -> Unit,
    onSaveScannedPolicy: (ScannedInsurancePolicy, Boolean, Boolean) -> Unit,
    onDeleteDoc: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAddDialog by remember { mutableStateOf(false) }
    var deletingDoc by remember { mutableStateOf<EmergencyDocEntity?>(null) }

    var isScanningPolicy by remember { mutableStateOf(false) }
    var policyScanError by remember { mutableStateOf<String?>(null) }
    var scannedPolicy by remember { mutableStateOf<ScannedInsurancePolicy?>(null) }

    var incidentDraft by remember { mutableStateOf("") }
    var isAskingAi by remember { mutableStateOf(false) }
    var aiAdviceText by remember { mutableStateOf<String?>(null) }
    var aiAdviceError by remember { mutableStateOf<String?>(null) }

    val vehicleLabel = state.activeVehicle?.let { "${it.name} (${it.plateNumber})" } ?: "รถยนต์"

    val policyPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isScanningPolicy = true
        policyScanError = null
        scope.launch {
            val media = withContext(Dispatchers.IO) { readMediaBytesForGemini(context, uri) }
            if (media == null) {
                isScanningPolicy = false
                policyScanError = "รองรับเฉพาะไฟล์รูปภาพ หรือ PDF ขนาดไม่เกิน 12 MB"
                return@launch
            }
            val res = CarHubGeminiService.analyzeInsurancePolicy(
                context = context,
                fileBytes = media.first,
                mimeType = media.second,
                vehicleLabel = vehicleLabel,
            )
            isScanningPolicy = false
            res.onSuccess { scannedPolicy = it }
                .onFailure { policyScanError = it.message ?: "สแกนกรมธรรม์ด้วย AI ไม่สำเร็จ" }
        }
    }

    fun askIncidentAdvisor(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        incidentDraft = clean
        isAskingAi = true
        aiAdviceError = null
        scope.launch {
            val res = CarHubGeminiService.askInsuranceIncidentAdvisor(
                context = context,
                vehicleLabel = vehicleLabel,
                odoKm = state.liveEstimatedOdoKm,
                policies = state.emergencyDocs,
                incidentDescription = clean,
            )
            isAskingAi = false
            res.onSuccess { aiAdviceText = it }
                .onFailure { aiAdviceError = it.message ?: "เรียก Gemini AI ไม่สำเร็จ" }
        }
    }

    fun dialPhone(phone: String) {
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))
        runCatching { context.startActivity(dialIntent) }
    }

    @Composable
    fun HeaderCard() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("กระเป๋าเอกสารฉุกเฉิน & กรมธรรม์ AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("เก็บเงื่อนไขกรมธรรม์แบบออฟไลน์ + ถาม AI ทันทีเมื่อเกิดเหตุ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    enabled = !isScanningPolicy,
                    onClick = { policyPickerLauncher.launch(arrayOf("image/*", "application/pdf")) },
                    modifier = Modifier.heightIn(min = windowSpec.minTouchHeightDp.dp),
                ) {
                    if (isScanningPolicy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("สแกนกรมธรรม์ AI (รูป/PDF)", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.heightIn(min = windowSpec.minTouchHeightDp.dp),
                ) {
                    Text("+ เพิ่มเอกสารเอง")
                }
            }
            policyScanError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }

    @Composable
    fun QuickHotlineStrip() {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("สายด่วนฉุกเฉินบนท้องถนน (แตะโทรออกทันที)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    THAI_ROADSIDE_HOTLINES.forEach { (label, num) ->
                        FilledTonalButton(
                            onClick = { dialPhone(num) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(label, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun IncidentAiAdvisorCard() {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ปรึกษา AI กรณีเกิดเหตุ / เคลมประกัน (อ้างอิงกรมธรรม์ของคุณ)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    INCIDENT_PROMPTS.forEach { promptText ->
                        val shortLabel = promptText.substringBefore(" ")
                        FilterChip(
                            selected = incidentDraft == promptText,
                            onClick = { askIncidentAdvisor(promptText) },
                            label = { Text(shortLabel) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = incidentDraft,
                        onValueChange = { incidentDraft = it },
                        label = { Text("พิมพ์เหตุการณ์หรือปัญหาที่เจอ...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = !isAskingAi && incidentDraft.isNotBlank(),
                        onClick = { askIncidentAdvisor(incidentDraft) },
                        modifier = Modifier.heightIn(min = 52.dp),
                    ) {
                        if (isAskingAi) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("ถาม AI")
                        }
                    }
                }
                aiAdviceError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                aiAdviceText?.let { advice ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Text(
                            text = advice,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun EmergencyDocCard(doc: EmergencyDocEntity) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(doc.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(doc.docType.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { deletingDoc = doc }) {
                        Icon(Icons.Default.Delete, contentDescription = "ลบเอกสาร", tint = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = doc.documentNumber.ifBlank { "-" },
                    fontSize = if (windowSpec.isAutomotiveSizing) 20.sp else 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text("บริษัท/หน่วยงาน: ${doc.provider.ifBlank { "-" }} • หมดอายุ: ${doc.expiryDate.ifBlank { "-" }}", style = MaterialTheme.typography.bodySmall)
                if (doc.note.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(doc.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (doc.hotlinePhone.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { dialPhone(doc.hotlinePhone) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("โทรสายด่วนฉุกเฉิน: ${doc.hotlinePhone}", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (windowSpec.isTwoPane) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(span = { GridItemSpan(2) }) { HeaderCard() }
            item(span = { GridItemSpan(2) }) { QuickHotlineStrip() }
            item(span = { GridItemSpan(2) }) { IncidentAiAdvisorCard() }
            items(state.emergencyDocs, key = { it.id }) { doc ->
                EmergencyDocCard(doc = doc)
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { HeaderCard() }
            item { QuickHotlineStrip() }
            item { IncidentAiAdvisorCard() }
            items(state.emergencyDocs, key = { it.id }) { doc ->
                EmergencyDocCard(doc = doc)
            }
        }
    }

    if (showAddDialog) {
        AddEmergencyDocDialog(
            onDismiss = { showAddDialog = false },
            onSave = { type, title, num, provider, phone, expiry, note ->
                onAddDoc(type, title, num, provider, phone, expiry, note)
                showAddDialog = false
            },
        )
    }

    scannedPolicy?.let { policy ->
        ScannedPolicyReviewDialog(
            initial = policy,
            onDismiss = { scannedPolicy = null },
            onSave = { edited, reminder, logExpense ->
                onSaveScannedPolicy(edited, reminder, logExpense)
                scannedPolicy = null
            },
        )
    }

    deletingDoc?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingDoc = null },
            title = { Text("ลบเอกสารฉุกเฉิน?") },
            text = { Text("ยืนยันลบ \"${target.title}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDoc(target.id)
                        deletingDoc = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ลบเอกสาร")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingDoc = null }) { Text("ยกเลิก") }
            },
        )
    }
}

@Composable
private fun AddEmergencyDocDialog(
    onDismiss: () -> Unit,
    onSave: (EmergencyDocType, String, String, String, String, String, String) -> Unit,
) {
    var docType by remember { mutableStateOf(EmergencyDocType.INSURANCE_CLASS1) }
    var title by remember { mutableStateOf("ประกันภัยรถยนต์") }
    var docNum by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("1557") }
    var expiry by remember { mutableStateOf("2027-12-31") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("เพิ่มเอกสารฉุกเฉิน / กรมธรรม์") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EmergencyDocType.entries.forEach { type ->
                        FilterChip(selected = docType == type, onClick = { docType = type }, label = { Text(type.name) })
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("ชื่อเอกสาร / แผนประกัน") }, singleLine = true)
                OutlinedTextField(value = docNum, onValueChange = { docNum = it }, label = { Text("เลขที่กรมธรรม์ / ใบอนุญาต") }, singleLine = true)
                OutlinedTextField(value = provider, onValueChange = { provider = it }, label = { Text("บริษัทประกัน / หน่วยงาน") }, singleLine = true)
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("เบอร์สายด่วน") }, singleLine = true)
                OutlinedTextField(value = expiry, onValueChange = { expiry = it }, label = { Text("วันหมดอายุ (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("เงื่อนไขความคุ้มครอง / ทุนประกัน / Excess") }, minLines = 2, maxLines = 4)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(docType, title, docNum, provider, phone, expiry, note) }) { Text("บันทึกออฟไลน์") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ยกเลิก") } },
    )
}
