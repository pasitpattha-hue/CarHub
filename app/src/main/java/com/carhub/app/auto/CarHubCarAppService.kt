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
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.domain.MaintenanceForecastEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.DriveTriggerLauncher
import com.carhub.app.service.HomeArrivalOdoPrompter
import com.carhub.app.service.LiveDriveBus
import com.carhub.app.service.ParkingAutoSaver
import com.carhub.app.service.PendingHomeOdoPrompt
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
    private var activeVehicleYear: Int = LocalDate.now().year
    private var currentLiveOdo: Double = 0.0
    private var currentRatio: Double = 1.0
    private var liveOdoText = "กำลังโหลดข้อมูลรถ..."
    private var tripStatusText = "พร้อมบันทึกอัตโนมัติ — แตะเพื่อเริ่มทริป"
    private var parkingSummaryText = "แตะเพื่อบันทึกพิกัด GPS ปัจจุบัน"
    private var navigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
    private var activeParkingUri: String? = null
    private var maintenanceAlertText = "กำลังตรวจสอบรายการเช็กระยะ & PSI..."
    private var obdAndMarkerText = "ซิงค์ Google Sheets / ปักหมุดล้างรถ-ทางด่วน"
    private var homePromptSnapshot: PendingHomeOdoPrompt? = null

    init {
        lifecycleScope.launch {
            LiveDriveBus.activeDrive.collect { drive ->
                val nextTripText = if (drive.isRecording) {
                    val label = if (drive.vehicleName.isNotBlank()) drive.vehicleName else activeVehicleName
                    val homeBadge = drive.arrivedHomeGeofenceName?.let { " • ถึง $it" }.orEmpty()
                    "กำลังจับระยะ ($label): ${formatMoney2Dec(drive.estimatedOdoKmDelta)} km (GPS ${formatMoney2Dec(drive.rawGpsKm)} ×${"%.2f".format(drive.odoScaleRatio)})$homeBadge"
                } else {
                    if (activeVehicleId != null) {
                        "พร้อมจับระยะอัตโนมัติ (BT / AA) — แตะเพื่อเริ่มทริป"
                    } else {
                        "ยังไม่มีรถในระบบ — เพิ่มรถในแอปมือถือ"
                    }
                }
                withContext(Dispatchers.Main) {
                    tripStatusText = nextTripText
                    invalidate()
                }
            }
        }
        lifecycleScope.launch {
            LiveDriveBus.pendingHomeOdoPrompt.collect { prompt ->
                withContext(Dispatchers.Main) {
                    homePromptSnapshot = prompt
                    invalidate()
                }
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
            val nextHomePrompt = CarHubAutomationPrefs.getPendingHomeOdoPrompt(carContext)

            val nextVehicleId: String?
            val nextVehicleName: String
            val nextVehicleYear: Int
            val nextLiveOdo: Double
            val nextRatio: Double
            val nextLiveOdoText: String
            val nextTripStatusText: String
            val nextParkingSummaryText: String
            val nextNavigateSummaryText: String
            val nextActiveParkingUri: String?
            val nextMaintenanceAlertText: String
            val nextObdAndMarkerText: String

            if (primary != null) {
                nextVehicleId = primary.id
                nextVehicleName = primary.name
                nextVehicleYear = primary.year
                nextRatio = primary.odoScaleRatio
                val year = primary.year
                val trips = dao.getTripsByYear(year).filter { it.vehicleId == primary.id }
                val pendingKm = trips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm } +
                    if (activeDrive.isRecording && activeDrive.vehicleId == primary.id) activeDrive.estimatedOdoKmDelta else 0.0
                val liveOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(primary.lastConfirmedOdoKm, pendingKm)
                nextLiveOdo = liveOdo

                nextLiveOdoText = "${primary.name} (${primary.plateNumber.ifBlank { "-" }}) • ODO ${"%,.1f".format(liveOdo)} km (Ratio ×${"%.3f".format(primary.odoScaleRatio)})"
                nextTripStatusText = if (activeDrive.isRecording) {
                    "กำลังจับระยะ (${formatMoney2Dec(activeDrive.estimatedOdoKmDelta)} km) — แตะเพื่อจบทริป"
                } else {
                    "ทริปรอเทียบไมล์ ${trips.count { !it.isReconciled }} ทริป • แตะเพื่อเริ่มทริป"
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
                nextMaintenanceAlertText = if (topDue != null) {
                    "${topDue.schedule.title} (${topDue.remainingKm?.toInt() ?: "-"} km / ${topDue.remainingDays ?: "-"}d) • $psiText"
                } else {
                    "ระยะบำรุงรักษาปกติ • $psiText"
                }

                val activeSpot = dao.getActiveParkingSpot()
                if (activeSpot != null) {
                    val spotLabel = activeSpot.floorZonePillar.ifBlank {
                        "${"%.4f".format(activeSpot.lat)}, ${"%.4f".format(activeSpot.lng)}"
                    }
                    nextParkingSummaryText = "บันทึกล่าสุด: $spotLabel • แตะเพื่อบันทึกพิกัดใหม่"
                    nextNavigateSummaryText = "นำทางเดินไปรถ ($spotLabel)"
                    nextActiveParkingUri = "geo:${activeSpot.lat},${activeSpot.lng}"
                } else {
                    nextParkingSummaryText = "แตะเพื่อบันทึกพิกัด GPS ปัจจุบัน"
                    nextNavigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
                    nextActiveParkingUri = null
                }

                val latestObd = dao.getObdTelemetryByYear(year).firstOrNull { it.vehicleId == primary.id }
                val activeDtcCount = dao.getDtcLogsByYear(year).count { it.vehicleId == primary.id && !it.isCleared }
                nextObdAndMarkerText = if (latestObd != null) {
                    "OBD ${latestObd.batteryVoltage}V • ${latestObd.coolantTempC.toInt()}°C • $activeDtcCount DTC • แตะเปิดเมนู"
                } else {
                    "ซิงค์ชีต • ปักหมุดล้างรถ / ทางด่วน / ที่จอด"
                }
            } else {
                nextVehicleId = null
                nextVehicleName = "CarHub"
                nextVehicleYear = currentYear
                nextLiveOdo = 0.0
                nextRatio = 1.0
                nextLiveOdoText = "ยังไม่มีรถยนต์ในระบบ"
                nextTripStatusText = "เพิ่มรถยนต์ในแอป CarHub บนมือถือเพื่อใช้งาน"
                nextParkingSummaryText = "ต้องเพิ่มรถอย่างน้อย 1 คันก่อนบันทึกที่จอด"
                nextNavigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
                nextActiveParkingUri = null
                nextMaintenanceAlertText = "ไม่มีรายการแจ้งเตือน"
                nextObdAndMarkerText = "เพิ่มรถก่อนบันทึก Marker"
            }

            withContext(Dispatchers.Main) {
                homePromptSnapshot = nextHomePrompt
                activeVehicleId = nextVehicleId
                activeVehicleName = nextVehicleName
                activeVehicleYear = nextVehicleYear
                currentLiveOdo = nextLiveOdo
                currentRatio = nextRatio
                liveOdoText = nextLiveOdoText
                tripStatusText = nextTripStatusText
                parkingSummaryText = nextParkingSummaryText
                navigateSummaryText = nextNavigateSummaryText
                activeParkingUri = nextActiveParkingUri
                maintenanceAlertText = nextMaintenanceAlertText
                obdAndMarkerText = nextObdAndMarkerText
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        // 0. Home Arrival ODO & Ratio Calibration Card
        val prompt = homePromptSnapshot
        val odoTitle = if (prompt != null) {
            "ถึง ${prompt.homeGeofenceName} แล้ว! แตะยืนยัน/ปรับเลขไมล์ ODO"
        } else {
            "เทียบเลขไมล์ ODO หน้าปัด & ปรับ Ratio (×${"%.3f".format(currentRatio)})"
        }
        val odoSub = if (prompt != null) {
            "คาดการณ์ ${formatMoney2Dec(prompt.estimatedOdoKm)} km (GPS รอบนี้ ${formatMoney2Dec(prompt.pendingRawGpsKm)} km)"
        } else {
            "คาดการณ์ ${formatMoney2Dec(currentLiveOdo)} km • แตะเพื่อปรับเลขไมล์เมื่อจอดถึงบ้าน"
        }
        listBuilder.addItem(
            Row.Builder()
                .setTitle(odoTitle)
                .addText(odoSub)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_edit)).build())
                .setOnClickListener {
                    val vid = prompt?.vehicleId ?: activeVehicleId
                    if (vid == null) {
                        CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอป CarHub ก่อน", CarToast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val seedOdo = prompt?.estimatedOdoKm ?: currentLiveOdo
                    screenManager.push(
                        CarHubOdoCalibrationScreen(
                            carContext = carContext,
                            vehicleId = vid,
                            vehicleName = prompt?.vehicleName ?: activeVehicleName,
                            initialOdoKm = seedOdo,
                            onDone = { refreshDashboardData() },
                        )
                    )
                }
                .build()
        )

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
                            withContext(Dispatchers.Main) {
                                CarToast.makeText(carContext, "ไม่พบสัญญาณ GPS กรุณาเปิดตำแหน่ง", CarToast.LENGTH_SHORT).show()
                            }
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
                        withContext(Dispatchers.Main) {
                            CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
                        }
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

        // 5. Cloud Sync & Quick Marker Subscreen (kept compact for Driving UX Restrictions)
        listBuilder.addItem(
            Row.Builder()
                .setTitle("5. ซิงค์ & ปักหมุดด่วน (ล้างรถ/ทางด่วน)")
                .addText(obdAndMarkerText)
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_popup_sync)).build())
                .setOnClickListener {
                    val vid = activeVehicleId
                    if (vid == null) {
                        CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอป CarHub ก่อน", CarToast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    screenManager.push(
                        CarHubQuickActionsScreen(
                            carContext = carContext,
                            vehicleId = vid,
                            vehicleName = activeVehicleName,
                            vehicleYear = activeVehicleYear,
                            currentOdoKm = currentLiveOdo,
                            onDone = { refreshDashboardData() },
                        )
                    )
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

class CarHubOdoCalibrationScreen(
    carContext: CarContext,
    private val vehicleId: String,
    private val vehicleName: String,
    initialOdoKm: Double,
    private val onDone: () -> Unit,
) : Screen(carContext) {

    private var workingOdoKm: Double = kotlin.math.round(initialOdoKm)

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()

        list.addItem(
            Row.Builder()
                .setTitle("ยืนยันบันทึกเลขไมล์: ${"%,.0f".format(workingOdoKm)} km")
                .addText("$vehicleName • แตะเพื่อบันทึก ODO และคำนวณ GPS Ratio ใหม่")
                .setOnClickListener {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val res = HomeArrivalOdoPrompter.applyConfirmedHomeOdo(
                            context = carContext,
                            vehicleId = vehicleId,
                            newConfirmedOdoKm = workingOdoKm,
                        )
                        withContext(Dispatchers.Main) {
                            CarToast.makeText(carContext, res.message, CarToast.LENGTH_LONG).show()
                            onDone()
                            screenManager.pop()
                        }
                    }
                }
                .build()
        )

        listOf(+1.0, +5.0, -1.0, -5.0).forEach { step ->
            val sign = if (step > 0) "+${step.toInt()}" else "${step.toInt()}"
            list.addItem(
                Row.Builder()
                    .setTitle("ปรับเลขไมล์ $sign km (เป็น ${"%,.0f".format((workingOdoKm + step).coerceAtLeast(0.0))} km)")
                    .setOnClickListener {
                        workingOdoKm = roundMoney((workingOdoKm + step).coerceAtLeast(0.0))
                        invalidate()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle("บันทึก ODO ถึงบ้าน ($vehicleName)")
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class CarHubQuickActionsScreen(
    carContext: CarContext,
    private val vehicleId: String,
    private val vehicleName: String,
    private val vehicleYear: Int,
    private val currentOdoKm: Double,
    private val onDone: () -> Unit,
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()

        list.addItem(
            Row.Builder()
                .setTitle("1. ซิงค์ข้อมูล Google Sheets & Money Hub")
                .addText("ซิงค์ 12 แท็บของสมุดงาน ${vehicleYear}_CarHub")
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_popup_sync)).build())
                .setOnClickListener {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val dao = CarHubDatabase.getInstance(carContext).carHubDao()
                        val outcome = CarHubCloudSyncClient.syncBidirectional(
                            context = carContext,
                            dao = dao,
                            year = vehicleYear,
                        )
                        withContext(Dispatchers.Main) {
                            CarToast.makeText(carContext, outcome.message, CarToast.LENGTH_LONG).show()
                            onDone()
                        }
                    }
                }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle("2. ปักหมุดล้างรถด่วน (หมวดดูแลรถ)")
                .addText("บันทึกหมุดล้างรถไว้เติมราคาภายหลัง (ODO ${"%,.0f".format(currentOdoKm)} km)")
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_add)).build())
                .setOnClickListener {
                    insertQuickWashMarker(
                        title = "ล้างรถ (Android Auto)",
                        toastMsg = "ปักหมุดล้างรถให้ $vehicleName แล้ว",
                    )
                }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle("3. ปักหมุดค่าเดินทาง (M-Pass / Easy Pass / M-Flow)")
                .addText("บันทึกหมุดค่าผ่านทางไว้ระบุยอดภายหลัง")
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_directions)).build())
                .setOnClickListener {
                    insertQuickMarker(
                        category = TollOtherCategory.M_PASS,
                        title = "[M-Pass ผ่านด่าน] ปักหมุดด่วน (Android Auto)",
                        toastMsg = "ปักหมุดค่าผ่านทางด่วนให้ $vehicleName แล้ว",
                    )
                }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle("4. ปักหมุดค่าที่จอดรถด่วน (Parking Marker)")
                .addText("บันทึกหมุดค่าที่จอดรถไว้ระบุยอดภายหลัง")
                .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_mylocation)).build())
                .setOnClickListener {
                    insertQuickMarker(
                        category = TollOtherCategory.PARKING,
                        title = "ปักหมุดที่จอดด่วน (Android Auto)",
                        toastMsg = "ปักหมุดค่าที่จอดด่วนให้ $vehicleName แล้ว",
                    )
                }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle("ซิงค์ & ปักหมุดด่วน ($vehicleName)")
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }

    private fun insertQuickWashMarker(
        title: String,
        toastMsg: String,
    ) {
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = CarHubDatabase.getInstance(carContext).carHubDao()
            val nowIso = Instant.now().toString()
            val today = LocalDate.now().toString()
            val id = "maint_wash_${UUID.randomUUID().toString().take(8)}"
            dao.upsertMaintenanceLog(
                MaintenanceLogEntity(
                    id = id,
                    vehicleId = vehicleId,
                    scheduleId = null,
                    year = vehicleYear,
                    category = MaintenanceCategory.CARE_CLEANING,
                    itemKey = "care_cleaning",
                    title = title,
                    date = today,
                    odometerKm = roundMoney(currentOdoKm),
                    partsCost = 0.0,
                    laborCost = 0.0,
                    totalCost = 0.0,
                    note = "Quick care marker from Android Auto ($nowIso)",
                    updatedAt = nowIso,
                )
            )
            withContext(Dispatchers.Main) {
                CarToast.makeText(carContext, toastMsg, CarToast.LENGTH_SHORT).show()
                onDone()
                screenManager.pop()
            }
        }
    }

    private fun insertQuickMarker(
        category: TollOtherCategory,
        title: String,
        toastMsg: String,
    ) {
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = CarHubDatabase.getInstance(carContext).carHubDao()
            val nowIso = Instant.now().toString()
            val today = LocalDate.now().toString()
            val id = "marker_${UUID.randomUUID().toString().take(8)}"
            dao.upsertTollOther(
                TollsOtherEntity(
                    id = id,
                    vehicleId = vehicleId,
                    year = vehicleYear,
                    category = category,
                    title = title,
                    amount = 0.0,
                    date = today,
                    odometerKm = roundMoney(currentOdoKm),
                    linkedTxRefId = "car_marker_${vehicleYear}_$id",
                    note = "Quick marker from Android Auto ($nowIso)",
                    updatedAt = nowIso,
                )
            )
            withContext(Dispatchers.Main) {
                CarToast.makeText(carContext, toastMsg, CarToast.LENGTH_SHORT).show()
                onDone()
                screenManager.pop()
            }
        }
    }
}
