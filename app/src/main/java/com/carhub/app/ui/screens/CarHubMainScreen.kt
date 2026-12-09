package com.carhub.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carhub.app.data.model.TollOtherCategory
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

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("CarHub", fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            text = state.activeVehicle?.plateNumber ?: "Garage",
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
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
                            contentDescription = "2-Sec Emergency Wallet",
                            tint = if (currentTab == CarHubTab.EMERGENCY) Color(0xFFEF4444) else Color(0xFFF87171),
                        )
                    }
                    Box {
                        TextButton(
                            onClick = { showVehicleMenu = true },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                        ) {
                            Text("${state.activeYear}", maxLines = 1, softWrap = false)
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
                                    text = { Text("Year: ${yr}_CarHub") },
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
            NavigationBar {
                val navItems = listOf(
                    Triple(CarHubTab.DASHBOARD, Icons.Default.Home, "Home"),
                    Triple(CarHubTab.FUEL, Icons.Default.LocalGasStation, "Fuel"),
                    Triple(CarHubTab.MAINTENANCE, Icons.Default.Build, "Care"),
                    Triple(CarHubTab.TRIPS_PARKING, Icons.Default.DirectionsCar, "Trips"),
                    Triple(CarHubTab.SETTINGS, Icons.Default.Settings, "Setup"),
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
                    onSetAutoTripOnAndroidAuto = viewModel::setAutoTripOnAndroidAuto,
                    onSetAutoParkingOnAndroidAuto = viewModel::setAutoParkingOnAndroidAuto,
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
}
