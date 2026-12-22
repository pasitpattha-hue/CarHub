package com.carhub.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.domain.OdoReconciliationEngine
import com.carhub.app.service.HeadUnitDisplayMode
import com.carhub.app.service.HeadUnitRailSide
import com.carhub.app.ui.adaptive.CarHubWindowSpec
import com.carhub.app.ui.adaptive.rememberCarHubWindowSpec
import com.carhub.app.ui.components.CarTouchNumpadDialog
import com.carhub.app.ui.components.NumpadPreset
import com.carhub.app.ui.components.hasLocationPermission
import com.carhub.app.ui.components.isDeviceLocationEnabled
import com.carhub.app.ui.components.openAppPermissionSettings
import com.carhub.app.ui.components.openDeviceLocationSettings
import com.carhub.app.ui.components.requiredGpsPermissions
import com.carhub.app.ui.components.resolveCurrentGpsLocation
import com.carhub.app.ui.viewmodel.CarHubTab
import com.carhub.app.ui.viewmodel.CarHubUiState
import com.carhub.app.ui.viewmodel.CarHubViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private data class RailDestination(
    val tab: CarHubTab,
    val icon: ImageVector,
    val label: String,
    val badgeCount: Int = 0,
    val isAlertBadge: Boolean = false,
)

