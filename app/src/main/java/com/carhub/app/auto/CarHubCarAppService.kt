package com.carhub.app.auto

import android.Manifest
import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.connection.CarConnection
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.roundMoney
import com.carhub.app.domain.MaintenanceForecastEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.DriveTriggerLauncher
import com.carhub.app.service.LiveDriveBus
import com.carhub.app.service.ParkingAutoSaver
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.resume

class CarHubCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen {
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    LiveDriveBus.androidAutoStatus.value = AndroidAutoStatus.PROJECTION
                    lifecycleScope.launch(Dispatchers.IO) {
                        val vehicleId = DriveTriggerLauncher.resolveDefaultVehicleId(carContext)
                        if (!vehicleId.isNullOrBlank() && CarHubAutomationPrefs.isAutoTripOnAndroidAuto(carContext)) {
                            DriveTriggerLauncher.startTripForTrigger(
                                context = carContext,
                                vehicleId = vehicleId,
                                triggerSource = TriggerSource.ANDROID_AUTO,
                            )
                        }
                    }
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    val uiModeMgr = carContext.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
                    val stillInCarMode = uiModeMgr?.currentModeType == Configuration.UI_MODE_TYPE_CAR
                    if (!stillInCarMode) {
                        LiveDriveBus.androidAutoStatus.value = AndroidAutoStatus.NOT_CONNECTED
                        DriveTriggerLauncher.endTripForTrigger(
                            context = carContext,
                            vehicleId = null,
                            triggerSource = TriggerSource.ANDROID_AUTO,
                            saveParking = CarHubAutomationPrefs.isAutoParkingOnAndroidAuto(carContext),
                        )
                    }
                }
            })
            return CarHubHomeScreen(carContext)
        }
    }
}

class CarHubHomeScreen(carContext: CarContext) : Screen(carContext) {

    private var activeVehicleId: String? = null
    private var activeVehicleName: String = "CarHub"
    private var liveOdoText = "กำลังโหลดข้อมูลรถ..."
    private var tripStatusText = "พร้อมบันทึกอัตโนมัติ — แตะเพื่อเริ่มทริป"
    private var parkingSummaryText = "แตะเพื่อบันทึกพิกัด GPS ปัจจุบัน"
    private var navigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
    private var activeParkingUri: String? = null
    private var maintenanceAlertText = "กำลังตรวจสอบรายการเช็กระยะ & PSI..."
    private var obdAndMarkerText = "OBD ยังไม่เชื่อมต่อ • แตะเพื่อลงจุดล้างรถ/เติมน้ำมัน"

    init {
        lifecycleScope.launch {
            LiveDriveBus.activeDrive.collect { drive ->
                if (drive.isRecording) {
                    val label = if (drive.vehicleName.isNotBlank()) drive.vehicleName else activeVehicleName
                    tripStatusText = "กำลังบันทึกทริป ($label): ${roundMoney(drive.rawGpsKm)} km — แตะเพื่อจบทริป"
                } else {
                    tripStatusText = if (activeVehicleId != null) {
                        "พร้อมบันทึกทริปอัตโนมัติ — แตะเพื่อเริ่มทริป"
                    } else {
                        "ยังไม่มีรถในระบบ — เพิ่มรถในแอปมือถือ"
                    }
                }
                invalidate()
            }
        }
        refreshDashboardData()
    }

