package com.carhub.app.auto

import android.Manifest
import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.location.Location
import android.location.LocationManager
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.connection.CarConnection
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.local.HubOutboxEntity
import com.carhub.app.data.local.MaintenanceLogEntity
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.TollsOtherEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.TollOtherCategory
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.model.formatMoney2Dec
import com.carhub.app.data.model.roundMoney
import com.carhub.app.data.remote.CarHubCloudSyncClient
import com.carhub.app.domain.FrequentPlacesEngine
import com.carhub.app.domain.FuelConsumptionEngine
import com.carhub.app.domain.MaintenanceForecastEngine
import com.carhub.app.domain.NavPoint
import com.carhub.app.domain.NavStep
import com.carhub.app.domain.OsrmNavigationEngine
import com.carhub.app.domain.ParkingAndGeofenceEngine
import com.carhub.app.service.AndroidAutoStatus
import com.carhub.app.service.CarHubAutomationPrefs
import com.carhub.app.service.CarHubNavigator
import com.carhub.app.service.DriveTriggerLauncher
import com.carhub.app.service.HomeArrivalOdoPrompter
import com.carhub.app.service.LiveDriveBus
import com.carhub.app.service.NavStatus
import com.carhub.app.service.NavigationState
import com.carhub.app.service.ParkingAutoSaver
import com.carhub.app.service.PendingHomeOdoPrompt
import java.util.TimeZone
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

data class AndroidAutoMapPalette(
    val backgroundColor: Int,
    val gridColor: Int,
    val minorRoadColor: Int,
    val majorRoadColor: Int,
    val routeTrailColor: Int,
    val geofenceColor: Int,
)

fun resolveAndroidAutoMapPalette(isDarkMode: Boolean): AndroidAutoMapPalette {
    return if (isDarkMode) {
        // Headlights ON -> Anti-glare Dark Night Cockpit
        AndroidAutoMapPalette(
            backgroundColor = AndroidColor.parseColor("#09111C"),
            gridColor = AndroidColor.parseColor("#132030"),
            minorRoadColor = AndroidColor.parseColor("#162233"),
            majorRoadColor = AndroidColor.parseColor("#1E2F47"),
            routeTrailColor = AndroidColor.parseColor("#38BDF8"),
            geofenceColor = AndroidColor.parseColor("#22C55E"),
        )
    } else {
        // Headlights OFF -> High-Contrast Sunlight Daylight Map
        AndroidAutoMapPalette(
            backgroundColor = AndroidColor.parseColor("#EEF2F6"),
            gridColor = AndroidColor.parseColor("#DCE3EC"),
            minorRoadColor = AndroidColor.parseColor("#CBD5E1"),
            majorRoadColor = AndroidColor.parseColor("#FFFFFF"),
            routeTrailColor = AndroidColor.parseColor("#0284C7"),
            geofenceColor = AndroidColor.parseColor("#15803D"),
        )
    }
}