private enum class PendingGpsAction {
    NONE,
    START_TRIP,
    SAVE_PARKING,
    MAP_RECENTER,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarHubMainScreen(
    viewModel: CarHubViewModel,
    windowSpec: CarHubWindowSpec? = null,
    initialTab: CarHubTab = CarHubTab.DASHBOARD,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resolvedSpec = windowSpec ?: rememberCarHubWindowSpec(
        displayMode = state.headUnitDisplayMode,
        railSide = state.headUnitRailSide,
        avoidRightOverlays = state.avoidRightEdgeOverlays,
    )

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var currentTab by remember(initialTab) { mutableStateOf(initialTab) }
    var showVehicleMenu by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    var hasLocationPerm by remember { mutableStateOf(hasLocationPermission(context)) }
    var isLocationOn by remember { mutableStateOf(isDeviceLocationEnabled(context)) }
    var pendingGpsAction by remember { mutableStateOf(PendingGpsAction.NONE) }
    var hasAutoPromptedLocation by rememberSaveable { mutableStateOf(false) }

    val performSaveRealGpsParking: () -> Unit = {
        scope.launch {
            val loc = resolveCurrentGpsLocation(context)
            if (loc != null) {
                viewModel.saveManualParkingSpot(
                    lat = loc.latitude,
                    lng = loc.longitude,
                    floorZonePillar = "จุดจอด GPS",
                    timerMinutes = 120,
                )
            } else {
                val lastLat = state.activeDrive.lastLat
                val lastLng = state.activeDrive.lastLng
                if (lastLat != null && lastLng != null) {
                    viewModel.saveManualParkingSpot(
                        lat = lastLat,
                        lng = lastLng,
                        floorZonePillar = "จุดจอด (พิกัดล่าสุด)",
                        timerMinutes = 120,
                    )
                } else {
                    viewModel.markParkingAwaitingOdoCalibration("จุดจอดรถ")
                    snackbarHostState.showSnackbar("ไม่พบสัญญาณ GPS — ยังจับ ODO ต่อ แตะปรับเทียบเมื่อพร้อม")
                }
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val granted = hasLocationPermission(context)
        val enabled = isDeviceLocationEnabled(context)
        hasLocationPerm = granted
        isLocationOn = enabled
        val actionToRun = pendingGpsAction
        pendingGpsAction = PendingGpsAction.NONE

        if (granted) {
            if (!enabled) {
                scope.launch {
                    val res = snackbarHostState.showSnackbar(
                        message = "ได้รับสิทธิ์ GPS แล้ว แต่สวิตช์ GPS เครื่องปิดอยู่",
                        actionLabel = "เปิดตั้งค่า",
                        duration = SnackbarDuration.Long,
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        openDeviceLocationSettings(context)
                    }
                }
            }
            when (actionToRun) {
                PendingGpsAction.START_TRIP -> viewModel.startManualDriveTrip()
                PendingGpsAction.SAVE_PARKING -> performSaveRealGpsParking()
                PendingGpsAction.NONE, PendingGpsAction.MAP_RECENTER -> {
                    if (resolvedSpec.isAutomotiveSizing && state.autoTripOnHeadUnitBoot) {
                        viewModel.ensureHeadUnitAutoTripStarted()
                    }
                }
            }
        } else {
            scope.launch {
                val res = snackbarHostState.showSnackbar(
                    message = "ต้องอนุญาตสิทธิ์ตำแหน่ง (GPS) เพื่อใช้แผนที่และจับทริป",
                    actionLabel = "เปิดตั้งค่า",
                    duration = SnackbarDuration.Long,
                )
                if (res == SnackbarResult.ActionPerformed) {
                    openAppPermissionSettings(context)
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, resolvedSpec.isAutomotiveSizing, state.autoTripOnHeadUnitBoot) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = hasLocationPermission(context)
                hasLocationPerm = granted
                isLocationOn = isDeviceLocationEnabled(context)
                if (granted && resolvedSpec.isAutomotiveSizing && state.autoTripOnHeadUnitBoot) {
                    viewModel.ensureHeadUnitAutoTripStarted()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPerm && !hasAutoPromptedLocation) {
            hasAutoPromptedLocation = true
            locationPermissionLauncher.launch(requiredGpsPermissions())
        }
    }

    fun requestLocationOrRun(action: PendingGpsAction, onGranted: () -> Unit) {
        val granted = hasLocationPermission(context)
        val enabled = isDeviceLocationEnabled(context)
        hasLocationPerm = granted
        isLocationOn = enabled
        if (!granted) {
            pendingGpsAction = action
            locationPermissionLauncher.launch(requiredGpsPermissions())
            return
        }
        if (!enabled) {
            scope.launch {
                val res = snackbarHostState.showSnackbar(
                    message = "สวิตช์ GPS ของเครื่องปิดอยู่ — แตะเปิดตั้งค่าตำแหน่ง",
                    actionLabel = "เปิดตั้งค่า",
                    duration = SnackbarDuration.Long,
                )
                if (res == SnackbarResult.ActionPerformed) {
                    openDeviceLocationSettings(context)
                }
            }
        }
        onGranted()
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
        }
    }

    val isCloudConfigured = state.googleSignedIn || state.cloudGasUrl.isNotBlank() || state.cloudSpreadsheetId.isNotBlank()
    val urgentMaintCount = state.forecasts.count { it.isOverdue || it.isDueSoon }
    val activeDtcCount = state.dtcLogs.count { !it.isCleared } + (state.liveObdSnapshot?.alerts?.size ?: 0)
    val pendingWitnessCount = state.witnessCases.count {
        it.status != com.carhub.app.domain.WitnessCaseStatus.SUBMITTED_1584
    }

    val captureWitnessAction: () -> Unit = {
        scope.launch {
            val lat = state.activeDrive.lastLat
            val lng = state.activeDrive.lastLng
            if (lat != null && lng != null) {
                viewModel.captureTrafficWitnessNow(
                    lat = lat,
                    lng = lng,
                    speedKmh = state.activeDrive.liveSpeedKmh,
                    headingDeg = state.activeDrive.liveHeadingDeg,
                )
            } else {
                val loc = resolveCurrentGpsLocation(context)
                viewModel.captureTrafficWitnessNow(
                    lat = loc?.latitude,
                    lng = loc?.longitude,
                    speedKmh = loc?.speed?.times(3.6) ?: 0.0,
                    headingDeg = loc?.bearing,
                )
            }
        }
    }

    val saveRealGpsParking: () -> Unit = {
        requestLocationOrRun(PendingGpsAction.SAVE_PARKING, performSaveRealGpsParking)
    }
    val startManualTripWithPermission: () -> Unit = {
        requestLocationOrRun(PendingGpsAction.START_TRIP) {
            viewModel.startManualDriveTrip()
        }
    }

    @Composable
    fun renderCurrentTab(modifier: Modifier = Modifier) {
        Box(modifier = modifier.fillMaxSize()) {
            when (currentTab) {
                CarHubTab.DASHBOARD -> DashboardScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    hasLocationPermission = hasLocationPerm,
                    isLocationEnabled = isLocationOn,
                    onRequestLocationPermission = { requestLocationOrRun(PendingGpsAction.MAP_RECENTER) {} },
                    onOpenLocationSettings = { openDeviceLocationSettings(context) },
                    onNavigate = { currentTab = it },
                    onRolloverYear = viewModel::performYearlyRollover,
                    onStartDriveTrip = startManualTripWithPermission,
                    onStopDriveTrip = { viewModel.stopActiveDriveTrip(saveParking = true) },
                    onQuickWash = {
                        viewModel.addCustomMaintenanceEntry(
                            title = "ล้างรถ (Quick Wash)",
                            category = com.carhub.app.data.model.MaintenanceCategory.CARE_CLEANING,
                            date = LocalDate.now().toString(),
                            odometerKm = state.liveEstimatedOdoKm,
                            enableRecurrence = false,
                            intervalKm = null,
                            intervalMonths = null,
                            partsCost = 280.0,
                            laborCost = 0.0,
                            workshopName = "Quick Log",
                            note = "Quick logged from Dashboard",
                        )
                    },
                    onQuickSaveParking = saveRealGpsParking,
                    onReconcileTrips = viewModel::reconcilePendingTrips,
                    onLogQuickToll = viewModel::logTollOrOther,
                    onEnableHeadUnitAutoTrip = { viewModel.setAutoTripOnHeadUnitBoot(true) },
                    onSyncCloudNow = {
                        if (isCloudConfigured) {
                            viewModel.syncCloudNow()
                        } else {
                            currentTab = CarHubTab.SETTINGS
                        }
                    },
                    onCaptureWitness1584 = captureWitnessAction,
                    onSaveFrequentPlace = { draft ->
                        viewModel.saveFrequentPlace(
                            existingId = draft.existingId,
                            name = draft.name,
                            lat = draft.lat,
                            lng = draft.lng,
                            categoryKey = draft.categoryKey,
                            note = draft.note,
                            candidateKey = draft.candidateKey,
                        )
                    },
                    onDeleteFrequentPlace = viewModel::deleteGeofence,
                    onMarkPlaceOsmSubmitted = viewModel::markPlaceOsmSubmitted,
                    onDismissPlaceCandidate = viewModel::dismissPlaceCandidate,
                )

                CarHubTab.FUEL -> FuelLogScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    onReadObdFuelTicks = { viewModel.pollObdSnapshot() },
                    onAddFuelLog = viewModel::addFuelLog,
                    onUpdateGaugeConfig = viewModel::updateVehicleFuelGaugeConfig,
                )

                CarHubTab.MAINTENANCE -> MaintenanceScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    onLogSplitMaintenance = viewModel::logSplitMaintenance,
                    onAddCustomMaintenance = viewModel::addCustomMaintenanceEntry,
                    onSaveReceiptItems = viewModel::saveReceiptMaintenanceItems,
                    onSaveScannedPolicy = viewModel::saveScannedInsurancePolicy,
                    onDeleteSchedule = viewModel::deleteMaintenanceSchedule,
                    onClearAllSchedules = viewModel::clearAllMaintenanceSchedules,
                    onDeleteMaintenanceLog = viewModel::deleteMaintenanceLog,
                )

                CarHubTab.TRIPS_PARKING -> TripsParkingScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    hasLocationPermission = hasLocationPerm,
                    isLocationEnabled = isLocationOn,
                    onRequestLocationPermission = { requestLocationOrRun(PendingGpsAction.MAP_RECENTER) {} },
                    onOpenLocationSettings = { openDeviceLocationSettings(context) },
                    onStartDriveTrip = startManualTripWithPermission,
                    onStopDriveTrip = { viewModel.stopActiveDriveTrip(saveParking = true) },
                    onReconcileTrips = viewModel::reconcilePendingTrips,
                    onSaveParking = viewModel::saveManualParkingSpot,
                    onUpdateParkingDetails = viewModel::attachParkingPhotoOrDetails,
                    onLogTravelExpense = viewModel::logTollOrOther,
                )

                CarHubTab.OBD -> ObdDiagnosticsScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    onPollObd = viewModel::pollObdSnapshot,
                    onScanDtcs = viewModel::scanDtcCodes,
                    onRequestClearDtc = viewModel::requestDtcClearToken,
                    onConfirmClearDtc = viewModel::confirmClearDtc,
                    onCancelClearDtc = viewModel::cancelDtcClear,
                )

                CarHubTab.EMERGENCY -> EmergencyWalletScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    onAddDoc = viewModel::addEmergencyDoc,
                    onSaveScannedPolicy = viewModel::saveScannedInsurancePolicy,
                    onDeleteDoc = viewModel::deleteEmergencyDoc,
                    onCaptureWitnessNow = captureWitnessAction,
                    onImportWitnessMedia = { uri ->
                        viewModel.importManualWitnessMedia(
                            uri = uri,
                            lat = state.activeDrive.lastLat,
                            lng = state.activeDrive.lastLng,
                        )
                    },
                    onSetDvrFolderUri = viewModel::setDvrFolderTreeUri,
                    onSyncWitnessDrive = viewModel::syncWitnessViaDriveNow,
                    onSyncWitnessLan = viewModel::syncWitnessViaLan,
                    onDownloadWitnessVideo = viewModel::downloadWitnessVideo,
                    onRematchWitnessDvr = viewModel::rematchDvrForWitnessCase,
                    onUpdateWitnessCase = viewModel::updateWitnessCase,
                    onDeleteWitnessCase = viewModel::deleteWitnessCase,
                )

                CarHubTab.SETTINGS -> SettingsScreen(
                    state = state,
                    windowSpec = resolvedSpec,
                    onSelectYear = viewModel::selectYear,
                    onRolloverYear = viewModel::performYearlyRollover,
                    onSetAutoTripOnBluetooth = viewModel::setAutoTripOnBluetooth,
                    onSetAutoTripOnAndroidAuto = viewModel::setAutoTripOnAndroidAuto,
                    onSetAutoParkingOnAndroidAuto = viewModel::setAutoParkingOnAndroidAuto,
                    onSetHomeOdoPromptEnabled = viewModel::setHomeOdoPromptEnabled,
                    onTriggerHomeOdoPrompt = viewModel::triggerManualHomeOdoPrompt,
                    onUpdateVehicleCarBluetooth = viewModel::updateVehicleCarBluetooth,
                    onSaveCloudSyncSettings = viewModel::saveCloudSyncSettings,
                    onSyncCloudNow = viewModel::syncCloudNow,
                    onSetGoogleAuthBusy = viewModel::setGoogleAuthBusy,
                    onCompleteGoogleSignIn = viewModel::completeGoogleSignIn,
                    onReportGoogleAuthError = viewModel::reportGoogleAuthError,
                    onSignOutGoogle = viewModel::signOutGoogle,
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
                    onSetHeadUnitDisplayMode = viewModel::setHeadUnitDisplayMode,
                    onSetHeadUnitRailSide = viewModel::setHeadUnitRailSide,
                    onSetAvoidRightEdgeOverlays = viewModel::setAvoidRightEdgeOverlays,
                    onSetKeepScreenOnInCar = viewModel::setKeepScreenOnInCar,
                    onSetAutoTripOnHeadUnitBoot = viewModel::setAutoTripOnHeadUnitBoot,
                    onSetAutoCaptureTollNotifications = viewModel::setAutoCaptureTollNotifications,
                )
            }
        }
    }

    if (resolvedSpec.useSideRail) {
        val railDestinations = listOf(
            RailDestination(CarHubTab.DASHBOARD, Icons.Default.Home, "ค็อกพิท"),
            RailDestination(CarHubTab.FUEL, Icons.Default.LocalGasStation, "เชื้อเพลิง"),
            RailDestination(CarHubTab.TRIPS_PARKING, Icons.Default.DirectionsCar, "ทริป/จอด"),
            RailDestination(
                tab = CarHubTab.OBD,
                icon = Icons.Default.Sensors,
                label = "OBD",
                badgeCount = activeDtcCount,
                isAlertBadge = activeDtcCount > 0,
            ),
            RailDestination(
                tab = CarHubTab.MAINTENANCE,
                icon = Icons.Default.Build,
                label = "ซ่อมบำรุง",
                badgeCount = urgentMaintCount,
                isAlertBadge = urgentMaintCount > 0,
            ),
            RailDestination(
                tab = CarHubTab.EMERGENCY,
                icon = Icons.Default.Emergency,
                label = "ฉุกเฉิน",
                badgeCount = pendingWitnessCount,
                isAlertBadge = pendingWitnessCount > 0,
            ),
            RailDestination(CarHubTab.SETTINGS, Icons.Default.Settings, "ตั้งค่า"),
        )

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .systemBarsPadding()
                .padding(end = resolvedSpec.rightOverlaySafePaddingDp.dp),
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                AutomotiveTopStatusStrip(
                    state = state,
                    isCloudConfigured = isCloudConfigured,
                    showVehicleMenu = showVehicleMenu,
                    onShowVehicleMenuChange = { showVehicleMenu = it },
                    onSelectVehicle = viewModel::selectVehicle,
                    onSelectYear = viewModel::selectYear,
                    onToggleTheme = viewModel::toggleThemeMode,
                    onCloudAction = {
                        if (isCloudConfigured) viewModel.syncCloudNow() else currentTab = CarHubTab.SETTINGS
                    },
                    onCycleDisplayMode = viewModel::cycleHeadUnitDisplayMode,
                )

                Row(modifier = Modifier.fillMaxSize()) {
                    if (resolvedSpec.railSide == HeadUnitRailSide.LEFT) {
                        AutomotiveNavigationRail(
                            destinations = railDestinations,
                            currentTab = currentTab,
                            onSelectTab = { currentTab = it },
                        )
                        VerticalDivider()
                        renderCurrentTab(modifier = Modifier.weight(1f).fillMaxHeight())
                    } else {
                        renderCurrentTab(modifier = Modifier.weight(1f).fillMaxHeight())
                        VerticalDivider()
                        AutomotiveNavigationRail(
                            destinations = railDestinations,
                            currentTab = currentTab,
                            onSelectTab = { currentTab = it },
                        )
                    }
                }
            }
        }
    } else {
        val isMinimalSplitCockpit = resolvedSpec.layoutClass == com.carhub.app.ui.adaptive.CarHubLayoutClass.HEAD_UNIT_SPLIT &&
            currentTab == CarHubTab.DASHBOARD
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (!isMinimalSplitCockpit) TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DirectionsCar,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text("CarHub", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, softWrap = false)
                                val ratioStr = state.activeVehicle?.odoScaleRatio?.let { "×${"%.3f".format(it)}" } ?: ""
                                val plateOrName = state.activeVehicle?.plateNumber?.ifBlank { state.activeVehicle?.name } ?: "เพิ่มรถ"
                                Text(
                                    text = "$plateOrName $ratioStr".trim(),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = viewModel::cycleHeadUnitDisplayMode,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (state.headUnitDisplayMode == HeadUnitDisplayMode.HEAD_UNIT) {
                                    Icons.Default.Monitor
                                } else {
                                    Icons.Default.PhoneAndroid
                                },
                                contentDescription = "สลับโหมดจอรถ / มือถือ",
                                tint = if (resolvedSpec.isAutomotiveSizing) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    LocalContentColor.current
                                },
                            )
                        }
                        IconButton(
                            onClick = { viewModel.toggleThemeMode() },
                            modifier = Modifier.size(36.dp),
                        ) {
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
                            },
                            modifier = Modifier.size(36.dp),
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
                        IconButton(
                            onClick = { currentTab = CarHubTab.OBD },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sensors,
                                contentDescription = "OBD & DTC",
                                tint = if (currentTab == CarHubTab.OBD) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                            )
                        }
                        IconButton(
                            onClick = { currentTab = CarHubTab.EMERGENCY },
                            modifier = Modifier.size(36.dp),
                        ) {
                            if (pendingWitnessCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge { Text("$pendingWitnessCount", fontSize = 9.sp) }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Emergency,
                                        contentDescription = "บัตรฉุกเฉิน & ส่งหลักฐาน 1584",
                                        tint = if (currentTab == CarHubTab.EMERGENCY) Color(0xFFEF4444) else Color(0xFFF87171),
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Emergency,
                                    contentDescription = "บัตรฉุกเฉิน & ส่งหลักฐาน 1584",
                                    tint = if (currentTab == CarHubTab.EMERGENCY) Color(0xFFEF4444) else Color(0xFFF87171),
                                )
                            }
                        }
                        IconButton(
                            onClick = { currentTab = CarHubTab.SETTINGS },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "ตั้งค่า & อัปเดตแอป OTA",
                                tint = if (currentTab == CarHubTab.SETTINGS) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                            )
                        }
                        Box {
                            TextButton(
                                onClick = { showVehicleMenu = true },
                                contentPadding = PaddingValues(horizontal = 6.dp),
                            ) {
                                Text("${state.activeYear}", maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold)
                            }
                            VehicleYearDropdown(
                                expanded = showVehicleMenu,
                                state = state,
                                onDismiss = { showVehicleMenu = false },
                                onSelectVehicle = {
                                    viewModel.selectVehicle(it)
                                    showVehicleMenu = false
                                },
                                onSelectYear = {
                                    viewModel.selectYear(it)
                                    showVehicleMenu = false
                                },
                            )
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
                        Triple(CarHubTab.TRIPS_PARKING, Icons.Default.DirectionsCar, "เดินทาง"),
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
            renderCurrentTab(modifier = Modifier.padding(innerPadding))
        }
    }

    state.pendingHomeOdoPrompt?.let { prompt ->
        var odoInput by remember(prompt.detectedAtIso) {
            mutableStateOf(
                if (prompt.estimatedOdoKm % 1.0 == 0.0) prompt.estimatedOdoKm.toInt().toString()
                else formatMoney2Dec(prompt.estimatedOdoKm)
            )
        }
        var showHomeOdoNumpad by remember { mutableStateOf(false) }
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
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(-5, -1, +1, +5).forEach { delta ->
                            val label = if (delta > 0) "+$delta km" else "$delta km"
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val base = parsedOdo ?: prompt.estimatedOdoKm
                                    val next = (base + delta).coerceAtLeast(prompt.lastConfirmedOdoKm)
                                    odoInput = if (next % 1.0 == 0.0) next.toInt().toString() else formatMoney2Dec(next)
                                },
                                label = { Text(label, fontWeight = FontWeight.SemiBold) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = odoInput,
                            onValueChange = { odoInput = it },
                            label = { Text("เลขไมล์หน้าปัดรถจริง (km)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = { showHomeOdoNumpad = true },
                            modifier = Modifier.heightIn(min = 54.dp),
                        ) {
                            Icon(Icons.Default.Dialpad, contentDescription = "แป้นตัวเลข")
                        }
                    }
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
                    modifier = Modifier.heightIn(min = resolvedSpec.minTouchHeightDp.dp),
                ) {
                    Text("บันทึก ODO & ปรับ Ratio")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.dismissHomeArrivalOdoPrompt() },
                    modifier = Modifier.heightIn(min = resolvedSpec.minTouchHeightDp.dp),
                ) {
                    Text("ไว้ทีหลัง")
                }
            },
        )

        if (showHomeOdoNumpad) {
            CarTouchNumpadDialog(
                title = "เลขไมล์ ODO ถึง ${prompt.homeGeofenceName}",
                initialValue = odoInput,
                unitLabel = "km",
                isLandscapeWide = resolvedSpec.isTwoPane,
                presets = listOf(
                    NumpadPreset("-5 km", delta = -5.0),
                    NumpadPreset("-1 km", delta = -1.0),
                    NumpadPreset("+1 km", delta = +1.0),
                    NumpadPreset("+5 km", delta = +5.0),
                ),
                previewProvider = { typed ->
                    if (typed != null && typed > prompt.lastConfirmedOdoKm && prompt.pendingRawGpsKm >= 0.5) {
                        val segScale = (typed - prompt.lastConfirmedOdoKm) / prompt.pendingRawGpsKm
                        val nextRatio = OdoReconciliationEngine.computeCalibratedOdoRatio(
                            previousRatio = prompt.currentRatio,
                            segmentScaleFactor = segScale,
                            sumRawGpsKm = prompt.pendingRawGpsKm,
                        )
                        "Ratio ใหม่: ×${"%.4f".format(nextRatio)}"
                    } else {
                        "ไมล์ล่าสุด ${formatMoney2Dec(prompt.lastConfirmedOdoKm)} km"
                    }
                },
                confirmLabel = "ใช้เลขไมล์นี้",
                onDismiss = { showHomeOdoNumpad = false },
                onConfirm = { picked ->
                    odoInput = if (picked % 1.0 == 0.0) picked.toInt().toString() else formatMoney2Dec(picked)
                    showHomeOdoNumpad = false
                },
            )
        }
    }
}

