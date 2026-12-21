package com.carhub.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.StarBorder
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.carhub.app.BuildConfig
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.formatCurrencyComma
import com.carhub.app.data.model.roundMoney
import com.carhub.app.data.remote.CarHubAppsScriptTemplate
import com.carhub.app.data.remote.CarHubGeminiService
import com.carhub.app.data.remote.CarHubGoogleAuthManager
import com.carhub.app.data.remote.CarHubOtaUpdater
import com.carhub.app.data.remote.GoogleAuthRequestResult
import com.carhub.app.data.remote.OtaReleaseInfo
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.service.BluetoothCarReceiver
import com.carhub.app.service.CarBluetoothStateMonitor
import com.carhub.app.service.CarHubTollNotificationListener
import com.carhub.app.service.HeadUnitDisplayMode
import com.carhub.app.service.HeadUnitRailSide
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.components.BluetoothDevicePickerDialog
import com.carhub.app.ui.components.BluetoothPickerMode
import com.carhub.app.ui.components.GeofenceMapPickerDialog
import com.carhub.app.ui.viewmodel.CarHubUiState
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

enum class SettingsCategory(val labelTh: String) {
    SYNC_UPDATE("ซิงค์ & อัปเดต"),
    VEHICLE_BLUETOOTH("รถ & Bluetooth"),
    HEAD_UNIT_AI("จอรถ & AI"),
    DATA_ROLLOVER("ข้อมูล & ข้ามปี"),
}

fun shouldCollapseAndroidSyncFallback(
    googleSignedIn: Boolean,
    cloudSpreadsheetId: String,
): Boolean = googleSignedIn || cloudSpreadsheetId.isNotBlank()

