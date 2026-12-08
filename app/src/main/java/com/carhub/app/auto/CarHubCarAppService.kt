package com.carhub.app.auto

import android.content.Intent
import android.net.Uri
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.domain.MaintenanceForecastEngine
import com.carhub.app.domain.MockObdAdapter
import com.carhub.app.domain.ObdProtocolEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.ParkingAutoSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class CarHubCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = CarHubHomeScreen(carContext)
    }
}

class CarHubHomeScreen(carContext: CarContext) : Screen(carContext) {

    private var liveOdoText = "Loading ODO..."
    private var tripStatusText = "No active trip"
    private var parkingSummaryText = "Tap to save spot or walk to car"
    private var activeParkingUri: String? = null
    private var maintenanceAlertText = "Checking schedules & PSI..."
    private var obdHealthText = "OBD: 14.1V • 89°C • 65% Fuel • 0 DTC"

    init {
        refreshDashboardData()
    }

    private fun refreshDashboardData() {
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = CarHubDatabase.getInstance(carContext).carHubDao()
            SeedFixtures.seedIfEmpty(dao)
            val year = LocalDate.now().year
            val vehicles = dao.getVehiclesByYear(year)
            val primary = vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull()
            if (primary != null) {
                val trips = dao.getTripsByYear(year).filter { it.vehicleId == primary.id }
                val pendingKm = trips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm }
                val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(primary.lastConfirmedOdoKm, pendingKm)
                liveOdoText = "${primary.name} • Live ODO: ${"%,.1f".format(liveOdo)} km"
                tripStatusText = "Pending trips: ${trips.count { !it.isReconciled }} (${"%.1f".format(pendingKm)} km)"

                val schedules = dao.getSchedulesByYear(year).filter { it.vehicleId == primary.id }
                val logs = dao.getMaintenanceLogsByYear(year)
                val forecasts = MaintenanceForecastEngine.evaluateSchedules(schedules, logs, liveOdo, LocalDate.now().toString())
                val topDue = forecasts.firstOrNull { it.isDueSoon || it.isOverdue } ?: forecasts.firstOrNull()
                val psi = schedules.firstOrNull { it.itemKey == "tire_pressure" }
                val psiText = if (psi?.frontPsiTarget != null) "PSI ${psi.frontPsiTarget.toInt()}/${psi.rearPsiTarget?.toInt()}" else "PSI 33/32"
                maintenanceAlertText = if (topDue != null) {
                    "${topDue.schedule.title} (${topDue.remainingKm?.toInt() ?: "-"} km / ${topDue.remainingDays ?: "-"}d) • $psiText"
                } else {
                    "All schedules OK • $psiText"
                }

                val activeSpot = dao.getActiveParkingSpot()
                if (activeSpot != null) {
                    parkingSummaryText = activeSpot.floorZonePillar.ifBlank { "Saved spot (${"%.4f".format(activeSpot.lat)}, ${"%.4f".format(activeSpot.lng)})" }
                    activeParkingUri = ParkingAndGeofenceEngine.buildGoogleMapsWalkingUri(activeSpot.lat, activeSpot.lng)
                }

                val latestObd = dao.getObdTelemetryByYear(year).firstOrNull()
                val activeDtcCount = dao.getDtcLogsByYear(year).count { !it.isCleared }
                obdHealthText = if (latestObd != null) {
                    "Batt ${latestObd.batteryVoltage}V • Cool ${latestObd.coolantTempC.toInt()}°C • Fuel ${latestObd.fuelLevelPercent?.toInt() ?: "-"}% • $activeDtcCount DTC"
                } else {
                    val snap = ObdProtocolEngine.pollSnapshot(MockObdAdapter())
                    "Mock OBD: ${snap.batteryVoltage}V • ${snap.coolantTempC.toInt()}°C • ${snap.fuelLevelPercent?.toInt() ?: "-"}% • $activeDtcCount DTC"
                }
            }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        // (1) Live Trip / ODO
        listBuilder.addItem(
            Row.Builder()
                .setTitle("1. Live Trip & ODO")
                .addText(liveOdoText)
                .addText(tripStatusText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_compass)).build())
                .setOnClickListener { refreshDashboardData() }
                .build()
        )

        // (2) 1-Tap Save Parking + Navigate to Car
        listBuilder.addItem(
            Row.Builder()
                .setTitle("2. Save Parking / Navigate to Car")
                .addText(parkingSummaryText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_mylocation)).build())
                .setOnClickListener {
                    if (activeParkingUri != null) {
                        runCatching {
                            carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, Uri.parse(activeParkingUri)))
                        }
                        CarToast.makeText(carContext, "Opening navigation to parked car", CarToast.LENGTH_SHORT).show()
                    } else {
                        lifecycleScope.launch(Dispatchers.IO) {
                            ParkingAutoSaver.saveSpotAndNotify(
                                context = carContext,
                                vehicleId = SeedFixtures.DEMO_VEHICLE_ID,
                                lat = 13.7465,
                                lng = 100.5347,
                                triggerSource = TriggerSource.MANUAL,
                            )
                            refreshDashboardData()
                        }
                        CarToast.makeText(carContext, "Parking spot saved!", CarToast.LENGTH_SHORT).show()
                    }
                }
                .build()
        )

        // (3) Maintenance / PSI Alerts
        listBuilder.addItem(
            Row.Builder()
                .setTitle("3. Maintenance & PSI Alerts")
                .addText(maintenanceAlertText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_manage)).build())
                .setOnClickListener {
                    CarToast.makeText(carContext, maintenanceAlertText, CarToast.LENGTH_LONG).show()
                }
                .build()
        )

        // (4) Quick Fuel / Wash Marker
        listBuilder.addItem(
            Row.Builder()
                .setTitle("4. Quick Fuel / Car Wash Marker")
                .addText("Tap to drop a Quick Wash/Fuel checkpoint at current ODO")
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_add)).build())
                .setOnClickListener {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val dao = CarHubDatabase.getInstance(carContext).carHubDao()
                        val year = LocalDate.now().year
                        val nowIso = Instant.now().toString()
                        val id = "aa_wash_${UUID.randomUUID().toString().take(6)}"
                        dao.upsertTollOther(
                            TollsOtherEntity(
                                id = id,
                                vehicleId = SeedFixtures.DEMO_VEHICLE_ID,
                                year = year,
                                category = TollOtherCategory.CAR_WASH,
                                title = "Quick Car Wash Marker (Android Auto)",
                                amount = 0.0,
                                date = LocalDate.now().toString(),
                                note = "Marked from Android Auto; update amount on phone",
                                updatedAt = nowIso,
                            )
                        )
                    }
                    CarToast.makeText(carContext, "Quick Fuel/Wash marker logged!", CarToast.LENGTH_SHORT).show()
                }
                .build()
        )

        // (5) OBD Live Health
        listBuilder.addItem(
            Row.Builder()
                .setTitle("5. OBD Live Health")
                .addText(obdHealthText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_info_details)).build())
                .setOnClickListener { refreshDashboardData() }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle("CarHub Android Auto")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .build()
    }
}
