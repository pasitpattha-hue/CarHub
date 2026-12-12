package com.carhub.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.ui.viewmodel.CarHubTab
import com.carhub.app.ui.viewmodel.CarHubViewModel
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarHubMainScreen(
    viewModel: CarHubViewModel,
    initialTab: CarHubTab = CarHubTab.DASHBOARD,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var currentTab by remember(initialTab) { mutableStateOf(initialTab) }
    var showVehicleMenu by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
        }
    }

    val isCloudConfigured = state.cloudGasUrl.isNotBlank() || state.cloudSpreadsheetId.isNotBlank()

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            if (currentTab == CarHubTab.DASHBOARD) {
                FloatingActionButton(
                    onClick = { currentTab = CarHubTab.FUEL },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "บันทึกเติมเชื้อเพลิง")
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.DirectionsCar,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text("CarHub", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                            val ratioStr = state.activeVehicle?.odoScaleRatio?.let { "×${"%.3f".format(it)}" } ?: ""
                            Text(
                                text = "ปี ${state.activeYear} • ${state.activeVehicle?.plateNumber?.ifBlank { state.activeVehicle?.name } ?: "เพิ่มรถ"} $ratioStr",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.toggleThemeMode() }) {
                        Icon(
                            imageVector = if (state.themeMode == "dark") Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "สลับโหมดมืด/สว่าง",
                            tint = if (state.themeMode == "dark") Color(0xFFFBBF24) else LocalContentColor.current,
                        )
                    }
                    IconButton(
                        onClick = {
                            if (isCloudConfigured) {
                                viewModel.syncCloudNow()
                            } else {
                                currentTab = CarHubTab.SETTINGS
                            }
                        }
                    ) {
                        Icon(
                            imageVector = when {
                                state.isCloudSyncing -> Icons.Default.CloudSync
                                isCloudConfigured -> Icons.Default.CloudDone
                                else -> Icons.Default.CloudOff
                            },
                            contentDescription = "ซิงค์ Google Sheets",
                            tint = if (isCloudConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { currentTab = CarHubTab.OBD }) {
                        Icon(
                            imageVector = Icons.Default.Sensors,
                            contentDescription = "OBD & DTC",
                            tint = if (currentTab == CarHubTab.OBD) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                    IconButton(onClick = { currentTab = CarHubTab.EMERGENCY }) {
                        Icon(
                            imageVector = Icons.Default.Emergency,
                            contentDescription = "บัตรฉุกเฉิน 2 วินาที",
                            tint = if (currentTab == CarHubTab.EMERGENCY) Color(0xFFEF4444) else Color(0xFFF87171),
                        )
                    }
                    Box {
                        TextButton(
                            onClick = { showVehicleMenu = true },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                        ) {
                            Text("${state.activeYear}", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                        }
                        DropdownMenu(expanded = showVehicleMenu, onDismissRequest = { showVehicleMenu = false }) {
                            state.vehicles.forEach { v ->
                                DropdownMenuItem(
                                    text = { Text("${v.name} (${v.plateNumber})") },
                                    onClick = {
                                        viewModel.selectVehicle(v.id)
                                        showVehicleMenu = false
                                    },
                                )
                            }
                            state.availableYears.forEach { yr ->
                                DropdownMenuItem(
                                    text = { Text("สมุดงาน: ${yr}_CarHub") },
                                    onClick = {
                                        viewModel.selectYear(yr)
                                        showVehicleMenu = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val navItems = listOf(
                    Triple(CarHubTab.DASHBOARD, Icons.Default.Home, "ภาพรวม"),
                    Triple(CarHubTab.FUEL, Icons.Default.LocalGasStation, "เชื้อเพลิง"),
                    Triple(CarHubTab.MAINTENANCE, Icons.Default.Build, "ซ่อมบำรุง"),
                    Triple(CarHubTab.TRIPS_PARKING, Icons.Default.DirectionsCar, "ทริป & จอด"),
                    Triple(CarHubTab.SETTINGS, Icons.Default.Settings, "ตั้งค่า"),
                )
                navItems.forEach { (tab, icon, label) ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, maxLines = 1, softWrap = false, fontSize = 11.sp) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (currentTab) {
                CarHubTab.DASHBOARD -> DashboardScreen(
                    state = state,
                    onNavigate = { currentTab = it },
                    onRolloverYear = viewModel::performYearlyRollover,
                    onStartDriveTrip = viewModel::startManualDriveTrip,
                    onStopDriveTrip = { viewModel.stopActiveDriveTrip(saveParking = true) },
                    onQuickWash = {
                        viewModel.logTollOrOther(
                            category = TollOtherCategory.CAR_WASH,
                            title = "Quick Car Wash",
                            amount = 280.0,
                            date = LocalDate.now().toString(),
                            note = "Quick logged from Dashboard",
                        )
                    },
                    onQuickSaveParking = {
                        viewModel.saveManualParkingSpot(13.7465, 100.5347, "Quick Saved Spot", 120)
                    },
                )

                CarHubTab.FUEL -> FuelLogScreen(
                    state = state,
                    onReadObdFuelTicks = { viewModel.pollObdSnapshot() },
                    onAddFuelLog = viewModel::addFuelLog,
                )

                CarHubTab.MAINTENANCE -> MaintenanceScreen(
                    state = state,
                    onLogSplitMaintenance = viewModel::logSplitMaintenance,
                    onLogTollOrWash = viewModel::logTollOrOther,
                    onDeleteSchedule = viewModel::deleteMaintenanceSchedule,
                )

                CarHubTab.TRIPS_PARKING -> TripsParkingScreen(
                    state = state,
                    onStartDriveTrip = viewModel::startManualDriveTrip,
                    onStopDriveTrip = { viewModel.stopActiveDriveTrip(saveParking = true) },
                    onReconcileTrips = viewModel::reconcilePendingTrips,
                    onSaveParking = viewModel::saveManualParkingSpot,
                    onUpdateParkingDetails = viewModel::attachParkingPhotoOrDetails,
                )

                CarHubTab.OBD -> ObdDiagnosticsScreen(
                    state = state,
                    onPollObd = viewModel::pollObdSnapshot,
                    onScanDtcs = viewModel::scanDtcCodes,
                    onRequestClearDtc = viewModel::requestDtcClearToken,
                    onConfirmClearDtc = viewModel::confirmClearDtc,
                    onCancelClearDtc = viewModel::cancelDtcClear,
                )

                CarHubTab.EMERGENCY -> EmergencyWalletScreen(
                    state = state,
                    onAddDoc = viewModel::addEmergencyDoc,
                    onDeleteDoc = viewModel::deleteEmergencyDoc,
                )

                CarHubTab.SETTINGS -> SettingsScreen(
                    state = state,
                    onSelectYear = viewModel::selectYear,
                    onRolloverYear = viewModel::performYearlyRollover,
                    onSetAutoTripOnBluetooth = viewModel::setAutoTripOnBluetooth,
                    onSetAutoTripOnAndroidAuto = viewModel::setAutoTripOnAndroidAuto,
                    onSetAutoParkingOnAndroidAuto = viewModel::setAutoParkingOnAndroidAuto,
                    onSetHomeOdoPromptEnabled = viewModel::setHomeOdoPromptEnabled,
                    onTriggerHomeOdoPrompt = viewModel::triggerManualHomeOdoPrompt,
                    onSaveCloudSyncSettings = viewModel::saveCloudSyncSettings,
                    onSyncCloudNow = viewModel::syncCloudNow,
                    onAddVehicle = viewModel::addVehicle,
                    onUpdateVehicle = viewModel::updateVehicle,
                    onSetPrimaryVehicle = viewModel::setPrimaryVehicle,
                    onDeleteVehicle = viewModel::deleteVehicle,
                    onAddGeofence = viewModel::addGeofence,
                    onUpdateGeofence = viewModel::updateGeofence,
                    onDeleteGeofence = viewModel::deleteGeofence,
                    onClearAllDemoData = viewModel::clearAllDemoData,
                    onPreviewFuelioCsv = viewModel::previewFuelioImport,
                    onApplyFuelioImport = viewModel::applyPendingFuelioImport,
                    onCancelFuelioImport = viewModel::cancelFuelioImport,
                    onExportDriveSyncJson = viewModel::exportDriveSyncJson,
                )
            }
        }
    }

    state.pendingHomeOdoPrompt?.let { prompt ->
        var odoInput by remember(prompt.detectedAtIso) {
            mutableStateOf(
                if (prompt.estimatedOdoKm % 1.0 == 0.0) prompt.estimatedOdoKm.toInt().toString()
                else formatMoney2Dec(prompt.estimatedOdoKm)
            )
        }
        val parsedOdo = odoInput.replace(",", "").toDoubleOrNull()
        val previewRatio = remember(parsedOdo, prompt) {
            if (parsedOdo != null && parsedOdo > prompt.lastConfirmedOdoKm && prompt.pendingRawGpsKm >= 0.5) {
                val segScale = (parsedOdo - prompt.lastConfirmedOdoKm) / prompt.pendingRawGpsKm
                OdoReconciliationEngine.computeCalibratedOdoRatio(
                    previousRatio = prompt.currentRatio,
                    segmentScaleFactor = segScale,
                    sumRawGpsKm = prompt.pendingRawGpsKm,
                )
            } else {
                prompt.currentRatio
            }
        }

        AlertDialog(
            onDismissRequest = { viewModel.dismissHomeArrivalOdoPrompt() },
            title = {
                Text("ถึงเขต ${prompt.homeGeofenceName} แล้ว — บันทึกเลขไมล์ ODO", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${prompt.vehicleName} • ไมล์ยืนยันล่าสุด: ${formatMoney2Dec(prompt.lastConfirmedOdoKm)} km",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "ระยะ GPS สะสมรอบนี้: ${formatMoney2Dec(prompt.pendingRawGpsKm)} km (Ratio ปัจจุบัน ×${"%.4f".format(prompt.currentRatio)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = odoInput,
                        onValueChange = { odoInput = it },
                        label = { Text("เลขไมล์หน้าปัดรถจริง (km)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Ratio ใหม่ที่จะปรับเทียบ: ×${"%.4f".format(previewRatio)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = parsedOdo != null && parsedOdo >= prompt.lastConfirmedOdoKm,
                    onClick = { parsedOdo?.let(viewModel::submitHomeArrivalOdo) },
                ) {
                    Text("บันทึก ODO & ปรับ Ratio")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissHomeArrivalOdoPrompt() }) {
                    Text("ไว้ทีหลัง")
                }
            },
        )
    }
}
