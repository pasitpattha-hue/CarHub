package com.carhub.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.carhub.app.service.MaintenanceAlertWorker
import com.carhub.app.service.ParkingAutoSaver
import com.carhub.app.ui.adaptive.rememberCarHubWindowSpec
import com.carhub.app.ui.screens.CarHubMainScreen
import com.carhub.app.ui.theme.CarHubTheme
import com.carhub.app.ui.viewmodel.CarHubTab
import com.carhub.app.ui.viewmodel.CarHubViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        MaintenanceAlertWorker.scheduleDaily(this)

        val navTab = when (intent?.getStringExtra(ParkingAutoSaver.EXTRA_NAV_TAB)) {
            "TRIPS_PARKING" -> CarHubTab.TRIPS_PARKING
            "EMERGENCY" -> CarHubTab.EMERGENCY
            "SETTINGS" -> CarHubTab.SETTINGS
            else -> CarHubTab.DASHBOARD
        }

        setContent {
            val vm: CarHubViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()
            val windowSpec = rememberCarHubWindowSpec(
                displayMode = state.headUnitDisplayMode,
                railSide = state.headUnitRailSide,
                avoidRightOverlays = state.avoidRightEdgeOverlays,
            )

            val shouldKeepScreenOn = (windowSpec.isAutomotiveSizing && state.keepScreenOnInCar) ||
                state.activeDrive.isRecording
            DisposableEffect(shouldKeepScreenOn) {
                if (shouldKeepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            LaunchedEffect(windowSpec.isAutomotiveSizing, state.autoTripOnHeadUnitBoot, state.activeVehicle?.id) {
                if (windowSpec.isAutomotiveSizing && state.autoTripOnHeadUnitBoot) {
                    vm.ensureHeadUnitAutoTripStarted()
                }
            }

            LaunchedEffect(state.activeVehicle?.id, state.autoTripOnBluetooth) {
                vm.ensureConnectedBluetoothTripStarted()
            }

            CarHubTheme(
                themeMode = state.themeMode,
                isAutomotiveScreen = windowSpec.isAutomotiveSizing,
            ) {
                CarHubMainScreen(
                    viewModel = vm,
                    windowSpec = windowSpec,
                    initialTab = navTab,
                )
            }
        }
    }
}