    private fun refreshDashboardData() {
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = CarHubDatabase.getInstance(carContext).carHubDao()
            if (!CarHubAutomationPrefs.isDemoSeeded(carContext)) {
                SeedFixtures.seedIfEmpty(dao)
                CarHubAutomationPrefs.markDemoSeeded(carContext)
            }
            val currentYear = LocalDate.now().year
            val vehicles = dao.getVehiclesByYear(currentYear).ifEmpty {
                dao.getAvailableYears().firstOrNull()?.let { dao.getVehiclesByYear(it) }.orEmpty()
            }
            val primary = vehicles.firstOrNull { it.isPrimary } ?: vehicles.firstOrNull()
            val activeDrive = LiveDriveBus.activeDrive.value

            if (primary != null) {
                activeVehicleId = primary.id
                activeVehicleName = primary.name
                val year = primary.year
                val trips = dao.getTripsByYear(year).filter { it.vehicleId == primary.id }
                val pendingKm = trips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm } +
                    if (activeDrive.isRecording && activeDrive.vehicleId == primary.id) activeDrive.rawGpsKm else 0.0
                val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(primary.lastConfirmedOdoKm, pendingKm)

                liveOdoText = "${primary.name} (${primary.plateNumber.ifBlank { "-" }}) • ODO ${"%,.1f".format(liveOdo)} km"
                tripStatusText = if (activeDrive.isRecording) {
                    "กำลังบันทึกทริป (${roundMoney(activeDrive.rawGpsKm)} km) — แตะเพื่อจบทริป"
                } else {
                    "ทริปรอรวมยอด ${trips.count { !it.isReconciled }} ทริป • แตะเพื่อเริ่มทริป"
                }

                val schedules = dao.getSchedulesByYear(year).filter { it.vehicleId == primary.id }
                val logs = dao.getMaintenanceLogsByYear(year)
                val forecasts = MaintenanceForecastEngine.evaluateSchedules(schedules, logs, liveOdo, LocalDate.now().toString())
                val topDue = forecasts.firstOrNull { it.isDueSoon || it.isOverdue } ?: forecasts.firstOrNull()
                val psi = schedules.firstOrNull { it.itemKey == "tire_pressure" }
                val psiText = if (psi?.frontPsiTarget != null) {
                    "PSI ${psi.frontPsiTarget.toInt()}/${psi.rearPsiTarget?.toInt() ?: psi.frontPsiTarget.toInt()}"
                } else {
                    "PSI 33/32"
                }
                maintenanceAlertText = if (topDue != null) {
                    "${topDue.schedule.title} (${topDue.remainingKm?.toInt() ?: "-"} km / ${topDue.remainingDays ?: "-"}d) • $psiText"
                } else {
                    "ระยะบำรุงรักษาปกติ • $psiText"
                }

                val activeSpot = dao.getActiveParkingSpot()
                if (activeSpot != null) {
                    val spotLabel = activeSpot.floorZonePillar.ifBlank {
                        "${"%.4f".format(activeSpot.lat)}, ${"%.4f".format(activeSpot.lng)}"
                    }
                    parkingSummaryText = "บันทึกล่าสุด: $spotLabel • แตะเพื่อบันทึกพิกัดใหม่"
                    navigateSummaryText = "นำทางเดินไปรถ ($spotLabel)"
                    activeParkingUri = "geo:${activeSpot.lat},${activeSpot.lng}"
                } else {
                    parkingSummaryText = "แตะเพื่อบันทึกพิกัด GPS ปัจจุบัน"
                    navigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
                    activeParkingUri = null
                }

                val latestObd = dao.getObdTelemetryByYear(year).firstOrNull { it.vehicleId == primary.id }
                val activeDtcCount = dao.getDtcLogsByYear(year).count { it.vehicleId == primary.id && !it.isCleared }
                obdAndMarkerText = if (latestObd != null) {
                    "OBD ${latestObd.batteryVoltage}V • ${latestObd.coolantTempC.toInt()}°C • $activeDtcCount DTC • แตะลง Marker"
                } else {
                    "OBD ยังไม่เชื่อมต่อ • แตะเพื่อลงจุดล้างรถ/เติมน้ำมัน"
                }
            } else {
                activeVehicleId = null
                activeVehicleName = "CarHub"
                liveOdoText = "ยังไม่มีรถยนต์ในระบบ"
                tripStatusText = "เพิ่มรถยนต์ในแอป CarHub บนมือถือเพื่อใช้งาน"
                parkingSummaryText = "ต้องเพิ่มรถอย่างน้อย 1 คันก่อนบันทึกที่จอด"
                navigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
                activeParkingUri = null
                maintenanceAlertText = "ไม่มีรายการแจ้งเตือน"
                obdAndMarkerText = "เพิ่มรถก่อนบันทึก Marker"
            }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        // 1. Live Trip & ODO (Toggle manual Start / Stop Trip)
        listBuilder.addItem(
            Row.Builder()
                .setTitle("1. ทริป & ODO (เริ่ม / จบทริป)")
                .addText(liveOdoText)
                .addText(tripStatusText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_compass)).build())
                .setOnClickListener {
                    val vid = activeVehicleId
                    if (vid == null) {
                        CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอป CarHub ก่อน", CarToast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (LiveDriveBus.activeDrive.value.isRecording) {
                        DriveTriggerLauncher.endTripForTrigger(
                            context = carContext,
                            vehicleId = vid,
                            triggerSource = TriggerSource.MANUAL,
                            saveParking = true,
                            forceEnd = true,
                        )
                        CarToast.makeText(carContext, "จบทริปและบันทึกข้อมูลแล้ว", CarToast.LENGTH_SHORT).show()
                    } else {
                        DriveTriggerLauncher.startTripForTrigger(
                            context = carContext,
                            vehicleId = vid,
                            triggerSource = TriggerSource.ANDROID_AUTO,
                        )
                        CarToast.makeText(carContext, "เริ่มบันทึกทริป GPS แล้ว", CarToast.LENGTH_SHORT).show()
                    }
                }
                .build()
        )

        // 2. Save Current GPS Parking Spot (Never hardcoded fake coordinates)
        listBuilder.addItem(
            Row.Builder()
                .setTitle("2. บันทึกที่จอดรถตรงนี้")
                .addText(parkingSummaryText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_mylocation)).build())
                .setOnClickListener {
                    val vid = activeVehicleId
                    if (vid == null) {
                        CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอป CarHub ก่อน", CarToast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    lifecycleScope.launch(Dispatchers.IO) {
                        val gps = resolveBestLocation()
                        if (gps == null) {
                            CarToast.makeText(carContext, "ไม่พบสัญญาณ GPS กรุณาเปิดตำแหน่ง", CarToast.LENGTH_SHORT).show()
                            return@launch
                        }
                        val decision = ParkingAutoSaver.saveSpotAndNotify(
                            context = carContext,
                            vehicleId = vid,
                            lat = gps.first,
                            lng = gps.second,
                            triggerSource = TriggerSource.ANDROID_AUTO,
                        )
                        val msg = if (decision.matchedGeofence != null) {
                            "บันทึกในพื้นที่ ${decision.matchedGeofence.name} แล้ว"
                        } else {
                            "บันทึกพิกัดที่จอดรถเรียบร้อย!"
                        }
                        CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
                        refreshDashboardData()
                    }
                }
                .build()
        )

        // 3. Navigate to Parked Car
        listBuilder.addItem(
            Row.Builder()
                .setTitle("3. นำทางไปจุดจอดรถ")
                .addText(navigateSummaryText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_directions)).build())
                .setOnClickListener {
                    val uri = activeParkingUri
                    if (uri == null) {
                        CarToast.makeText(carContext, "ยังไม่มีจุดจอดที่บันทึกไว้", CarToast.LENGTH_SHORT).show()
                    } else {
                        runCatching {
                            carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, Uri.parse(uri)))
                        }.onFailure {
                            CarToast.makeText(carContext, "ไม่พบแอปนำทางที่รองรับบนจอรถ", CarToast.LENGTH_SHORT).show()
                        }
                    }
                }
                .build()
        )

        // 4. Maintenance & PSI Alerts
        listBuilder.addItem(
            Row.Builder()
                .setTitle("4. เช็กระยะ & ลมยาง")
                .addText(maintenanceAlertText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_manage)).build())
                .setOnClickListener {
                    CarToast.makeText(carContext, maintenanceAlertText, CarToast.LENGTH_LONG).show()
                    refreshDashboardData()
                }
                .build()
        )

        // 5. OBD Health & Quick Marker (Real Vehicle ID)
        listBuilder.addItem(
            Row.Builder()
                .setTitle("5. OBD & ลงจุดล้างรถ/เติมน้ำมัน")
                .addText(obdAndMarkerText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_add)).build())
                .setOnClickListener {
                    val vid = activeVehicleId
                    if (vid == null) {
                        CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอป CarHub ก่อน", CarToast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    lifecycleScope.launch(Dispatchers.IO) {
                        val dao = CarHubDatabase.getInstance(carContext).carHubDao()
                        val vehicle = dao.getVehicleById(vid) ?: return@launch
                        val nowIso = Instant.now().toString()
                        val id = "aa_wash_${UUID.randomUUID().toString().take(6)}"
                        dao.upsertTollOther(
                            TollsOtherEntity(
                                id = id,
                                vehicleId = vehicle.id,
                                year = vehicle.year,
                                category = TollOtherCategory.CAR_WASH,
                                title = "Quick Car Wash Marker (Android Auto)",
                                amount = 0.0,
                                date = LocalDate.now().toString(),
                                odometerKm = vehicle.currentOdoKm,
                                note = "Marked from Android Auto; update amount on phone",
                                updatedAt = nowIso,
                            )
                        )
                        CarToast.makeText(carContext, "บันทึกจุดล้างรถ/เติมน้ำมันให้ ${vehicle.name} แล้ว", CarToast.LENGTH_SHORT).show()
                        refreshDashboardData()
                    }
                }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle("CarHub Android Auto")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(listBuilder.build())
            .build()
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveBestLocation(): Pair<Double, Double>? {
        val fine = ContextCompat.checkSelfPermission(
            carContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            carContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            val fresh = withTimeoutOrNull(4000L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val client = LocationServices.getFusedLocationProviderClient(carContext)
                    val cts = CancellationTokenSource()
                    cont.invokeOnCancellation { cts.cancel() }
                    client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                        .addOnSuccessListener { loc ->
                            if (loc != null) {
                                if (cont.isActive) cont.resume(loc)
                            } else {
                                client.lastLocation
                                    .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                            }
                        }
                        .addOnFailureListener {
                            client.lastLocation
                                .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                        }
                }
            }
            if (fresh != null) return fresh.latitude to fresh.longitude

            val lm = runCatching {
                val mgr = carContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                mgr?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: mgr?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            }.getOrNull()
            if (lm != null) return lm.latitude to lm.longitude
        }

        val live = LiveDriveBus.activeDrive.value
        val lastLat = live.lastLat
        val lastLng = live.lastLng
        return if (lastLat != null && lastLng != null) lastLat to lastLng else null
    }
}