@Composable
fun SettingsScreen(
    state: CarHubUiState,
    windowSpec: CarHubWindowSpec,
    onSelectYear: (Int) -> Unit,
    onRolloverYear: (Int) -> Unit,
    onSetAutoTripOnBluetooth: (Boolean) -> Unit,
    onSetAutoTripOnAndroidAuto: (Boolean) -> Unit,
    onSetAutoParkingOnAndroidAuto: (Boolean) -> Unit,
    onSetHomeOdoPromptEnabled: (Boolean) -> Unit,
    onTriggerHomeOdoPrompt: () -> Unit,
    onUpdateVehicleCarBluetooth: (String, String, String) -> Unit,
    onSaveCloudSyncSettings: (String, String, Boolean) -> Unit,
    onSyncCloudNow: () -> Unit,
    onSetGoogleAuthBusy: (Boolean) -> Unit,
    onCompleteGoogleSignIn: (String) -> Unit,
    onReportGoogleAuthError: (String) -> Unit,
    onSignOutGoogle: () -> Unit,
    onAddVehicle: (String, String, String, VehicleFuelMode, Double, Double, Int, String, String, ObdConnectionType, String, Boolean) -> Unit,
    onUpdateVehicle: (VehicleEntity, String, String, String, VehicleFuelMode, Double, Double, Double, Int, String, String, ObdConnectionType, String, Boolean) -> Unit,
    onSetPrimaryVehicle: (String) -> Unit,
    onDeleteVehicle: (String) -> Unit,
    onAddGeofence: (String, GeofenceLabelType, Double, Double, Double, Boolean) -> Unit,
    onUpdateGeofence: (GeofenceEntity, String, GeofenceLabelType, Double, Double, Double, Boolean) -> Unit,
    onDeleteGeofence: (String) -> Unit,
    onClearAllDemoData: () -> Unit,
    onPreviewFuelioCsv: (String) -> Unit,
    onApplyFuelioImport: () -> Unit,
    onCancelFuelioImport: () -> Unit,
    onExportDriveSyncJson: () -> Unit,
    onSetHeadUnitDisplayMode: (HeadUnitDisplayMode) -> Unit,
    onSetHeadUnitRailSide: (HeadUnitRailSide) -> Unit,
    onSetAvoidRightEdgeOverlays: (Boolean) -> Unit,
    onSetKeepScreenOnInCar: (Boolean) -> Unit,
    onSetAutoTripOnHeadUnitBoot: (Boolean) -> Unit,
    onSetAutoCaptureTollNotifications: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sheetIdDraft by remember(state.cloudSpreadsheetId) { mutableStateOf(state.cloudSpreadsheetId) }
    var gasUrlDraft by remember(state.cloudGasUrl) { mutableStateOf(state.cloudGasUrl) }
    var autoSyncDraft by remember(state.autoCloudSyncEnabled) { mutableStateOf(state.autoCloudSyncEnabled) }
    var geminiKeyDraft by remember(state.lastCloudSyncTime) { mutableStateOf(CarHubGeminiService.getConfiguredApiKey(context)) }
    var permissionRefreshNonce by remember { mutableIntStateOf(0) }

    var isCheckingOta by remember { mutableStateOf(false) }
    var otaReleaseInfo by remember { mutableStateOf<OtaReleaseInfo?>(null) }
    var otaError by remember { mutableStateOf<String?>(null) }
    var isDownloadingOta by remember { mutableStateOf(false) }
    var otaDownloadBytes by remember { mutableStateOf(0L) }
    var otaTotalBytes by remember { mutableStateOf(0L) }
    var downloadedOtaApk by remember {
        mutableStateOf<File?>(
            CarHubOtaUpdater.getCachedUpdateApkFile(context).takeIf { it.exists() && it.length() > 0L }
        )
    }

    val missingPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionRefreshNonce++
    }

    val googleAuthConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        val parsed = CarHubGoogleAuthManager.parseAuthorizationResult(context, activityResult.data)
        parsed
            .onSuccess { token -> onCompleteGoogleSignIn(token) }
            .onFailure { err -> onReportGoogleAuthError(err.message ?: "ยกเลิกการเข้าสู่ระบบ Gmail") }
    }

    fun launchGoogleDriveSignIn() {
        onSetGoogleAuthBusy(true)
        scope.launch {
            when (val res = CarHubGoogleAuthManager.requestAuthorization(context)) {
                is GoogleAuthRequestResult.Authorized -> onCompleteGoogleSignIn(res.accessToken)
                is GoogleAuthRequestResult.NeedsConsent -> {
                    runCatching {
                        googleAuthConsentLauncher.launch(
                            IntentSenderRequest.Builder(res.intentSender).build()
                        )
                    }.onFailure { err ->
                        onReportGoogleAuthError("เปิดหน้ายืนยันบัญชี Google ไม่ได้: ${err.message}")
                    }
                }
                is GoogleAuthRequestResult.Failed -> onReportGoogleAuthError(res.message)
            }
        }
    }

    val hasLocationPerm = remember(permissionRefreshNonce) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasBtPerm = remember(permissionRefreshNonce) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val hasNotifPerm = remember(permissionRefreshNonce) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    var showVehicleDialog by remember { mutableStateOf(false) }
    var editingVehicle by remember { mutableStateOf<VehicleEntity?>(null) }
    var deletingVehicle by remember { mutableStateOf<VehicleEntity?>(null) }

    var showGeofenceDialog by remember { mutableStateOf(false) }
    var editingGeofence by remember { mutableStateOf<GeofenceEntity?>(null) }
    var deletingGeofence by remember { mutableStateOf<GeofenceEntity?>(null) }
    var showAutoStartBtPicker by remember { mutableStateOf(false) }

    var showClearDemoConfirm by remember { mutableStateOf(false) }

    val csvPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (!text.isNullOrBlank()) {
                onPreviewFuelioCsv(text)
            }
        }
    }

    @Composable
    fun HeadUnitSettingsCard() {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Monitor, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "โหมดจอแอนดรอยด์ในรถ (In-Car Head Unit • 2000×1200)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "ความละเอียดหน้าจอปัจจุบัน: ${windowSpec.widthDp}×${windowSpec.heightDp} dp (${windowSpec.layoutClass.name})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )

                Text("รูปแบบการแสดงผล (Display Mode)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        HeadUnitDisplayMode.AUTO to "อัตโนมัติ (Auto)",
                        HeadUnitDisplayMode.HEAD_UNIT to "จอรถ (2000×1200)",
                        HeadUnitDisplayMode.PHONE to "มือถือ (Phone)",
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = state.headUnitDisplayMode == mode,
                            onClick = { onSetHeadUnitDisplayMode(mode) },
                            label = { Text(label, fontWeight = FontWeight.SemiBold) },
                        )
                    }
                }

                Text("ตำแหน่งแถบเมนูจอรถ (Navigation Rail)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = state.headUnitRailSide == HeadUnitRailSide.RIGHT,
                        onClick = { onSetHeadUnitRailSide(HeadUnitRailSide.RIGHT) },
                        label = { Text("ขวา (ใกล้คนขับ RHD • แนะนำ)") },
                    )
                    FilterChip(
                        selected = state.headUnitRailSide == HeadUnitRailSide.LEFT,
                        onClick = { onSetHeadUnitRailSide(HeadUnitRailSide.LEFT) },
                        label = { Text("ซ้าย (ฝั่งผู้โดยสาร)") },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เว้นระยะขอบขวา 28dp หลบปุ่มลอย 360° / แถบลัดจอรถ",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(checked = state.avoidRightEdgeOverlays, onCheckedChange = onSetAvoidRightEdgeOverlays)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เปิดหน้าจอค้างไว้ตลอดเมื่อใช้งานในรถ (Keep Screen On)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(checked = state.keepScreenOnInCar, onCheckedChange = onSetKeepScreenOnInCar)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เปิดใช้งาน & จับทริป GPS อัตโนมัติ (ใช้สิทธิ์แค่ขณะใช้แอป — จับต่อเนื่องแม้สลับแอป)",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(checked = state.autoTripOnHeadUnitBoot, onCheckedChange = onSetAutoTripOnHeadUnitBoot)
                }

                Text(
                    text = "บทบาทเครื่องนี้ (กันชนเมื่อใช้จอรถ + มือถือพร้อมกัน • แก้จากเครื่องไหนยึดเครื่องนั้นล่าสุด)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val isHeadUnitPrimary = state.autoTripOnHeadUnitBoot && !state.autoTripOnBluetooth && !state.autoTripOnAndroidAuto
                    val isPhoneCompanion = !state.autoTripOnHeadUnitBoot && !state.autoTripOnBluetooth && !state.autoTripOnAndroidAuto
                    val isPhoneFallback = !state.autoTripOnHeadUnitBoot && (state.autoTripOnBluetooth || state.autoTripOnAndroidAuto)
                    FilterChip(
                        selected = isHeadUnitPrimary,
                        onClick = {
                            onSetAutoTripOnHeadUnitBoot(true)
                            onSetAutoTripOnBluetooth(false)
                            onSetAutoTripOnAndroidAuto(false)
                        },
                        label = { Text("จอรถหลัก (Head Unit)", fontWeight = FontWeight.SemiBold) },
                    )
                    FilterChip(
                        selected = isPhoneCompanion,
                        onClick = {
                            onSetAutoTripOnHeadUnitBoot(false)
                            onSetAutoTripOnBluetooth(false)
                            onSetAutoTripOnAndroidAuto(false)
                        },
                        label = { Text("มือถือเสริม (แก้/ถ่ายรูป/ซิงค์)", fontWeight = FontWeight.SemiBold) },
                    )
                    FilterChip(
                        selected = isPhoneFallback,
                        onClick = {
                            onSetAutoTripOnHeadUnitBoot(false)
                            onSetAutoTripOnBluetooth(true)
                            onSetAutoTripOnAndroidAuto(true)
                        },
                        label = { Text("มือถือหลัก (จับ BT/AA)", fontWeight = FontWeight.SemiBold) },
                    )
                }
            }
        }
    }

    @Composable
    fun MpassAndGeminiAiCard() {
        val hostContext = LocalContext.current
        val hasNotifAccess = remember(state.autoCaptureTollNotifications) {
            CarHubTollNotificationListener.isPermissionGranted(hostContext)
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Sensors, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "ดักจับทางด่วนอัตโนมัติ & Gemini OBD AI",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "ดักจับแจ้งเตือน M-Pass / Easy Pass / M-Flow อัตโนมัติ",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (hasNotifAccess) {
                                "สิทธิ์อ่าน Notification พร้อมใช้งาน (แยกเติมเงิน vs ผ่านด่าน -> Inbox)"
                            } else {
                                "ยังไม่ได้เปิดสิทธิ์ Notification Access สำหรับดักจับ M-Pass"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasNotifAccess) androidx.compose.ui.graphics.Color(0xFF059669) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.autoCaptureTollNotifications,
                        onCheckedChange = onSetAutoCaptureTollNotifications,
                    )
                }
                if (!hasNotifAccess) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                hostContext.startActivity(
                                    Intent(
                                        Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("ตั้งค่า Notification Access (M-Pass)", maxLines = 1)
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = geminiKeyDraft,
                        onValueChange = { geminiKeyDraft = it },
                        label = { Text("Gemini API Key (วิเคราะห์ OBD & ใบเสร็จ AI)") },
                        placeholder = { Text("AIza...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            CarHubGeminiService.setRuntimeApiKey(context, geminiKeyDraft)
                            Toast.makeText(context, "บันทึก Gemini API Key แล้ว (ซิงค์ข้ามเครื่องเมื่อซิงค์ Drive)", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.heightIn(min = 52.dp),
                    ) {
                        Text("บันทึก")
                    }
                }
            }
        }
    }

    @Composable
    fun OtaUpdateCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "อัปเดตแอป OTA (GitHub Releases)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Text(
                    text = "เวอร์ชันปัจจุบัน: v${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        enabled = !isCheckingOta && !isDownloadingOta,
                        onClick = {
                            isCheckingOta = true
                            otaError = null
                            scope.launch {
                                val res = CarHubOtaUpdater.checkLatestRelease(BuildConfig.VERSION_NAME)
                                isCheckingOta = false
                                res.onSuccess { info ->
                                    otaReleaseInfo = info
                                }.onFailure { err ->
                                    otaError = err.message ?: "เช็กอัปเดตไม่สำเร็จ"
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        if (isCheckingOta) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text("เช็กอัปเดตล่าสุด", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            val targetUrl = otaReleaseInfo?.htmlUrl ?: CarHubOtaUpdater.RELEASES_HTML_URL
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                            }
                        },
                        modifier = Modifier.heightIn(min = windowSpec.minTouchHeightDp.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("GitHub")
                    }
                }

                otaError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                otaReleaseInfo?.let { info ->
                    val statusBg = if (info.isUpdateAvailable) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = statusBg),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = when {
                                    info.noReleasePublishedYet -> "ยังไม่มี Release บน GitHub (v${info.currentVersionName})"
                                    info.isUpdateAvailable -> "พบเวอร์ชันใหม่ ${info.tagName}!"
                                    else -> "เป็นเวอร์ชันล่าสุดแล้ว (${info.tagName})"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = info.changelog,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }

                    val apkUrl = info.apkDownloadUrl
                    if (!apkUrl.isNullOrBlank()) {
                        val sizeMb = if (info.apkSizeBytes > 0L) {
                            String.format(Locale.US, " (%.1f MB)", info.apkSizeBytes / (1024.0 * 1024.0))
                        } else {
                            ""
                        }
                        FilledTonalButton(
                            enabled = !isDownloadingOta,
                            onClick = {
                                isDownloadingOta = true
                                otaError = null
                                otaDownloadBytes = 0L
                                otaTotalBytes = info.apkSizeBytes
                                scope.launch {
                                    val res = CarHubOtaUpdater.downloadApkToCache(
                                        context = context,
                                        downloadUrl = apkUrl,
                                        onProgress = { dl, total ->
                                            otaDownloadBytes = dl
                                            if (total > 0L) otaTotalBytes = total
                                        },
                                    )
                                    isDownloadingOta = false
                                    res.onSuccess { file ->
                                        downloadedOtaApk = file
                                        Toast.makeText(context, "ดาวน์โหลด ${info.apkFileName ?: "APK"} สำเร็จ", Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        otaError = err.message ?: "ดาวน์โหลดไม่สำเร็จ"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = windowSpec.minTouchHeightDp.dp),
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isDownloadingOta) "กำลังดาวน์โหลด APK..." else "ดาวน์โหลด ${info.tagName}$sizeMb",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                if (isDownloadingOta) {
                    val progress = if (otaTotalBytes > 0L) {
                        (otaDownloadBytes.toFloat() / otaTotalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                    )
                    Text(
                        text = if (otaTotalBytes > 0L) {
                            String.format(
                                Locale.US,
                                "ดาวน์โหลดแล้ว %.1f / %.1f MB",
                                otaDownloadBytes / (1024.0 * 1024.0),
                                otaTotalBytes / (1024.0 * 1024.0),
                            )
                        } else {
                            String.format(Locale.US, "ดาวน์โหลดแล้ว %.1f MB", otaDownloadBytes / (1024.0 * 1024.0))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                downloadedOtaApk?.takeIf { it.exists() }?.let { apkFile ->
                    Text(
                        text = "ไฟล์อัปเดตพร้อมติดตั้ง (${String.format(Locale.US, "%.1f MB", apkFile.length() / (1024.0 * 1024.0))}):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Button(
                        onClick = {
                            CarHubOtaUpdater.launchAndroidAutoAttributionChooser(context, apkFile)
                                .onFailure { err ->
                                    otaError = err.message
                                }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) {
                        Text(
                            text = "เปิดด้วย UnknownAuto / KingInstaller (คงสิทธิ์ Android Auto)",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            CarHubOtaUpdater.launchDirectSystemInstall(context, apkFile)
                                .onFailure { err ->
                                    otaError = err.message
                                }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) {
                        Text(
                            text = "ติดตั้งทับปกติ (สำหรับจอรถ Android)",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun BluetoothAndAutoDriveCard() {
        val activeVeh = state.activeVehicle
        val hasBoundBt = activeVeh != null &&
            BluetoothCarReceiver.isRealBoundBluetooth(activeVeh.btStereoMac, activeVeh.btStereoName)
        val isBtConnectedNow = remember(
            activeVeh?.id,
            activeVeh?.btStereoMac,
            activeVeh?.btStereoName,
            hasBtPerm,
            state.activeDrive.isRecording,
        ) {
            activeVeh != null &&
                hasBoundBt &&
                hasBtPerm &&
                CarBluetoothStateMonitor.isVehicleBluetoothConnected(context, activeVeh)
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.DirectionsCar, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Bluetooth, Android Auto & เขตบ้าน",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                }

                val statusLabel = when {
                    state.activeDrive.isRecording -> "สถานะ: กำลังจับระยะอยู่ (${roundMoney(state.activeDrive.estimatedOdoKmDelta)} km)"
                    isBtConnectedNow && activeVeh != null ->
                        "สถานะ: เชื่อมต่อ BT รถ (${activeVeh.btStereoName.ifBlank { activeVeh.btStereoMac }}) อยู่"
                    state.androidAutoStatus != AndroidAutoStatus.NOT_CONNECTED -> "สถานะ: Android Auto เชื่อมต่ออยู่"
                    else -> "สถานะ: พร้อมทำงานอัตโนมัติ"
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (state.activeDrive.isRecording || isBtConnectedNow || state.androidAutoStatus != AndroidAutoStatus.NOT_CONNECTED) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasBoundBt) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (activeVeh != null) {
                                "อุปกรณ์ Bluetooth รถสำหรับ Auto-Start (${activeVeh.name})"
                            } else {
                                "อุปกรณ์ Bluetooth รถสำหรับ Auto-Start"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (activeVeh == null) {
                            Text(
                                text = "กรุณาเพิ่มรถยนต์ในระบบก่อนเลือก Bluetooth",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (hasBoundBt) {
                            val btTitle = activeVeh.btStereoName.ifBlank { "อุปกรณ์ที่เลือก" }
                            val btMac = activeVeh.btStereoMac.ifBlank { "ไม่ระบุ MAC" }
                            Text(
                                text = "$btTitle ($btMac) • ${if (isBtConnectedNow) "เชื่อมต่ออยู่ตอนนี้" else "รอเชื่อมต่อ"}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "เริ่มจับระยะเฉพาะ Bluetooth นี้เท่านั้น (หูฟัง/ลำโพงอื่นจะไม่เริ่มแทร็ก)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        } else {
                            Text(
                                text = "ยังไม่ได้เลือก Bluetooth รถ — ระบบจะไม่เริ่มจับระยะจาก Bluetooth อื่น (หูฟัง/ลำโพง/นาฬิกา)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                enabled = activeVeh != null,
                                onClick = { showAutoStartBtPicker = true },
                                modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                            ) {
                                Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (hasBoundBt) "เปลี่ยน Bluetooth รถ" else "เลือก Bluetooth รถ")
                            }
                            if (hasBoundBt) {
                                OutlinedButton(
                                    onClick = { onUpdateVehicleCarBluetooth(activeVeh.id, "", "") },
                                    modifier = Modifier.heightIn(min = 46.dp),
                                ) {
                                    Text("ไม่ใช้ BT")
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เชื่อม Bluetooth รถที่เลือกเสร็จให้เริ่มจับระยะ GPS ทันที",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = state.autoTripOnBluetooth,
                        onCheckedChange = onSetAutoTripOnBluetooth,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เริ่มบันทึกทริปอัตโนมัติเมื่อต่อ Android Auto",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = state.autoTripOnAndroidAuto,
                        onCheckedChange = onSetAutoTripOnAndroidAuto,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "บันทึกที่จอดอัตโนมัติเมื่อถอด Bluetooth / Android Auto",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = state.autoParkingOnAndroidAuto,
                        onCheckedChange = onSetAutoParkingOnAndroidAuto,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "เข้าเขตบ้าน (HOME) ให้เตือนใส่เลขไมล์ ODO & ปรับ Ratio อัตโนมัติ",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = state.homeOdoPromptEnabled,
                        onCheckedChange = onSetHomeOdoPromptEnabled,
                    )
                }

                FilledTonalButton(
                    onClick = onTriggerHomeOdoPrompt,
                    enabled = activeVeh != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("กรอกเลขไมล์ ODO ถึงบ้าน & ปรับ Ratio ตอนนี้ (×${"%.4f".format(activeVeh?.odoScaleRatio ?: 1.0)})")
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val allPermOk = hasLocationPerm && hasBtPerm && hasNotifPerm
                    FilterChip(
                        selected = hasLocationPerm,
                        onClick = {
                            missingPermissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            )
                        },
                        label = { Text(if (hasLocationPerm) "✓ Location" else "⚠ ขอ Location") },
                    )
                    FilterChip(
                        selected = hasBtPerm,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                missingPermissionsLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.BLUETOOTH_CONNECT,
                                        Manifest.permission.BLUETOOTH_SCAN,
                                    )
                                )
                            }
                        },
                        label = { Text(if (hasBtPerm) "✓ Bluetooth" else "⚠ ขอ Bluetooth") },
                    )
                    FilterChip(
                        selected = hasNotifPerm,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                missingPermissionsLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                            }
                        },
                        label = { Text(if (hasNotifPerm) "✓ แจ้งเตือน" else "⚠ ขอแจ้งเตือน") },
                    )
                    if (!allPermOk) {
                        FilterChip(
                            selected = false,
                            onClick = {
                                val req = buildList {
                                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        add(Manifest.permission.BLUETOOTH_CONNECT)
                                        add(Manifest.permission.BLUETOOTH_SCAN)
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                missingPermissionsLauncher.launch(req)
                            },
                            label = { Text("ขอสิทธิ์ทั้งหมด") },
                        )
                    }
                }

                Text(
                    text = "หมายเหตุ Android Auto: หากใช้จอรถ Android 15 (Android Head Unit 10\"–12\") แนะนำติดตั้ง CarHub ลงจอรถโดยตรง หรือเชื่อม Bluetooth รถเพื่อจับระยะต่อเนื่องอัตโนมัติ (แอปกลุ่ม CarAppService นอก Play Store อาจถูก Android Auto ซ่อนบนหน้าจอรถจริง)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedButton(
                    onClick = {
                        val openedSettings = runCatching {
                            context.startActivity(
                                Intent("com.google.android.projection.gearhead.SETTINGS")
                                    .setPackage("com.google.android.projection.gearhead")
                            )
                            true
                        }.getOrDefault(false)
                        val openedLauncher = if (!openedSettings) {
                            runCatching {
                                context.packageManager
                                    .getLaunchIntentForPackage("com.google.android.projection.gearhead")
                                    ?.let {
                                        context.startActivity(it)
                                        true
                                    } ?: false
                            }.getOrDefault(false)
                        } else {
                            true
                        }
                        if (!openedLauncher) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:com.google.android.projection.gearhead"),
                                    )
                                )
                            }.onFailure {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                ) {
                    Text("เปิดตั้งค่า Android Auto")
                }
            }
        }
    }

    var selectedCategory by remember { mutableStateOf(SettingsCategory.SYNC_UPDATE) }
    var showAdvancedSyncFallback by remember(state.googleSignedIn, state.cloudSpreadsheetId) {
        mutableStateOf(!shouldCollapseAndroidSyncFallback(state.googleSignedIn, state.cloudSpreadsheetId))
    }
    val minChipTouchDp = maxOf(48, windowSpec.minTouchHeightDp)

    @Composable
    fun GoogleSyncAndCloudCard() {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (state.googleSignedIn) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = if (state.googleSignedIn) Icons.Default.CloudDone else Icons.Default.CloudSync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "บัญชี Google & ซิงค์ Google Sheets",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (state.googleSignedIn) {
                    val displayLabel = buildString {
                        if (state.googleAccountName.isNotBlank()) append(state.googleAccountName)
                        if (state.googleAccountEmail.isNotBlank()) {
                            if (isNotEmpty()) append(" • ")
                            append(state.googleAccountEmail)
                        }
                    }.ifBlank { "เชื่อมต่อบัญชี Gmail แล้ว" }

                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    Text(
                        text = "เข้าสู่ระบบด้วย Gmail ครั้งเดียว เพื่อดึงไฟล์ ${state.activeYear}_CarHub และค่าตั้งเดิมจาก drive.google.com กลับมาทันที (ลบ Demo อัตโนมัติ)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text(
                    text = if (state.lastCloudSyncTime.isNotBlank()) {
                        "ซิงค์ล่าสุด: ${state.lastCloudSyncTime} (${state.activeYear}_CarHub 12 แท็บ <-> Money Expense Hub)"
                    } else {
                        "ซิงค์ 2 ทาง มือถือ <-> จอรถ <-> คอมพิวเตอร์ <-> Money Expense Hub (Google Sheets API v4)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.lastCloudSyncTime.isNotBlank()) {
                        MaterialTheme.colorScheme.primary
                    } else if (state.googleSignedIn) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )

                if (state.googleSignedIn) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !state.isGoogleAuthBusy && !state.isCloudSyncing,
                            onClick = { launchGoogleDriveSignIn() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            if (state.isGoogleAuthBusy || state.isCloudSyncing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text("ซิงค์ Drive & Sheets ทันที", maxLines = 1)
                        }
                        OutlinedButton(
                            enabled = !state.isGoogleAuthBusy && !state.isCloudSyncing,
                            onClick = onSignOutGoogle,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("ออกจากระบบ")
                        }
                    }
                } else {
                    Button(
                        enabled = !state.isGoogleAuthBusy && !state.isCloudSyncing,
                        onClick = { launchGoogleDriveSignIn() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) {
                        if (state.isGoogleAuthBusy || state.isCloudSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("กำลังเชื่อมต่อบัญชี Google & Drive...")
                        } else {
                            Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("เข้าสู่ระบบด้วย Gmail (Google Drive)", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ซิงค์ขึ้น Google Sheets อัตโนมัติเมื่อบันทึกข้อมูล",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = autoSyncDraft,
                        onCheckedChange = {
                            autoSyncDraft = it
                            onSaveCloudSyncSettings(sheetIdDraft, gasUrlDraft, it)
                        },
                    )
                }

                if (state.cloudSpreadsheetId.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        FilledTonalButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("CarHub Sheet ID", state.cloudSpreadsheetId))
                                Toast.makeText(context, "คัดลอก Sheet ID แล้ว (วางใน Money Expense -> Hub Center)", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("คัดลอก ID ไปเชื่อม Hub", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://docs.google.com/spreadsheets/d/${state.cloudSpreadsheetId}/edit"))
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("เปิด Google Sheet", maxLines = 1)
                        }
                    }
                }

                OutlinedButton(
                    onClick = { showAdvancedSyncFallback = !showAdvancedSyncFallback },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(
                        text = "ตั้งค่า URL ขั้นสูง (Apps Script Fallback)",
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (showAdvancedSyncFallback) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                    )
                }

                if (showAdvancedSyncFallback) {
                    OutlinedTextField(
                        value = gasUrlDraft,
                        onValueChange = { gasUrlDraft = it },
                        label = { Text("Apps Script Web App URL (ซิงค์ 2 ทาง Push & Pull)") },
                        placeholder = { Text("https://script.google.com/macros/s/.../exec") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = sheetIdDraft,
                        onValueChange = { nextValue ->
                            val trimmed = nextValue.trim()
                            if (trimmed.startsWith("https://script.google.com/")) {
                                gasUrlDraft = trimmed
                                if (sheetIdDraft.startsWith("AKfycb")) {
                                    sheetIdDraft = ""
                                }
                                Toast.makeText(context, "ย้ายลิงก์ Apps Script ไปช่อง URL ให้อัตโนมัติแล้ว", Toast.LENGTH_SHORT).show()
                            } else {
                                sheetIdDraft = nextValue
                            }
                        },
                        label = { Text("Google Spreadsheet ID หรือ URL (ใช้เชื่อม Money Expense)") },
                        placeholder = { Text("สร้างอัตโนมัติเมื่อซิงค์ครั้งแรก") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !state.isCloudSyncing,
                            onClick = { onSaveCloudSyncSettings(sheetIdDraft, gasUrlDraft, autoSyncDraft) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text(if (state.isCloudSyncing) "กำลังซิงค์..." else "บันทึก & ซิงค์ทันที")
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("CarHub Apps Script", CarHubAppsScriptTemplate.getCode()))
                                Toast.makeText(context, "คัดลอกโค้ด Apps Script แล้ว (นำไปวางที่ script.google.com)", Toast.LENGTH_LONG).show()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("คัดลอกสคริปต์")
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun YearlyRolloverSettingsCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "สมุดงานประจำปี & ข้ามปีอัตโนมัติ (${state.activeYear}_CarHub)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.availableYears.forEach { yr ->
                        FilterChip(
                            selected = state.activeYear == yr,
                            onClick = { onSelectYear(yr) },
                            label = { Text("${yr}_CarHub", fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                Button(
                    onClick = { onRolloverYear(state.activeYear + 1) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text("ยกยอดขึ้นปี ${state.activeYear + 1}_CarHub")
                }
            }
        }
    }

    @Composable
    fun FuelioImporterSettingsCard() {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "นำเข้าข้อมูล Fuelio CSV & สำรองไฟล์ JSON 12 แท็บ",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "รองรับไฟล์ vehicle-1-sync.csv ทั้ง 7 หมวด แยกปี Archive อัตโนมัติ ล้างวันที่ 2011-01-01 และตรวจความผิดปกติเลขไมล์ก่อนบันทึก",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { csvPickerLauncher.launch(arrayOf("text/*", "application/csv", "*/*")) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("เลือกไฟล์ Fuelio CSV")
                    }
                    OutlinedButton(
                        onClick = onExportDriveSyncJson,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("ส่งออก JSON 12 แท็บ")
                    }
                }
                state.lastDriveExportJson?.let { json ->
                    Text(
                        text = "ไฟล์ส่งออกล่าสุด ${state.activeYear}_CarHub (${json.lines().size} บรรทัด):\n${json.take(450)}...",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }

    @Composable
    fun DemoDataSettingsCard() {
        if (state.hasDemoData) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "กำลังมีข้อมูลตัวอย่าง (Demo Data)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = "ลบข้อมูลตัวอย่างทั้งหมด (รถ, พื้นที่, เอกสาร, ประวัติ) เพื่อเริ่มใช้งานข้อมูลจริง",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Button(
                        onClick = { showClearDemoConfirm = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ลบ Demo ทั้งหมด")
                    }
                }
            }
        }
    }

    fun LazyListScope.vehicleManagementItems() {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "รถยนต์ที่บันทึกไว้ (${state.vehicles.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                FilledTonalButton(
                    onClick = {
                        editingVehicle = null
                        showVehicleDialog = true
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("+ เพิ่มรถ", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (state.vehicles.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ยังไม่มีรถยนต์ในระบบ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = {
                                editingVehicle = null
                                showVehicleDialog = true
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("+ เพิ่มรถคันแรก")
                        }
                    }
                }
            }
        } else {
            items(state.vehicles, key = { it.id }) { v ->
                val isDemo = SeedFixtures.isDemoId(v.id)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${v.name} (${v.plateNumber.ifBlank { "-" }})",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${v.makeModel.ifBlank { "-" }} • ${v.fuelMode.name} • ODO เริ่มต้น ${formatCurrencyComma(v.resolvedInitialOdoKm())} → ปัจจุบัน ${formatCurrencyComma(v.currentOdoKm)} km • GPS Ratio ×${"%.4f".format(v.odoScaleRatio)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            val btDisplay = if (v.btStereoName.isNotBlank() || v.btStereoMac.isNotBlank()) {
                                "${v.btStereoName.ifBlank { "BT" }} (${v.btStereoMac.ifBlank { "-" }})"
                            } else {
                                "ยังไม่ผูก"
                            }
                            Text(
                                text = "Stereo BT: $btDisplay • OBD: ${v.obdConnectionType.name}${if (v.obdAddress.isNotBlank()) " ${v.obdAddress}" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (v.isPrimary) {
                                    Text(
                                        text = "รถหลัก (AA) • ",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (isDemo) {
                                    Text(
                                        text = "DEMO",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                        if (state.vehicles.size > 1) {
                            IconButton(onClick = { onSetPrimaryVehicle(v.id) }) {
                                Icon(
                                    imageVector = if (v.isPrimary) Icons.Default.Star else Icons.Outlined.StarBorder,
                                    contentDescription = "ตั้งเป็นรถหลัก",
                                    tint = if (v.isPrimary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                editingVehicle = v
                                showVehicleDialog = true
                            },
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "แก้ไขรถ")
                        }
                        IconButton(onClick = { deletingVehicle = v }) {
                            Icon(Icons.Default.Delete, contentDescription = "ลบรถ", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    fun LazyListScope.geofenceManagementItems() {
        val safeZones = state.geofences.filter { it.labelType != GeofenceLabelType.FREQUENT }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "พื้นที่บ้าน / ที่ทำงาน (${safeZones.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                FilledTonalButton(
                    onClick = {
                        editingGeofence = null
                        showGeofenceDialog = true
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("+ เพิ่มพื้นที่", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (safeZones.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ยังไม่มีพื้นที่ Geofence",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = {
                                editingGeofence = null
                                showGeofenceDialog = true
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("ปักหมุดบนแผนที่")
                        }
                    }
                }
            }
        } else {
            items(safeZones, key = { it.id }) { g ->
                val isDemo = SeedFixtures.isDemoId(g.id)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${g.name} [${g.labelType.name}]", fontWeight = FontWeight.Bold)
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "รัศมี ${g.radiusMeters.toInt()}m • ซ่อนแจ้งเตือน: %s • (%.4f, %.4f)",
                                    if (g.suppressParkingNotification) "เปิด" else "ปิด",
                                    g.lat,
                                    g.lng,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (isDemo) {
                                Text(
                                    text = "DEMO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                editingGeofence = g
                                showGeofenceDialog = true
                            },
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "แก้ไข Geofence")
                        }
                        IconButton(onClick = { deletingGeofence = g }) {
                            Icon(Icons.Default.Delete, contentDescription = "ลบ Geofence", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Sticky 4-Category Segmented Filter Chip Bar (ECRS Priority Redesign)
        Surface(
            tonalElevation = 2.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (windowSpec.isTwoPane) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SettingsCategory.entries.forEach { category ->
                        val label = when (category) {
                            SettingsCategory.VEHICLE_BLUETOOTH -> "${category.labelTh} (${state.vehicles.size})"
                            else -> category.labelTh
                        }
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { selectedCategory = category },
                            label = {
                                Text(
                                    text = label,
                                    fontWeight = if (selectedCategory == category) FontWeight.Bold else FontWeight.SemiBold,
                                )
                            },
                            modifier = Modifier.heightIn(min = minChipTouchDp.dp),
                        )
                    }
                }
            } else {
                // 2x2 grid on Phone Portrait so all 4 ECRS categories are 100% visible without hidden horizontal scrolling
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SettingsCategory.entries.chunked(2).forEach { rowCats ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowCats.forEach { category ->
                                val label = when (category) {
                                    SettingsCategory.VEHICLE_BLUETOOTH -> "${category.labelTh} (${state.vehicles.size})"
                                    else -> category.labelTh
                                }
                                FilterChip(
                                    selected = selectedCategory == category,
                                    onClick = { selectedCategory = category },
                                    label = {
                                        Text(
                                            text = label,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = if (selectedCategory == category) FontWeight.Bold else FontWeight.SemiBold,
                                        )
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (windowSpec.isTwoPane) {
            Row(
                modifier = Modifier.fillMaxSize().padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (selectedCategory) {
                    SettingsCategory.SYNC_UPDATE -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { GoogleSyncAndCloudCard() }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { OtaUpdateCard() }
                        }
                    }

                    SettingsCategory.VEHICLE_BLUETOOTH -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            vehicleManagementItems()
                            geofenceManagementItems()
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { BluetoothAndAutoDriveCard() }
                        }
                    }

                    SettingsCategory.HEAD_UNIT_AI -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { HeadUnitSettingsCard() }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { MpassAndGeminiAiCard() }
                        }
                    }

                    SettingsCategory.DATA_ROLLOVER -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { YearlyRolloverSettingsCard() }
                            if (state.hasDemoData) {
                                item { DemoDataSettingsCard() }
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { FuelioImporterSettingsCard() }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (selectedCategory) {
                    SettingsCategory.SYNC_UPDATE -> {
                        item { GoogleSyncAndCloudCard() }
                        item { OtaUpdateCard() }
                    }

                    SettingsCategory.VEHICLE_BLUETOOTH -> {
                        vehicleManagementItems()
                        item { BluetoothAndAutoDriveCard() }
                        geofenceManagementItems()
                    }

                    SettingsCategory.HEAD_UNIT_AI -> {
                        item { HeadUnitSettingsCard() }
                        item { MpassAndGeminiAiCard() }
                    }

                    SettingsCategory.DATA_ROLLOVER -> {
                        if (state.hasDemoData) {
                            item { DemoDataSettingsCard() }
                        }
                        item { YearlyRolloverSettingsCard() }
                        item { FuelioImporterSettingsCard() }
                    }
                }
            }
        }
    }

    state.pendingFuelioImport?.let { preview ->
        AlertDialog(
            onDismissRequest = onCancelFuelioImport,
            title = { Text("Fuelio CSV Import Review") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Sections: ${preview.sectionsParsed.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                    Text("Active ${preview.activeYear}: ${preview.activeFuelLogs.size} fuel, ${preview.activeMaintenanceLogs.size} maint, ${preview.activeTollsOther.size} tolls")
                    Text("Archive (<${preview.activeYear}): ${preview.archiveFuelLogs.size} fuel, ${preview.archiveMaintenanceLogs.size} maint")
                    Text("Cleaned: ${preview.deduplicatedCostCount} duplicates, ${preview.mergedReminderCount} reminders, ${preview.stripped2011DatesCount} 2011-01-01 dates")
                    if (preview.anomalies.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Anomalies Flagged (${preview.anomalies.size}):", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        preview.anomalies.take(4).forEach { a ->
                            Text("• Row ${a.rowNumber} (${a.date}): ${a.reason}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = onApplyFuelioImport) { Text("Apply Import") } },
            dismissButton = { TextButton(onClick = onCancelFuelioImport) { Text("Cancel") } },
        )
    }

    if (showAutoStartBtPicker) {
        val targetVehicle = state.activeVehicle
        if (targetVehicle == null) {
            showAutoStartBtPicker = false
        } else {
            BluetoothDevicePickerDialog(
                mode = BluetoothPickerMode.CAR_STEREO,
                selectedMac = targetVehicle.btStereoMac,
                onDismiss = { showAutoStartBtPicker = false },
                onSelectDevice = { pickedName, pickedMac ->
                    onUpdateVehicleCarBluetooth(targetVehicle.id, pickedName, pickedMac)
                    showAutoStartBtPicker = false
                },
                onClearSelection = {
                    onUpdateVehicleCarBluetooth(targetVehicle.id, "", "")
                },
            )
        }
    }

    if (showClearDemoConfirm) {
        AlertDialog(
            onDismissRequest = { showClearDemoConfirm = false },
            title = { Text("ลบข้อมูล Demo ทั้งหมด?") },
            text = {
                Text("ระบบจะลบรถตัวอย่าง, Geofence ตัวอย่าง, เอกสารฉุกเฉินตัวอย่าง และประวัติ Demo ทั้งหมด (ข้อมูลที่คุณเพิ่มเองจะยังคงอยู่ครบ)")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllDemoData()
                        showClearDemoConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ยืนยันลบ Demo")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDemoConfirm = false }) { Text("ยกเลิก") }
            },
        )
    }

    deletingVehicle?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingVehicle = null },
            title = { Text("ลบข้อมูลรถยนต์?") },
            text = {
                Text("ยืนยันลบ \"${target.name}\" (${target.plateNumber}) และประวัติทั้งหมดของรถคันนี้ (น้ำมัน, ทริป, ซ่อมบำรุง, จอดรถ)?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteVehicle(target.id)
                        deletingVehicle = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ลบรถ")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingVehicle = null }) { Text("ยกเลิก") }
            },
        )
    }

    deletingGeofence?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingGeofence = null },
            title = { Text("ลบ Geofence?") },
            text = { Text("ยืนยันลบพื้นที่ \"${target.name}\" [${target.labelType.name}]?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteGeofence(target.id)
                        deletingGeofence = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("ลบพื้นที่")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingGeofence = null }) { Text("ยกเลิก") }
            },
        )
    }

    if (showVehicleDialog) {
        VehicleFormDialog(
            initialVehicle = editingVehicle,
            onDismiss = {
                showVehicleDialog = false
                editingVehicle = null
            },
            onSave = { name, plate, model, mode, initialOdo, currentOdo, tank, ticks, btName, btMac, obdType, obdAddr, allowHalf ->
                val target = editingVehicle
                if (target != null) {
                    onUpdateVehicle(target, name, plate, model, mode, initialOdo, currentOdo, tank, ticks, btName, btMac, obdType, obdAddr, allowHalf)
                } else {
                    onAddVehicle(name, plate, model, mode, initialOdo, tank, ticks, btName, btMac, obdType, obdAddr, allowHalf)
                }
                showVehicleDialog = false
                editingVehicle = null
            },
        )
    }

    if (showGeofenceDialog) {
        GeofenceMapPickerDialog(
            initialGeofence = editingGeofence,
            onDismiss = {
                showGeofenceDialog = false
                editingGeofence = null
            },
            onSave = { name, type, lat, lng, radius, suppressAlert ->
                val target = editingGeofence
                if (target != null) {
                    onUpdateGeofence(target, name, type, lat, lng, radius, suppressAlert)
                } else {
                    onAddGeofence(name, type, lat, lng, radius, suppressAlert)
                }
                showGeofenceDialog = false
                editingGeofence = null
            },
        )
    }
}

@Composable
private fun VehicleFormDialog(
    initialVehicle: VehicleEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, VehicleFuelMode, Double, Double, Double, Int, String, String, ObdConnectionType, String, Boolean) -> Unit,
) {
    fun formatOdoInput(km: Double?): String {
        val v = km ?: return "0"
        return if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()
    }

    var name by remember(initialVehicle) { mutableStateOf(initialVehicle?.name ?: "") }
    var plate by remember(initialVehicle) { mutableStateOf(initialVehicle?.plateNumber ?: "") }
    var model by remember(initialVehicle) { mutableStateOf(initialVehicle?.makeModel ?: "") }
    var fuelMode by remember(initialVehicle) { mutableStateOf(initialVehicle?.fuelMode ?: VehicleFuelMode.GASOLINE) }
    var initialOdo by remember(initialVehicle) {
        mutableStateOf(formatOdoInput(initialVehicle?.resolvedInitialOdoKm()))
    }
    var currentOdo by remember(initialVehicle) {
        mutableStateOf(formatOdoInput(initialVehicle?.currentOdoKm))
    }
    var tank by remember(initialVehicle) {
        mutableStateOf(initialVehicle?.tankCapacityLiters?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() } ?: "45")
    }
    var ticks by remember(initialVehicle) { mutableStateOf(initialVehicle?.gaugeTotalTicks?.toString() ?: "10") }
    var allowHalfTicks by remember(initialVehicle) { mutableStateOf(initialVehicle?.gaugeAllowHalfTicks ?: true) }
    var btName by remember(initialVehicle) { mutableStateOf(initialVehicle?.btStereoName ?: "") }
    var btMac by remember(initialVehicle) { mutableStateOf(initialVehicle?.btStereoMac ?: "") }
    var obdType by remember(initialVehicle) { mutableStateOf(initialVehicle?.obdConnectionType ?: ObdConnectionType.BLUETOOTH_SPP) }
    var obdAddr by remember(initialVehicle) { mutableStateOf(initialVehicle?.obdAddress ?: "") }

    var activeBtPickerMode by remember { mutableStateOf<BluetoothPickerMode?>(null) }
    var showManualBtFields by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialVehicle == null) "เพิ่มรถยนต์ใหม่" else "แก้ไขข้อมูลรถยนต์") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("ชื่อเรียก (เช่น รถเก๋ง, รถบ้าน)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = plate,
                    onValueChange = { plate = it },
                    label = { Text("ทะเบียนรถ") },
                    placeholder = { Text("เช่น กข 1234") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("ยี่ห้อ / รุ่น / ปี") },
                    placeholder = { Text("เช่น Honda Civic e:HEV 2024") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleFuelMode.entries.forEach { m ->
                        FilterChip(selected = fuelMode == m, onClick = { fuelMode = m }, label = { Text(m.name) })
                    }
                }
                OutlinedTextField(
                    value = initialOdo,
                    onValueChange = { next ->
                        initialOdo = next
                        if (initialVehicle == null) {
                            currentOdo = next
                        }
                    },
                    label = { Text("เลขไมล์เริ่มต้น (Starting ODO - กม.)") },
                    placeholder = { Text("เช่น 240000 (ไมล์หน้าปัดวันที่เริ่มใช้แอป)") },
                    supportingText = {
                        Text("จุดตั้งต้นเลขไมล์รถคันนี้ (ไม่นับรวมเป็นระยะทางวิ่งในกราฟ)")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                if (initialVehicle != null) {
                    OutlinedTextField(
                        value = currentOdo,
                        onValueChange = { currentOdo = it },
                        label = { Text("เลขไมล์ปัจจุบัน (Current ODO - กม.)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = tank,
                        onValueChange = { tank = it },
                        label = { Text("ความจุถัง/แบต (L/kWh)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = ticks,
                        onValueChange = { ticks = it },
                        label = { Text("จำนวนขีดเกจ") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(6, 8, 10, 12, 16).forEach { preset ->
                        FilterChip(
                            selected = ticks.toIntOrNull() == preset,
                            onClick = { ticks = preset.toString() },
                            label = { Text("$preset ขีด") },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("รองรับขีดครึ่ง (0.5 ขีด)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "ปิดสำหรับเกจดิจิทัลเต็มขีด เช่น 8 ขีด",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = allowHalfTicks, onCheckedChange = { allowHalfTicks = it })
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Bluetooth เครื่องเสียงรถ (Auto Trip & Park)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (btName.isNotBlank() || btMac.isNotBlank()) {
                                "${btName.ifBlank { "BT" }} (${btMac.ifBlank { "-" }})"
                            } else {
                                "ยังไม่ได้เลือกอุปกรณ์ Bluetooth"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FilledTonalButton(
                            onClick = { activeBtPickerMode = BluetoothPickerMode.CAR_STEREO },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("เลือก Bluetooth จากในเครื่อง")
                        }
                        TextButton(
                            onClick = { showManualBtFields = !showManualBtFields },
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Text(if (showManualBtFields) "ซ่อนช่องกรอกเอง" else "กรอกชื่อ / MAC เอง")
                        }
                        if (showManualBtFields) {
                            OutlinedTextField(
                                value = btName,
                                onValueChange = { btName = it },
                                label = { Text("Car Stereo BT Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = btMac,
                                onValueChange = { btMac = it },
                                label = { Text("Car Stereo BT MAC") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                Text("การเชื่อมต่อ OBD-II", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ObdConnectionType.entries.forEach { t ->
                        FilterChip(
                            selected = obdType == t,
                            onClick = {
                                obdType = t
                                if (t == ObdConnectionType.WIFI_TCP && obdAddr.isBlank()) {
                                    obdAddr = "192.168.0.10:35000"
                                }
                            },
                            label = { Text(t.name) },
                        )
                    }
                }

                when (obdType) {
                    ObdConnectionType.BLUETOOTH_SPP,
                    ObdConnectionType.BLE_GATT -> {
                        OutlinedButton(
                            onClick = { activeBtPickerMode = BluetoothPickerMode.OBD_ADAPTER },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Sensors, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (obdAddr.isNotBlank()) "OBD BT: $obdAddr (เปลี่ยน)" else "เลือก Bluetooth OBD-II จากในเครื่อง"
                            )
                        }
                        if (showManualBtFields) {
                            OutlinedTextField(
                                value = obdAddr,
                                onValueChange = { obdAddr = it },
                                label = { Text("OBD MAC Address") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    ObdConnectionType.WIFI_TCP -> {
                        OutlinedTextField(
                            value = obdAddr,
                            onValueChange = { obdAddr = it },
                            label = { Text("OBD Wi-Fi IP:Port") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    ObdConnectionType.MOCK -> Unit
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = {
                    val cleanObdAddr = if (obdType == ObdConnectionType.MOCK) "" else obdAddr.trim()
                    val parsedInitial = initialOdo.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                    val parsedCurrent = if (initialVehicle == null) {
                        parsedInitial
                    } else {
                        maxOf(parsedInitial, currentOdo.toDoubleOrNull() ?: parsedInitial)
                    }
                    onSave(
                        name.trim(),
                        plate.trim(),
                        model.trim(),
                        fuelMode,
                        parsedInitial,
                        parsedCurrent,
                        tank.toDoubleOrNull() ?: 45.0,
                        ticks.toIntOrNull() ?: 10,
                        btName.trim(),
                        btMac.trim(),
                        obdType,
                        cleanObdAddr,
                        allowHalfTicks,
                    )
                },
            ) { Text("บันทึก") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ยกเลิก") } },
    )

    activeBtPickerMode?.let { mode ->
        BluetoothDevicePickerDialog(
            mode = mode,
            selectedMac = if (mode == BluetoothPickerMode.CAR_STEREO) btMac else obdAddr,
            onDismiss = { activeBtPickerMode = null },
            onSelectDevice = { pickedName, pickedMac ->
                when (mode) {
                    BluetoothPickerMode.CAR_STEREO -> {
                        btName = pickedName
                        btMac = pickedMac
                    }
                    BluetoothPickerMode.OBD_ADAPTER -> {
                        obdAddr = pickedMac
                    }
                }
                activeBtPickerMode = null
            },
            onClearSelection = {
                when (mode) {
                    BluetoothPickerMode.CAR_STEREO -> {
                        btName = ""
                        btMac = ""
                    }
                    BluetoothPickerMode.OBD_ADAPTER -> {
                        obdAddr = ""
                    }
                }
            },
        )
    }
}