class CarHubSurfaceMapRenderer(
    private val carContext: CarContext,
) : SurfaceCallback {
    private var surfaceContainer: SurfaceContainer? = null
    private var visibleArea: Rect? = null
    private val breadcrumbPoints = ArrayDeque<Pair<Double, Double>>(64)
    private var navRoutePoints: List<NavPoint> = emptyList()
    private var isParkedPinActive: Boolean = false

    fun recordPoint(lat: Double?, lng: Double?, isRecording: Boolean) {
        if (lat != null && lng != null) {
            val last = breadcrumbPoints.lastOrNull()
            if (last == null || last.first != lat || last.second != lng) {
                if (breadcrumbPoints.size >= 64) breadcrumbPoints.removeFirst()
                breadcrumbPoints.addLast(lat to lng)
            }
        }
        isParkedPinActive = !isRecording && breadcrumbPoints.isNotEmpty()
        drawFrame()
    }

    fun setRoute(points: List<NavPoint>) {
        navRoutePoints = points
        drawFrame()
    }

    fun markParked() {
        isParkedPinActive = true
        drawFrame()
    }

    fun onThemeChanged() {
        drawFrame()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        this.surfaceContainer = surfaceContainer
        drawFrame()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        drawFrame()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        drawFrame()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        if (this.surfaceContainer == surfaceContainer) {
            this.surfaceContainer = null
        }
    }

    fun drawFrame() {
        val container = surfaceContainer ?: return
        val surface = container.surface ?: return
        if (container.width <= 0 || container.height <= 0) return

        val canvas: Canvas = runCatching { surface.lockCanvas(null) }.getOrNull() ?: return
        try {
            val palette = resolveAndroidAutoMapPalette(isDarkMode = carContext.isDarkMode)
            val w = container.width.toFloat()
            val h = container.height.toFloat()
            val vis = visibleArea
            val cx = if (vis != null && vis.width() > 0) vis.exactCenterX() else w * 0.56f
            val cy = if (vis != null && vis.height() > 0) vis.exactCenterY() else h * 0.52f

            canvas.drawColor(palette.backgroundColor)

            // Subtle navigation grid (no text on SurfaceCallback canvas per Car App Quality rules)
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.gridColor
                strokeWidth = 1.5f
                style = Paint.Style.STROKE
            }
            val stepPx = 56f
            var gx = 0f
            while (gx < w) {
                canvas.drawLine(gx, 0f, gx, h, gridPaint)
                gx += stepPx
            }
            var gy = 0f
            while (gy < h) {
                canvas.drawLine(0f, gy, w, gy, gridPaint)
                gy += stepPx
            }

            // Road network vectors
            val minorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.minorRoadColor
                strokeWidth = 14f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(0f, cy - h * 0.24f, w, cy - h * 0.08f, minorPaint)
            canvas.drawLine(cx - w * 0.22f, 0f, cx - w * 0.08f, h, minorPaint)
            canvas.drawLine(cx + w * 0.18f, 0f, cx + w * 0.10f, h, minorPaint)

            val majorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.majorRoadColor
                strokeWidth = 26f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            val highwayPath = Path().apply {
                moveTo(w * 0.08f, h * 0.84f)
                quadTo(cx - w * 0.12f, cy + h * 0.16f, cx, cy)
                quadTo(cx + w * 0.14f, cy - h * 0.16f, (cx + w * 0.26f).coerceAtMost(w * 0.88f), (cy - h * 0.24f).coerceAtLeast(h * 0.18f))
            }
            canvas.drawPath(highwayPath, majorPaint)

            // Driven GPS route trail
            val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.routeTrailColor
                strokeWidth = 8f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            // Active OSRM route polyline (projected around latest car location or route start)
            if (navRoutePoints.size >= 2) {
                val anchorLat = breadcrumbPoints.lastOrNull()?.first ?: navRoutePoints.first().lat
                val anchorLng = breadcrumbPoints.lastOrNull()?.second ?: navRoutePoints.first().lng
                val scale = 85_000.0
                val navPath = Path()
                navRoutePoints.forEachIndexed { index, pt ->
                    val px = (cx + ((pt.lng - anchorLng) * scale).toFloat()).coerceIn(16f, w - 16f)
                    val py = (cy - ((pt.lat - anchorLat) * scale).toFloat()).coerceIn(16f, h - 16f)
                    if (index == 0) navPath.moveTo(px, py) else navPath.lineTo(px, py)
                }
                val osrmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = AndroidColor.parseColor("#38BDF8")
                    strokeWidth = 10f
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawPath(navPath, osrmPaint)
                val endPt = navRoutePoints.last()
                val ex = (cx + ((endPt.lng - anchorLng) * scale).toFloat()).coerceIn(20f, w - 20f)
                val ey = (cy - ((endPt.lat - anchorLat) * scale).toFloat()).coerceIn(20f, h - 20f)
                canvas.drawCircle(ex, ey, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.parseColor("#EF4444"); style = Paint.Style.FILL })
                canvas.drawCircle(ex, ey, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.WHITE; strokeWidth = 3f; style = Paint.Style.STROKE })
            } else if (breadcrumbPoints.size >= 2) {
                val pts = breadcrumbPoints.toList()
                val anchor = pts.last()
                val trail = Path()
                pts.forEachIndexed { index, (lat, lng) ->
                    val px = (cx + ((lng - anchor.second) * 110_000.0).toFloat()).coerceIn(16f, w - 16f)
                    val py = (cy - ((lat - anchor.first) * 110_000.0).toFloat()).coerceIn(16f, h - 16f)
                    if (index == 0) trail.moveTo(px, py) else trail.lineTo(px, py)
                }
                canvas.drawPath(trail, routePaint)
            } else {
                val defaultTrail = Path().apply {
                    moveTo(w * 0.10f, h * 0.82f)
                    quadTo(cx - w * 0.12f, cy + h * 0.16f, cx, cy)
                }
                canvas.drawPath(defaultTrail, routePaint)
            }

            // Geofence destination ring
            val gxCenter = (cx + w * 0.22f).coerceAtMost(w - 54f)
            val gyCenter = (cy - h * 0.20f).coerceAtLeast(54f)
            val geofenceFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.geofenceColor
                alpha = 38
                style = Paint.Style.FILL
            }
            val geofenceStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.geofenceColor
                strokeWidth = 3f
                style = Paint.Style.STROKE
                pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
            }
            canvas.drawCircle(gxCenter, gyCenter, 36f, geofenceFill)
            canvas.drawCircle(gxCenter, gyCenter, 36f, geofenceStroke)

            // Live GPS marker or Parked orange beacon
            val markerColor = if (isParkedPinActive) AndroidColor.parseColor("#F59E0B") else palette.routeTrailColor
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = markerColor
                alpha = 58
                style = Paint.Style.FILL
            }
            val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = markerColor
                style = Paint.Style.FILL
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AndroidColor.WHITE
                strokeWidth = 4f
                style = Paint.Style.STROKE
            }
            canvas.drawCircle(cx, cy, 26f, haloPaint)
            canvas.drawCircle(cx, cy, 11f, corePaint)
            canvas.drawCircle(cx, cy, 11f, strokePaint)
        } finally {
            runCatching { surface.unlockCanvasAndPost(canvas) }
        }
    }
}

class CarHubCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        private var mapRenderer: CarHubSurfaceMapRenderer? = null
        private var rootNavScreen: CarHubCockpitNavScreen? = null

        override fun onCarConfigurationChanged(newConfiguration: Configuration) {
            super.onCarConfigurationChanged(newConfiguration)
            // Headlights ON / OFF changed carContext.isDarkMode -> switch Dark vs Sunlight Day map immediately
            mapRenderer?.onThemeChanged()
            rootNavScreen?.invalidate()
        }

        override fun onCreateScreen(intent: Intent): Screen {
            val renderer = CarHubSurfaceMapRenderer(carContext)
            mapRenderer = renderer
            runCatching {
                carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
            }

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

            return CarHubCockpitNavScreen(carContext, renderer).also { rootNavScreen = it }
        }
    }
}

/**
 * Primary Android Auto Coolwalk Split-Screen Cockpit (NAVIGATION Template + Live Day/Night Map):
 * - Lives side-by-side with YouTube Music on Android Auto Coolwalk
 * - Shows strictly: GPS Live + ODO / ODO Est + Live Map + ActionStrip (จอดรถ | เติมน้ำมัน | เมนูเดิมครบ)
 */
class CarHubCockpitNavScreen(
    carContext: CarContext,
    private val mapRenderer: CarHubSurfaceMapRenderer,
) : Screen(carContext) {

    private var activeVehicleId: String? = null
    private var activeVehicleName: String = "CarHub"
    private var activeVehicleYear: Int = LocalDate.now().year
    private var baseConfirmedOdoKm: Double = 0.0
    private var liveEstOdoKm: Double = 0.0
    private var lastFuelPricePerLiter: Double = 35.50
    private var isRecordingGps: Boolean = false
    private var arrivedHomeName: String? = null
    private var navState: NavigationState = CarHubNavigator.state.value

    init {
        lifecycleScope.launch {
            LiveDriveBus.activeDrive.collect { drive ->
                mapRenderer.recordPoint(drive.lastLat, drive.lastLng, drive.isRecording)
                withContext(Dispatchers.Main) {
                    isRecordingGps = drive.isRecording
                    arrivedHomeName = drive.arrivedHomeGeofenceName
                    if (drive.isRecording && baseConfirmedOdoKm > 0.0) {
                        liveEstOdoKm = roundMoney(baseConfirmedOdoKm + drive.estimatedOdoKmDelta)
                    }
                    invalidate()
                }
            }
        }
        lifecycleScope.launch {
            CarHubNavigator.state.collect { ns ->
                mapRenderer.setRoute(ns.route?.points.orEmpty())
                withContext(Dispatchers.Main) {
                    navState = ns
                    invalidate()
                }
            }
        }
        refreshCockpitState()
    }

    fun refreshCockpitState() {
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
            val drive = LiveDriveBus.activeDrive.value
            val homePrompt = CarHubAutomationPrefs.getPendingHomeOdoPrompt(carContext)

            if (primary != null) {
                val trips = dao.getTripsByYear(primary.year).filter { it.vehicleId == primary.id }
                val pendingKm = trips.filter { !it.isReconciled }.sumOf { it.adjustedOdoKm } +
                    if (drive.isRecording && drive.vehicleId == primary.id) drive.estimatedOdoKmDelta else 0.0
                val estOdo = MaintenanceForecastEngine.computeLiveEstimatedOdo(primary.lastConfirmedOdoKm, pendingKm)
                val latestFuel = dao.getFuelLogsByYear(primary.year).firstOrNull { it.vehicleId == primary.id }

                withContext(Dispatchers.Main) {
                    activeVehicleId = primary.id
                    activeVehicleName = primary.name
                    activeVehicleYear = primary.year
                    baseConfirmedOdoKm = primary.lastConfirmedOdoKm
                    liveEstOdoKm = estOdo
                    if (latestFuel != null && latestFuel.pricePerUnit > 0.0) {
                        lastFuelPricePerLiter = latestFuel.pricePerUnit
                    }
                    isRecordingGps = drive.isRecording
                    arrivedHomeName = homePrompt?.homeGeofenceName ?: drive.arrivedHomeGeofenceName
                    mapRenderer.recordPoint(drive.lastLat, drive.lastLng, drive.isRecording)
                    invalidate()
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val activeNav = navState
        val progress = activeNav.progress
        val isActiveNav = activeNav.status == NavStatus.ACTIVE && progress != null

        val routingInfo = if (isActiveNav) {
            val nextStep = progress.nextStep
            val stepText = OsrmNavigationEngine.thaiInstruction(nextStep)
            val road = nextStep?.roadName?.ifBlank { activeNav.destLabel } ?: activeNav.destLabel
            val step = Step.Builder(stepText)
                .setManeuver(mapOsrmStepToCarManeuver(nextStep))
                .setRoad(road)
                .build()
            val dist = toCarDistance(progress.distanceToNextStepM)
            RoutingInfo.Builder()
                .setCurrentStep(step, dist)
                .build()
        } else {
            val statusPrefix = when {
                activeNav.status == NavStatus.ARRIVED -> "ถึง ${activeNav.destLabel}"
                activeNav.status == NavStatus.ROUTING -> "กำลังคำนวณเส้นทาง..."
                !arrivedHomeName.isNullOrBlank() -> "ถึง $arrivedHomeName"
                isRecordingGps -> "● GPS Live"
                else -> "พร้อมบันทึก"
            }
            val odoLine = "ODO : ${"%,.0f".format(baseConfirmedOdoKm)}  |  ODO Est : ${"%,.0f".format(liveEstOdoKm)}"
            val step = Step.Builder("$statusPrefix • $odoLine")
                .setManeuver(Maneuver.Builder(Maneuver.TYPE_STRAIGHT).build())
                .setRoad(activeVehicleName)
                .build()
            val deltaKm = (liveEstOdoKm - baseConfirmedOdoKm).coerceAtLeast(0.0)
            RoutingInfo.Builder()
                .setCurrentStep(step, Distance.create(deltaKm, Distance.UNIT_KILOMETERS))
                .build()
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("จอดรถ")
                    .setOnClickListener { handleParkOnAuto() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(if (activeNav.isNavigating) "หยุดนำทาง" else "ไปบ่อย")
                    .setOnClickListener {
                        if (activeNav.isNavigating) {
                            CarHubNavigator.stop()
                        } else {
                            screenManager.push(
                                CarHubFrequentPlacesScreen(
                                    carContext = carContext,
                                    onSelected = { invalidate() },
                                )
                            )
                        }
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("เติมน้ำมัน")
                    .setOnClickListener {
                        val vid = activeVehicleId
                        if (vid == null) {
                            CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอปมือถือก่อน", CarToast.LENGTH_SHORT).show()
                        } else {
                            screenManager.push(
                                CarHubAutoFuelQuickScreen(
                                    carContext = carContext,
                                    vehicleId = vid,
                                    vehicleName = activeVehicleName,
                                    vehicleYear = activeVehicleYear,
                                    initialOdoKm = liveEstOdoKm,
                                    initialPricePerLiter = lastFuelPricePerLiter,
                                    onSaved = { refreshCockpitState() },
                                )
                            )
                        }
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarIcon.Builder(
                            IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_sort_by_size)
                        ).build()
                    )
                    .setOnClickListener {
                        // Preserves 100% of existing Android Auto menu functions
                        screenManager.push(CarHubHomeScreen(carContext, showBackHeader = true))
                    }
                    .build()
            )
            .build()

        val navBuilder = NavigationTemplate.Builder()
            .setNavigationInfo(routingInfo)
            .setActionStrip(actionStrip)
        if (isActiveNav) {
            val remDist = toCarDistance(progress.remainingM)
            val remSec = progress.remainingS.toLong().coerceAtLeast(1L)
            val arrivalMs = System.currentTimeMillis() + remSec * 1000L
            val estimate = TravelEstimate.Builder(
                remDist,
                DateTimeWithZone.create(arrivalMs, TimeZone.getDefault()),
            )
                .setRemainingTimeSeconds(remSec)
                .build()
            navBuilder.setDestinationTravelEstimate(estimate)
        }
        return navBuilder.build()
    }

    @SuppressLint("MissingPermission")
    private fun handleParkOnAuto() {
        val vid = activeVehicleId
        if (vid == null) {
            CarToast.makeText(carContext, "กรุณาเพิ่มรถในแอปมือถือก่อน", CarToast.LENGTH_SHORT).show()
            return
        }
        val live = LiveDriveBus.activeDrive.value
        val snapshotOdo = liveEstOdoKm
        // Unify Parking with Home Arrival: save the parking spot and enter awaiting-calibration
        // state, while keeping GPS ODO tracking running until the user confirms calibration.
        lifecycleScope.launch(Dispatchers.IO) {
            val matchedName = if (live.lastLat != null && live.lastLng != null) {
                val decision = ParkingAutoSaver.saveSpotAndNotify(
                    context = carContext,
                    vehicleId = vid,
                    lat = live.lastLat,
                    lng = live.lastLng,
                    triggerSource = TriggerSource.ANDROID_AUTO,
                )
                decision.matchedGeofence?.name
            } else {
                null
            }
            HomeArrivalOdoPrompter.promptForHomeOdo(
                context = carContext,
                vehicleId = vid,
                homeGeofenceName = matchedName ?: "จุดจอดรถ",
                additionalActiveRawGpsKm = if (live.isRecording && live.vehicleId == vid) live.rawGpsKm else 0.0,
                postNotification = false,
                respectHomePromptPref = false,
            )
            withContext(Dispatchers.Main) {
                CarToast.makeText(
                    carContext,
                    "บันทึกจุดจอดแล้ว — ยังจับ ODO ต่อจนกว่าจะกดยืนยัน",
                    CarToast.LENGTH_SHORT,
                ).show()
                screenManager.push(
                    CarHubOdoCalibrationScreen(
                        carContext = carContext,
                        vehicleId = vid,
                        vehicleName = activeVehicleName,
                        initialOdoKm = snapshotOdo,
                        onDone = {
                            mapRenderer.markParked()
                            refreshCockpitState()
                        },
                    )
                )
            }
        }
    }
}

/**
 * Android Auto Fuel Quick-Log Screen (ODO + Price/Liter + Baht -> Auto-computes Liters & queues pending_review in Money Expense).
 */
class CarHubAutoFuelQuickScreen(
    carContext: CarContext,
    private val vehicleId: String,
    private val vehicleName: String,
    private val vehicleYear: Int,
    initialOdoKm: Double,
    initialPricePerLiter: Double,
    private val onSaved: () -> Unit,
) : Screen(carContext) {

    private var odoKm: Double = kotlin.math.round(initialOdoKm)
    private var pricePerLiter: Double = roundMoney(initialPricePerLiter.takeIf { it > 0.0 } ?: 35.50)
    private var totalBaht: Double = 1000.0

    override fun onGetTemplate(): Template {
        val computedLiters = FuelConsumptionEngine.computeUnitsFromAmount(totalBaht, pricePerLiter)
        val list = ItemList.Builder()

        list.addItem(
            Row.Builder()
                .setTitle("บันทึกเติมน้ำมัน ฿${"%,.0f".format(totalBaht)} (คำนวณได้ ${formatMoney2Dec(computedLiters)} ลิตร)")
                .addText("ODO ${"%,.0f".format(odoKm)} km • ราคา ${formatMoney2Dec(pricePerLiter)} ฿/ลิตร • ส่งรอบันทึกใน Money Expense")
                .setOnClickListener { saveFuelFromAuto(computedLiters) }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle("สลับยอดเงินด่วน: 500 → 800 → 1,000 → 1,500 บาท (ตอนนี้ ฿${"%,.0f".format(totalBaht)})")
                .setOnClickListener {
                    totalBaht = when (totalBaht.toInt()) {
                        500 -> 800.0
                        800 -> 1000.0
                        1000 -> 1500.0
                        else -> 500.0
                    }
                    invalidate()
                }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle("ปรับราคา +0.50 ฿/ลิตร (ตอนนี้ ${formatMoney2Dec(pricePerLiter)} ฿/ลิตร)")
                .setOnClickListener {
                    pricePerLiter = roundMoney(pricePerLiter + 0.50)
                    invalidate()
                }
                .build()
        )

        list.addItem(
            Row.Builder()
                .setTitle("ปรับราคา -0.50 ฿/ลิตร")
                .setOnClickListener {
                    pricePerLiter = roundMoney((pricePerLiter - 0.50).coerceAtLeast(1.0))
                    invalidate()
                }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle("เติมน้ำมัน ($vehicleName)")
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }

    private fun saveFuelFromAuto(computedLiters: Double) {
        if (computedLiters <= 0.0) return
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = CarHubDatabase.getInstance(carContext).carHubDao()
            val nowIso = Instant.now().toString()
            val today = LocalDate.now().toString()
            val logId = "fuel_${UUID.randomUUID().toString().take(8)}"
            val refId = "car_fuel_${vehicleYear}_$logId"

            dao.upsertFuelLog(
                FuelLogEntity(
                    id = logId,
                    vehicleId = vehicleId,
                    year = vehicleYear,
                    date = today,
                    odometerKm = roundMoney(odoKm),
                    litersOrKwh = computedLiters,
                    pricePerUnit = pricePerLiter,
                    totalCost = totalBaht,
                    isFullTank = true,
                    ticksBefore = null,
                    ticksAfter = null,
                    stationName = "Android Auto",
                    fuelGrade = "Standard",
                    linkedTxRefId = refId,
                    syncStatus = SyncStatus.PENDING_SYNC,
                    updatedAt = nowIso,
                )
            )
            dao.upsertHubOutbox(
                HubOutboxEntity(
                    externalRefId = refId,
                    sourceApp = "car_hub",
                    sourceYear = vehicleYear,
                    type = "expense",
                    subCategory = "รถยนต์",
                    amount = totalBaht,
                    date = today,
                    title = "$vehicleName เติมน้ำมัน",
                    note = "${formatMoney2Dec(computedLiters)} L @ ${formatMoney2Dec(pricePerLiter)} • ODO ${"%,.0f".format(odoKm)}",
                    linkedEntityId = logId,
                    status = "pending_review",
                    updatedAt = nowIso,
                )
            )
            withContext(Dispatchers.Main) {
                CarToast.makeText(
                    carContext,
                    "บันทึก ${formatMoney2Dec(computedLiters)} ลิตร & ส่งรอบันทึกใน Money Expense แล้ว",
                    CarToast.LENGTH_LONG,
                ).show()
                onSaved()
                screenManager.pop()
            }
        }
    }
}

class CarHubHomeScreen(
    carContext: CarContext,
    private val showBackHeader: Boolean = false,
) : Screen(carContext) {

    private var activeVehicleId: String? = null
    private var activeVehicleName: String = "CarHub"
    private var activeVehicleYear: Int = LocalDate.now().year
    private var currentLiveOdo: Double = 0.0
    private var currentRatio: Double = 1.0
    private var liveOdoText = "กำลังโหลดข้อมูลรถ..."
    private var tripStatusText = "พร้อมบันทึกอัตโนมัติ — แตะเพื่อเริ่มทริป"
    private var parkingSummaryText = "แตะเพื่อบันทึกพิกัด GPS ปัจจุบัน"
    private var navigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
    private var activeParkingLat: Double? = null
    private var activeParkingLng: Double? = null
    private var activeParkingLabel: String = "จุดจอดรถ"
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
            val nextActiveParkingLat: Double?
            val nextActiveParkingLng: Double?
            val nextActiveParkingLabel: String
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
                    nextNavigateSummaryText = "นำทาง OSRM ไปรถ ($spotLabel)"
                    nextActiveParkingLat = activeSpot.lat
                    nextActiveParkingLng = activeSpot.lng
                    nextActiveParkingLabel = spotLabel
                } else {
                    nextParkingSummaryText = "แตะเพื่อบันทึกพิกัด GPS ปัจจุบัน"
                    nextNavigateSummaryText = "ยังไม่มีจุดจอดที่บันทึก"
                    nextActiveParkingLat = null
                    nextActiveParkingLng = null
                    nextActiveParkingLabel = "จุดจอดรถ"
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
                nextActiveParkingLat = null
                nextActiveParkingLng = null
                nextActiveParkingLabel = "จุดจอดรถ"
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
                activeParkingLat = nextActiveParkingLat
                activeParkingLng = nextActiveParkingLng
                activeParkingLabel = nextActiveParkingLabel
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
                    val lat = activeParkingLat
                    val lng = activeParkingLng
                    if (lat == null || lng == null) {
                        CarToast.makeText(carContext, "ยังไม่มีจุดจอดที่บันทึกไว้", CarToast.LENGTH_SHORT).show()
                    } else {
                        CarHubNavigator.start(carContext, lat, lng, activeParkingLabel)
                        CarToast.makeText(carContext, "เริ่มนำทาง OSRM ไป $activeParkingLabel", CarToast.LENGTH_SHORT).show()
                        if (showBackHeader) screenManager.pop()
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
            .setTitle("CarHub เมนูทั้งหมด")
            .setHeaderAction(if (showBackHeader) Action.BACK else Action.APP_ICON)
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
            .setTitle("ปรับเทียบ ODO ที่จอด ($vehicleName)")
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

private fun toCarDistance(meters: Double): Distance =
    if (meters >= 1000.0) {
        Distance.create(meters / 1000.0, Distance.UNIT_KILOMETERS)
    } else {
        Distance.create(meters.coerceAtLeast(0.0), Distance.UNIT_METERS)
    }

private fun mapOsrmStepToCarManeuver(step: NavStep?): Maneuver {
    if (step == null) return Maneuver.Builder(Maneuver.TYPE_STRAIGHT).build()
    val type = when {
        step.type == "arrive" -> Maneuver.TYPE_DESTINATION
        step.type == "roundabout" || step.type == "rotary" -> {
            val builder = Maneuver.Builder(Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW)
            step.roundaboutExit?.let { builder.setRoundaboutExitNumber(it.coerceAtLeast(1)) }
            return builder.build()
        }
        step.modifier == "uturn" -> Maneuver.TYPE_U_TURN_RIGHT
        step.modifier == "sharp left" -> Maneuver.TYPE_TURN_SHARP_LEFT
        step.modifier == "sharp right" -> Maneuver.TYPE_TURN_SHARP_RIGHT
        step.modifier == "slight left" -> Maneuver.TYPE_TURN_SLIGHT_LEFT
        step.modifier == "slight right" -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
        step.modifier == "left" -> Maneuver.TYPE_TURN_NORMAL_LEFT
        step.modifier == "right" -> Maneuver.TYPE_TURN_NORMAL_RIGHT
        else -> Maneuver.TYPE_STRAIGHT
    }
    return Maneuver.Builder(type).build()
}

/**
 * Compact Android Auto destination picker (max 6 rows for Driving UX Restrictions):
 * top 5 ranked frequent places + latest saved parking spot.
 */
class CarHubFrequentPlacesScreen(
    carContext: CarContext,
    private val onSelected: () -> Unit,
) : Screen(carContext) {

    private data class AutoDestItem(val title: String, val subtitle: String, val lat: Double, val lng: Double)

    private var items: List<AutoDestItem> = emptyList()
    private var isLoading: Boolean = true

    init {
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = CarHubDatabase.getInstance(carContext).carHubDao()
            val year = LocalDate.now().year
            val places = dao.getAllGeofences()
            val parkings = dao.getParkingLogsByYear(year)
            val ranked = FrequentPlacesEngine.rankAllSavedPlaces(places, parkings).take(5)
            val built = buildList {
                ranked.forEach { (place, visits) ->
                    val prefix = when (place.labelType) {
                        com.carhub.app.data.model.GeofenceLabelType.HOME -> "🏠 "
                        com.carhub.app.data.model.GeofenceLabelType.WORK -> "💼 "
                        com.carhub.app.data.model.GeofenceLabelType.CUSTOM -> "📌 "
                        com.carhub.app.data.model.GeofenceLabelType.FREQUENT -> "⭐ "
                    }
                    val typeLabel = when (place.labelType) {
                        com.carhub.app.data.model.GeofenceLabelType.HOME -> "บ้าน"
                        com.carhub.app.data.model.GeofenceLabelType.WORK -> "ที่ทำงาน"
                        com.carhub.app.data.model.GeofenceLabelType.CUSTOM -> "สถานที่ที่บันทึก"
                        com.carhub.app.data.model.GeofenceLabelType.FREQUENT -> FrequentPlacesEngine.categoryLabel(place.placeCategory)
                    }
                    val visitPart = if (visits > 0) " • เคยไป $visits ครั้ง" else ""
                    add(
                        AutoDestItem(
                            title = "$prefix${place.name}",
                            subtitle = "$typeLabel$visitPart",
                            lat = place.lat,
                            lng = place.lng,
                        )
                    )
                }
                val activeSpot = dao.getActiveParkingSpot()
                if (activeSpot != null) {
                    val label = activeSpot.floorZonePillar.ifBlank { "จุดจอดรถล่าสุด" }
                    add(AutoDestItem(title = "จุดจอด: $label", subtitle = "นำทาง OSRM กลับไปที่รถ", lat = activeSpot.lat, lng = activeSpot.lng))
                }
            }
            withContext(Dispatchers.Main) {
                items = built
                isLoading = false
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        if (isLoading) {
            list.addItem(Row.Builder().setTitle("กำลังโหลดสถานที่ไปบ่อย...").build())
        } else if (items.isEmpty()) {
            list.addItem(
                Row.Builder()
                    .setTitle("ยังไม่มีสถานที่ไปบ่อย")
                    .addText("เพิ่มได้ในแอปมือถือ/จอรถ → ไปไหนดี")
                    .build()
            )
        } else {
            items.take(6).forEach { dest ->
                list.addItem(
                    Row.Builder()
                        .setTitle(dest.title)
                        .addText(dest.subtitle)
                        .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_menu_directions)).build())
                        .setOnClickListener {
                            CarHubNavigator.start(carContext, dest.lat, dest.lng, dest.title)
                            CarToast.makeText(carContext, "เริ่มนำทาง OSRM ไป ${dest.title}", CarToast.LENGTH_SHORT).show()
                            onSelected()
                            screenManager.pop()
                        }
                        .build()
                )
            }
        }
        return ListTemplate.Builder()
            .setTitle("สถานที่ไปบ่อย (OSRM)")
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}
