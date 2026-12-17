package com.carhub.app.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.data.remote.CarHubWitnessSyncClient
import com.carhub.app.data.remote.ScannedInsurancePolicy
import com.carhub.app.domain.LocalReporterProfile
import com.carhub.app.domain.WitnessAndDvrEngine
import com.carhub.app.domain.WitnessBlockOp
import com.carhub.app.domain.WitnessCase
import com.carhub.app.domain.WitnessCaseStatus
import com.carhub.app.domain.WitnessViolationType
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.ScannedPolicyReviewDialog
import com.carhub.app.ui.components.readMediaBytesForGemini
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    onCaptureWitnessNow: () -> Unit = {},
    onImportWitnessMedia: (Uri) -> Unit = {},
    onSetDvrFolderUri: (String) -> Unit = {},
    onSyncWitnessDrive: () -> Unit = {},
    onSyncWitnessLan: (String) -> Unit = {},
    onDownloadWitnessVideo: (String) -> Unit = {},
    onRematchWitnessDvr: (String) -> Unit = {},
    onUpdateWitnessCase: (WitnessCase, WitnessBlockOp) -> Unit = { _, _ -> },
    onDeleteWitnessCase: (String) -> Unit = {},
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

    var reporterProfile by remember { mutableStateOf(WitnessAndDvrEngine.loadLocalReporterProfile(context)) }
    var showReporterEditor by remember { mutableStateOf(false) }
    var showLanDialog by remember { mutableStateOf(false) }
    var lanHostDraft by remember(state.headUnitLanHost) { mutableStateOf(state.headUnitLanHost) }
    var editingWitnessCase by remember { mutableStateOf<WitnessCase?>(null) }
    var analyzingWitnessId by remember { mutableStateOf<String?>(null) }

    val dvrFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onSetDvrFolderUri(uri.toString())
        }
    }

    val witnessMediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onImportWitnessMedia(uri)
        }
    }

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
    fun WitnessHashChainStudioCard() {
        val headShort = state.witnessHeadHash.take(12).ifBlank { "GENESIS" }
        val localIpText = state.localLanIps.firstOrNull()?.let { "$it:${CarHubWitnessSyncClient.LAN_SYNC_PORT}" }
            ?: "Wi-Fi Sync :${CarHubWitnessSyncClient.LAN_SYNC_PORT}"

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "⛓️🚨 ส่งหลักฐานขนส่ง 1584 (Hash-Chain Sync)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "ล็อกจากกล้องจอรถ → ผูกโซ่ SHA-256 กันปลอมแปลง → ซิงค์เข้ามือถือ (Wi-Fi LAN / Drive)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        color = Color(0xFF065F46),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = Color(0xFF6EE7B7),
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Chain #${state.witnessBlockCount} • $headShort",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                        }
                    }
                }

                Text(
                    text = "IP จอรถสำหรับดึงคลิปตรง (LAN): $localIpText • DVR 360°: ${if (state.dvrFolderUri.isNotBlank()) "ผูกโฟลเดอร์แล้ว ✓" else "ยังไม่ได้เลือกโฟลเดอร์"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onCaptureWitnessNow,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Text("🚨 ล็อกเหตุการณ์ทันที", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = { witnessMediaLauncher.launch(arrayOf("image/*", "video/*")) },
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Text("+ แนบรูป/คลิป")
                    }
                    FilledTonalButton(
                        enabled = !state.isWitnessSyncing,
                        onClick = onSyncWitnessDrive,
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        if (state.isWitnessSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                        } else {
                            Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text("ซิงค์ Drive")
                    }
                    OutlinedButton(
                        enabled = !state.isWitnessSyncing,
                        onClick = { showLanDialog = true },
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("ดึงผ่าน Wi-Fi รถ")
                    }
                    OutlinedButton(
                        onClick = { dvrFolderLauncher.launch(null) },
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (state.dvrFolderUri.isNotBlank()) "เปลี่ยนโฟลเดอร์ DVR 360°" else "เลือกโฟลเดอร์ DVR 360°")
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showReporterEditor = !showReporterEditor },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "👤 ข้อมูลผู้แจ้ง & เลขบัญชีรับส่วนแบ่งค่าปรับ (เก็บเฉพาะในมือถือเครื่องนี้)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (showReporterEditor) "ซ่อน ▲" else "แก้ไข ▼",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (showReporterEditor) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = reporterProfile.fullName,
                            onValueChange = { reporterProfile = reporterProfile.copy(fullName = it) },
                            label = { Text("ชื่อ-นามสกุลผู้แจ้ง") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = reporterProfile.phone,
                                onValueChange = { reporterProfile = reporterProfile.copy(phone = it) },
                                label = { Text("เบอร์โทรติดต่อ") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = reporterProfile.nationalIdForReward,
                                onValueChange = { reporterProfile = reporterProfile.copy(nationalIdForReward = it) },
                                label = { Text("เลขบัตรฯ (เฉพาะขอรางวัล)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OutlinedTextField(
                                value = reporterProfile.bankAccountForReward,
                                onValueChange = { reporterProfile = reporterProfile.copy(bankAccountForReward = it) },
                                label = { Text("ธนาคาร & เลขบัญชีรับส่วนแบ่งค่าปรับ (ไม่บังคับ)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = {
                                    WitnessAndDvrEngine.saveLocalReporterProfile(context, reporterProfile)
                                    showReporterEditor = false
                                    android.widget.Toast.makeText(
                                        context,
                                        "บันทึกข้อมูลผู้แจ้งลงเครื่องนี้แล้ว (ไม่อัปโหลดขึ้นคลาวด์)",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                modifier = Modifier.heightIn(min = 52.dp),
                            ) {
                                Text("บันทึก")
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun WitnessCaseCard(caseItem: WitnessCase) {
        val localTimeLabel = remember(caseItem.capturedAtEpochMs) {
            runCatching {
                Instant.ofEpochMilli(caseItem.capturedAtEpochMs)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("dd/MM HH:mm:ss"))
            }.getOrDefault(caseItem.capturedAtIso)
        }
        val thumbBmp = remember(caseItem.localImagePath) {
            if (caseItem.localImagePath.isNotBlank() && File(caseItem.localImagePath).exists()) {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                runCatching { BitmapFactory.decodeFile(caseItem.localImagePath, opts) }.getOrNull()
            } else {
                null
            }
        }
        val hasLocalVideo = remember(caseItem.localVideoPath) {
            caseItem.localVideoPath.isNotBlank() && File(caseItem.localVideoPath).exists()
        }
        val isAnalyzingThis = analyzingWitnessId == caseItem.id

        Card(
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(
                1.dp,
                when (caseItem.status) {
                    WitnessCaseStatus.SUBMITTED_1584 -> Color(0xFF10B981).copy(alpha = 0.5f)
                    WitnessCaseStatus.SYNCED_READY -> Color(0xFFF59E0B).copy(alpha = 0.6f)
                    WitnessCaseStatus.CAPTURED_ON_CAR -> Color(0xFFDC2626).copy(alpha = 0.6f)
                },
            ),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${caseItem.violationType.labelTh} • ${caseItem.plateNumber.ifBlank { "รอระบุทะเบียน" }} ${caseItem.plateProvince}".trim(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$localTimeLabel • Block #${caseItem.blockIndex} • ${caseItem.status.labelTh}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Surface(
                        color = if (caseItem.chainVerified) Color(0xFF065F46) else MaterialTheme.colorScheme.error,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = if (caseItem.chainVerified) "SHA-256 ✓" else "ตรวจแฮช!",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    IconButton(onClick = { onDeleteWitnessCase(caseItem.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "ลบเคส", tint = MaterialTheme.colorScheme.error)
                    }
                }

                if (thumbBmp != null) {
                    Image(
                        bitmap = thumbBmp.asImageBitmap(),
                        contentDescription = "ภาพหลักฐาน",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                }

                Text(
                    text = "📍 ${caseItem.roadAddress.ifBlank { "พิกัด %.5f, %.5f".format(caseItem.lat, caseItem.lng) }}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (caseItem.vehicleDesc.isNotBlank() || caseItem.violationSummary.isNotBlank()) {
                    Text(
                        text = "${caseItem.vehicleDesc}${if (caseItem.vehicleDesc.isNotBlank() && caseItem.violationSummary.isNotBlank()) " — " else ""}${caseItem.violationSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (caseItem.localImagePath.isNotBlank() && File(caseItem.localImagePath).exists()) {
                        FilledTonalButton(
                            enabled = !isAnalyzingThis,
                            onClick = {
                                analyzingWitnessId = caseItem.id
                                scope.launch {
                                    val bytes = withContext(Dispatchers.IO) { File(caseItem.localImagePath).readBytes() }
                                    val res = CarHubGeminiService.analyzeTrafficViolationEvidence(
                                        context = context,
                                        imageBytes = bytes,
                                        mimeType = "image/jpeg",
                                        roadAddress = caseItem.roadAddress,
                                        capturedAtIso = caseItem.capturedAtIso,
                                    )
                                    analyzingWitnessId = null
                                    res.onSuccess { scanned ->
                                        onUpdateWitnessCase(
                                            caseItem.copy(
                                                plateNumber = scanned.plateNumber.ifBlank { caseItem.plateNumber },
                                                plateProvince = scanned.plateProvince.ifBlank { caseItem.plateProvince },
                                                vehicleDesc = scanned.vehicleDesc.ifBlank { caseItem.vehicleDesc },
                                                violationType = scanned.violationType,
                                                violationSummary = scanned.violationSummary.ifBlank { caseItem.violationSummary },
                                            ),
                                            WitnessBlockOp.UPDATE_DETAILS,
                                        )
                                    }.onFailure { err ->
                                        android.widget.Toast.makeText(context, err.message ?: "วิเคราะห์ภาพไม่สำเร็จ", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        ) {
                            if (isAnalyzingThis) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("อ่านทะเบียน AI")
                        }
                    }

                    OutlinedButton(onClick = { editingWitnessCase = caseItem }) {
                        Text("แก้ข้อมูล")
                    }

                    if (!hasLocalVideo && (caseItem.videoSha256.isNotBlank() || caseItem.driveVideoFileId.isNotBlank())) {
                        OutlinedButton(onClick = { onDownloadWitnessVideo(caseItem.id) }) {
                            Text("⬇️ ดึงคลิป MP4")
                        }
                    } else if (!hasLocalVideo && state.dvrFolderUri.isNotBlank()) {
                        OutlinedButton(onClick = { onRematchWitnessDvr(caseItem.id) }) {
                            Text("🔍 ดึงจาก DVR 360°")
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            WitnessAndDvrEngine.shareCaseToLine1584(context, caseItem, reporterProfile)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF06C755), contentColor = Color.White),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("ส่ง LINE @1584DLT", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        onClick = {
                            WitnessAndDvrEngine.sendCaseViaEmail1584(context, caseItem, reporterProfile)
                        },
                    ) {
                        Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("อีเมล 1584")
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://lin.ee/1584DLT")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("+ เพิ่มเพื่อน 1584")
                    }
                    if (caseItem.status != WitnessCaseStatus.SUBMITTED_1584) {
                        OutlinedButton(
                            onClick = {
                                onUpdateWitnessCase(
                                    caseItem.copy(status = WitnessCaseStatus.SUBMITTED_1584),
                                    WitnessBlockOp.MARK_SUBMITTED,
                                )
                            },
                        ) {
                            Text("✓ ส่งแล้ว")
                        }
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
            item(span = { GridItemSpan(2) }) { WitnessHashChainStudioCard() }
            items(state.witnessCases, key = { "wit_${it.id}" }) { wCase ->
                WitnessCaseCard(caseItem = wCase)
            }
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
            item { WitnessHashChainStudioCard() }
            items(state.witnessCases, key = { "wit_${it.id}" }) { wCase ->
                WitnessCaseCard(caseItem = wCase)
            }
            item { HeaderCard() }
            item { QuickHotlineStrip() }
            item { IncidentAiAdvisorCard() }
            items(state.emergencyDocs, key = { it.id }) { doc ->
                EmergencyDocCard(doc = doc)
            }
        }
    }

    if (showLanDialog) {
        AlertDialog(
            onDismissRequest = { showLanDialog = false },
            title = { Text("ดึงหลักฐาน Hash-Chain ผ่าน Wi-Fi จอรถ (LAN)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ต่อมือถือกับ Hotspot เดียวกับจอรถ แล้วกรอก IP ที่แสดงบนหน้าจอรถ (พอร์ต ${CarHubWitnessSyncClient.LAN_SYNC_PORT})",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = lanHostDraft,
                        onValueChange = { lanHostDraft = it },
                        label = { Text("IP ของจอรถ (เช่น 192.168.43.100)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSyncWitnessLan(lanHostDraft)
                        showLanDialog = false
                    },
                ) {
                    Text("เชื่อมต่อ & ดึงคลิป")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLanDialog = false }) { Text("ยกเลิก") }
            },
        )
    }

    editingWitnessCase?.let { editing ->
        EditWitnessCaseDialog(
            initial = editing,
            onDismiss = { editingWitnessCase = null },
            onSave = { updated ->
                onUpdateWitnessCase(updated, WitnessBlockOp.UPDATE_DETAILS)
                editingWitnessCase = null
            },
        )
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

@Composable
private fun EditWitnessCaseDialog(
    initial: WitnessCase,
    onDismiss: () -> Unit,
    onSave: (WitnessCase) -> Unit,
) {
    var plate by remember(initial.id) { mutableStateOf(initial.plateNumber) }
    var province by remember(initial.id) { mutableStateOf(initial.plateProvince) }
    var desc by remember(initial.id) { mutableStateOf(initial.vehicleDesc) }
    var vType by remember(initial.id) { mutableStateOf(initial.violationType) }
    var summary by remember(initial.id) { mutableStateOf(initial.violationSummary) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("แก้ไขข้อมูลหลักฐาน 1584") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WitnessViolationType.entries.forEach { t ->
                        FilterChip(
                            selected = vType == t,
                            onClick = { vType = t },
                            label = { Text(t.labelTh, fontSize = 11.sp) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = plate,
                        onValueChange = { plate = it },
                        label = { Text("เลขทะเบียน") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = province,
                        onValueChange = { province = it },
                        label = { Text("จังหวัด") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("ยี่ห้อ / สี / ลักษณะรถ") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = { Text("รายละเอียดความผิด") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            plateNumber = plate.trim(),
                            plateProvince = province.trim(),
                            vehicleDesc = desc.trim(),
                            violationType = vType,
                            violationSummary = summary.trim(),
                        )
                    )
                },
            ) {
                Text("อัปเดต & ผูก Block ใหม่")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("ยกเลิก") }
        },
    )
}