@Composable
private fun AutomotiveTopStatusStrip(
    state: CarHubUiState,
    isCloudConfigured: Boolean,
    showVehicleMenu: Boolean,
    onShowVehicleMenuChange: (Boolean) -> Unit,
    onSelectVehicle: (String) -> Unit,
    onSelectYear: (Int) -> Unit,
    onToggleTheme: () -> Unit,
    onCloudAction: () -> Unit,
    onCycleDisplayMode: () -> Unit,
) {
    var clockText by remember {
        mutableStateOf(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
    }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            delay(15_000L)
        }
    }

    Surface(
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().height(50.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = clockText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.DirectionsCar,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Box {
                    FilledTonalButton(
                        onClick = { onShowVehicleMenuChange(true) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(42.dp),
                    ) {
                        val vName = state.activeVehicle?.plateNumber?.takeIf { it.isNotBlank() }
                            ?: state.activeVehicle?.name
                            ?: "เพิ่มรถยนต์"
                        val ratio = state.activeVehicle?.odoScaleRatio?.let { " • ×${"%.3f".format(it)}" }.orEmpty()
                        Text(
                            text = "$vName • ปี ${state.activeYear}$ratio",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    VehicleYearDropdown(
                        expanded = showVehicleMenu,
                        state = state,
                        onDismiss = { onShowVehicleMenuChange(false) },
                        onSelectVehicle = {
                            onSelectVehicle(it)
                            onShowVehicleMenuChange(false)
                        },
                        onSelectYear = {
                            onSelectYear(it)
                            onShowVehicleMenuChange(false)
                        },
                    )
                }

                if (state.activeDrive.isRecording) {
                    Surface(
                        color = Color(0xFF064E3B),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(Color(0xFF34D399), CircleShape),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "GPS REC • +${formatMoney2Dec(state.activeDrive.estimatedOdoKmDelta)} km • ${state.activeDrive.liveSpeedKmh.toInt()} km/h",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = "โหมดจอรถ",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onCloudAction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(42.dp),
                ) {
                    Icon(
                        imageVector = when {
                            state.isCloudSyncing -> Icons.Default.CloudSync
                            isCloudConfigured -> Icons.Default.CloudDone
                            else -> Icons.Default.CloudOff
                        },
                        contentDescription = "ซิงค์ Google Sheets",
                        tint = if (isCloudConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isCloudSyncing) "กำลังซิงค์..." else if (isCloudConfigured) "ซิงค์ชีต" else "ตั้งค่าซิงค์",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = if (state.themeMode == "dark") Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "สลับโหมดมืด/สว่าง",
                        tint = if (state.themeMode == "dark") Color(0xFFFBBF24) else LocalContentColor.current,
                    )
                }

                IconButton(
                    onClick = onCycleDisplayMode,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Monitor,
                        contentDescription = "สลับโหมดจอรถ / มือถือ",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun AutomotiveNavigationRail(
    destinations: List<RailDestination>,
    currentTab: CarHubTab,
    onSelectTab: (CarHubTab) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .width(116.dp)
            .fillMaxHeight(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            destinations.forEach { dest ->
                val selected = currentTab == dest.tab
                val bgColor = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    Color.Transparent
                }
                val fgColor = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Surface(
                    color = bgColor,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(dest.tab) },
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 5.dp),
                    ) {
                        if (dest.badgeCount > 0) {
                            BadgedBox(
                                badge = {
                                    Badge(
                                        containerColor = if (dest.isAlertBadge) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                    ) {
                                        Text("${dest.badgeCount}", fontSize = 10.sp)
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = dest.icon,
                                    contentDescription = dest.label,
                                    tint = fgColor,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = dest.icon,
                                contentDescription = dest.label,
                                tint = fgColor,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = dest.label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = fgColor,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VehicleYearDropdown(
    expanded: Boolean,
    state: CarHubUiState,
    onDismiss: () -> Unit,
    onSelectVehicle: (String) -> Unit,
    onSelectYear: (Int) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        state.vehicles.forEach { v ->
            DropdownMenuItem(
                text = { Text("${v.name} (${v.plateNumber})") },
                onClick = { onSelectVehicle(v.id) },
            )
        }
        state.availableYears.forEach { yr ->
            DropdownMenuItem(
                text = { Text("สมุดงาน: ${yr}_CarHub") },
                onClick = { onSelectYear(yr) },
            )
        }
    }
}
