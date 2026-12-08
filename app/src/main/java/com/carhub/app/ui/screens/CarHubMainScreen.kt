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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
    var showYearMenu by remember { mutableStateOf(false) }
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
                        Text("CarHub", fontWeight = FontWeight.Bold)
                        Text(
                            text = state.activeVehicle?.name ?: "Garage",
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    Box {
                        TextButton(onClick = { showVehicleMenu = true }) {
                            Text(state.activeVehicle?.plateNumber ?: "Vehicle", maxLines = 1)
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
                        }
                    }
                    Box {
                        TextButton(onClick = { showYearMenu = true }) {
                            Text("${state.activeYear}")
                        }
                        DropdownMenu(expanded = showYearMenu, onDismissRequest = { showYearMenu = false }) {
                            state.availableYears.forEach { yr ->
                                DropdownMenuItem(
                                    text = { Text("${yr}_CarHub") },
                                    onClick = {
                                        viewModel.selectYear(yr)
                                        showYearMenu = false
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
                    CarHubTab.DASHBOARD to Icons.Default.Home,
                    CarHubTab.FUEL to Icons.Default.LocalGasStation,
                    CarHubTab.MAINTENANCE to Icons.Default.Build,
                    CarHubTab.TRIPS_PARKING to Icons.Default.DirectionsCar,
                    CarHubTab.OBD to Icons.Default.Sensors,
                    CarHubTab.EMERGENCY to Icons.Default.Emergency,
                    CarHubTab.SETTINGS to Icons.Default.Settings,
                )
                navItems.forEach { (tab, icon) ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = { Icon(icon, contentDescription = tab.title) },
                        label = { Text(tab.title.take(6), maxLines = 1, fontSize = 10.sp) },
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
                )

                CarHubTab.TRIPS_PARKING -> TripsParkingScreen(
                    state = state,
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
                )

                CarHubTab.SETTINGS -> SettingsScreen(
                    state = state,
                    onSelectYear = viewModel::selectYear,
                    onRolloverYear = viewModel::performYearlyRollover,
                    onAddVehicle = viewModel::addVehicle,
                    onAddGeofence = viewModel::addGeofence,
                    onPreviewFuelioCsv = viewModel::previewFuelioImport,
                    onApplyFuelioImport = viewModel::applyPendingFuelioImport,
                    onCancelFuelioImport = viewModel::cancelFuelioImport,
                    onExportDriveSyncJson = viewModel::exportDriveSyncJson,
                )
            }
        }
    }
}
