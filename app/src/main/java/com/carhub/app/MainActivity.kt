package com.carhub.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.carhub.app.service.MaintenanceAlertWorker
import com.carhub.app.service.ParkingAutoSaver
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
            else -> CarHubTab.DASHBOARD
        }

        setContent {
            CarHubTheme {
                val vm: CarHubViewModel = viewModel()
                CarHubMainScreen(viewModel = vm, initialTab = navTab)
            }
        }
    }
}
